package com.infernalsuite.asp.level;

import ca.spottedleaf.moonrise.common.util.TickThread;
import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.ChunkEntitySlices;
import ca.spottedleaf.moonrise.patches.chunk_system.level.poi.PoiChunk;
import com.infernalsuite.asp.Converter;
import com.infernalsuite.asp.SlimeNMSBridgeImpl;
import com.infernalsuite.asp.InternalPlugin;
import com.infernalsuite.asp.util.Util;
import com.infernalsuite.asp.api.exceptions.WorldAlreadyExistsException;
import com.infernalsuite.asp.api.AdvancedSlimePaperAPI;
import com.infernalsuite.asp.api.loaders.LockableSlimeLoader;
import com.infernalsuite.asp.api.loaders.SlimeLoader;
import com.infernalsuite.asp.api.world.properties.SlimeProperties;
import com.infernalsuite.asp.level.chunk.*;
import com.infernalsuite.asp.serialization.slime.SlimeSerializer;
import com.infernalsuite.asp.skeleton.SkeletonCloning;
import com.infernalsuite.asp.skeleton.SkeletonSlimeWorld;
import com.infernalsuite.asp.skeleton.SlimeChunkSkeleton;
import com.infernalsuite.asp.api.world.SlimeChunk;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.api.world.SlimeWorldInstance;
import com.infernalsuite.asp.api.world.properties.SlimePropertyMap;
import dev.btc.core.parallel.ChunkStore;
import dev.btc.core.parallel.MainThreadHandOff;
import io.papermc.paper.world.saveddata.PaperWorldPDC;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.minecraft.SharedConstants;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.LevelChunkTicks;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataContainer;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataTypeRegistry;
import org.bukkit.persistence.PersistentDataContainer;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;

/*
The concept of this is a bit flawed, since ideally this should be a 1:1 representation of the MC world.
However, due to the complexity of the chunk system we essentially need to wrap around it.
This stores slime chunks, and when unloaded, will properly convert it to a normal slime chunk for storage.
 */
public class SlimeInMemoryWorld implements SlimeWorld, SlimeWorldInstance {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(SlimeInMemoryWorld.class);

    private final SlimeLevelInstance instance;

    private final ConcurrentMap<String, BinaryTag> extra;
    private final SlimePropertyMap propertyMap;
    private final SlimeLoader loader;

    // BTC-CORE: behind one monitor, and only ever handed out as a copy (see ChunkStore).
    private final ChunkStore<SlimeChunk> chunkStorage = new ChunkStore<>();
    /**
     * BTC-CORE (6.7): positions of the chunks whose stored data could not be read when they loaded. An empty chunk
     * stands in for each (ChunkDataLoadTask); it is never stored back over the data it stands in for. Marked by the
     * chunk load, read by the unload, on different threads.
     */
    private final java.util.Set<Long> unreadableChunks = ConcurrentHashMap.newKeySet();
    private boolean readOnly;

    public SlimeInMemoryWorld(SlimeBootstrap bootstrap, SlimeLevelInstance instance) {
        this.instance = instance;
        this.extra = bootstrap.initial().getExtraData();
        this.propertyMap = bootstrap.initial().getPropertyMap();
        this.loader = bootstrap.initial().getLoader();
        this.readOnly = bootstrap.initial().isReadOnly();

        for (SlimeChunk initial : bootstrap.initial().getChunkStorage()) {
            long pos = Util.chunkPosition(initial.getX(), initial.getZ());

            this.chunkStorage.put(pos, initial);
        }
    }

    @Override
    public String getName() {
        return this.instance.getMinecraftWorld().serverLevelData.getLevelName();
    }

    @Override
    public SlimeLoader getLoader() {
        return this.loader;
    }

    public LevelChunk createChunk(int x, int z, SlimeChunk chunk) {
        SlimeChunkLevel levelChunk;
        if (chunk == null) {
            net.minecraft.world.level.ChunkPos pos = new net.minecraft.world.level.ChunkPos(x, z);
            LevelChunkTicks<Block> blockLevelChunkTicks = new LevelChunkTicks<>();
            LevelChunkTicks<Fluid> fluidLevelChunkTicks = new LevelChunkTicks<>();

            levelChunk = new SlimeChunkLevel(this.instance, null, pos, UpgradeData.EMPTY, blockLevelChunkTicks, fluidLevelChunkTicks,
                    0L, null, null, null);

            //Make SlimeProperties.DEFAULT_BIOME work
            levelChunk.fillBiomesFromNoise(instance.getChunkSource().getGenerator().getBiomeSource().createResolver(
                    instance.getChunkSource().randomState().createClimateSampler(SamplerContext.EMPTY_UNCACHED)));

        } else {
            levelChunk = SlimeChunkConverter.deserializeSlimeChunk(this.instance, chunk);
        }

        //Don't put this chunk in chunkStorage yet, as creating a chunk does not guarantee it is loaded in the future.

        return levelChunk;
    }

    // Authored by: Kenox <muranelp@gmail.com>
    // Don't use the NMS live chunk in the chunk map
    public void unload(LevelChunk providedChunk, ChunkEntitySlices slices, PoiChunk poiChunk) {
        // BTC-CORE (6.7): the empty chunk that stood in for unreadable data is never stored: replacing, or with the
        // aggressive pruning removing, the stored chunk would lose its blocks and mobs for good.
        if (this.unreadableChunks.remove(Util.chunkPosition(providedChunk.locX, providedChunk.locZ))) {
            LOGGER.error("Chunk {},{} of world {} is unloaded without being stored: its data could not be read when it loaded, "
                    + "and the empty chunk that stood in for it would have overwritten it. The stored data is kept as it was; "
                    + "what was done in that chunk meanwhile is discarded.", providedChunk.locX, providedChunk.locZ, getName());
            return;
        }
        // BTC-CORE (6.2): never thrown to the chunk system. Thrown, the failure aborted the unload of every chunk after
        // this one in the batch (their entities then read as none), and left this one in storage as a view of a chunk
        // that no longer holds its entities.
        final SlimeChunk previous = getChunk(providedChunk.locX, providedChunk.locZ);
        try {
            storeUnloaded(providedChunk, slices, poiChunk);
        } catch (RuntimeException failure) {
            keepAfterFailedUnload(providedChunk, slices, previous, failure);
        }
    }

    /**
     * BTC-CORE (6.2): the chunk could not be converted at its unload. Its entities are what matter: they are read again
     * from the slices, which still hold them (each one guarded). The blocks, block entities, height maps and data of the
     * chunk are taken again from the live chunk without the optional parts (scheduled ticks, points of interest, which
     * are rebuilt); when the blocks themselves cannot be read, the copy stored before keeps its blocks. Logged in ERROR.
     */
    private void keepAfterFailedUnload(LevelChunk providedChunk, ChunkEntitySlices slices, SlimeChunk previous, RuntimeException failure) {
        final int x = providedChunk.locX;
        final int z = providedChunk.locZ;
        NMSSlimeChunk live = providedChunk instanceof SlimeChunkLevel slimeChunkLevel ? slimeChunkLevel.getNmsSlimeChunk()
                : new NMSSlimeChunk(providedChunk, previous);
        List<CompoundBinaryTag> entities = live.getEntities(slices);
        try {
            try {
                live.updatePersistentDataContainer();
            } catch (RuntimeException pdc) {
                if (pdc != failure) failure.addSuppressed(pdc); // the chunk keeps the PDC it was last stored with
            }
            this.chunkStorage.put(Util.chunkPosition(x, z), new SlimeChunkSkeleton(x, z, live.getSections(), live.getHeightMaps(),
                    live.getTileEntities(), entities, live.getExtraData(), null, null, null, null));
            LOGGER.error("Chunk {},{} of world {} could not be converted at its unload: it is kept with its blocks and its {} entities, "
                    + "without its scheduled ticks and points of interest.", x, z, getName(), entities.size(), failure);
            return;
        } catch (RuntimeException blocks) {
            if (blocks != failure) failure.addSuppressed(blocks); // the same failure, thrown again by the same part
        }
        if (previous != null && !(previous instanceof NMSSlimeChunk)) {
            this.chunkStorage.put(Util.chunkPosition(x, z), new SlimeChunkSkeleton(x, z, previous.getSections(), previous.getHeightMaps(),
                    previous.getTileEntities(), entities, previous.getExtraData(), previous.getUpgradeData(), previous.getPoiChunkSections(),
                    previous.getBlockTicks(), previous.getFluidTicks()));
            LOGGER.error("Chunk {},{} of world {} could not be converted at its unload, nor its blocks read: the copy stored before is "
                    + "kept, with the {} entities the chunk held at its unload; the blocks changed since are lost.", x, z, getName(),
                    entities.size(), failure);
            return;
        }
        // The live chunk is the only copy there is: it stays in storage, as the chunk system leaves it.
        LOGGER.error("Chunk {},{} of world {} could not be converted at its unload, nor its blocks read, and no earlier copy is stored: "
                + "it is left as it is in storage, and its {} entities may not be saved.", x, z, getName(), entities.size(), failure);
    }

    private void storeUnloaded(LevelChunk providedChunk, ChunkEntitySlices slices, PoiChunk poiChunk) {
        final int x = providedChunk.locX;
        final int z = providedChunk.locZ;

        if (FastChunkPruner.canBePruned(this, providedChunk, slices)) {
            this.chunkStorage.remove(Util.chunkPosition(x, z));
            return;
        }
        NMSSlimeChunk chunk;
        if(providedChunk instanceof SlimeChunkLevel slimeChunkLevel) {
            chunk = slimeChunkLevel.getNmsSlimeChunk();
        } else {
            chunk = new NMSSlimeChunk(providedChunk, getChunk(x, z));
        }
        chunk.updatePersistentDataContainer();

        ListBinaryTag blockTicks = null;
        ListBinaryTag fluidTicks = null;
        //Only save this data into memory when we actually want it there
        if(getPropertyMap().getValue(SlimeProperties.SAVE_BLOCK_TICKS) || getPropertyMap().getValue(SlimeProperties.SAVE_FLUID_TICKS)) {
            ChunkAccess.PackedTicks ticksForSerialization = chunk.getChunk().getTicksForSerialization(this.instance.getGameTime());

            if(getPropertyMap().getValue(SlimeProperties.SAVE_BLOCK_TICKS)) {
                blockTicks = SlimeChunkConverter.convertSavedBlockTicks(ticksForSerialization.blocks());
            }
            if(getPropertyMap().getValue(SlimeProperties.SAVE_FLUID_TICKS)) {
                fluidTicks = SlimeChunkConverter.convertSavedFluidTicks(ticksForSerialization.fluids());
            }
        }
        CompoundBinaryTag poiSections = null;
        if(getPropertyMap().getValue(SlimeProperties.SAVE_POI)) {
            poiSections = chunk.getPoiChunkSections(poiChunk);
        }


        this.chunkStorage.put(Util.chunkPosition(x, z), new SlimeChunkSkeleton(
                chunk.getX(),
                chunk.getZ(),
                chunk.getSections(),
                chunk.getHeightMaps(),
                chunk.getTileEntities(),
                chunk.getEntities(slices), //As the slices are not available anymore, we can't get the entities otherwise
                chunk.getExtraData(),
                null,
                poiSections,
                blockTicks,
                fluidTicks
        ));
    }

    /**
     * BTC-CORE (6.4): the entities of the transient entity chunk {@code x, z} (entities that were added to, or moved into, a chunk
     * whose entity data was never loaded) are about to be unloaded with no chunk beside them. Moonrise would merge them into its
     * entity file; that write is cut for a Slime world, so they are stored here, in the chunk of the world, which gets them when it
     * loads. A chunk that was never stored is made, of air and the default biome of the world, to hold them. Never throws: this
     * runs inside a batch of unloads.
     */
    public void unloadEntitiesWithoutChunk(int x, int z, ChunkEntitySlices slices) {
        try {
            List<CompoundBinaryTag> added = dev.btc.core.slime.TransientEntities.save(
                    new net.minecraft.world.level.ChunkPos(x, z), slices, getName());
            if (added.isEmpty()) return;

            SlimeChunk stored = getChunk(x, z);
            if (stored instanceof NMSSlimeChunk) {
                // Its chunk is loaded, so its entity data is too and this chunk is not transient: it cannot be reached.
                LOGGER.error("Chunk {},{} of world {} is loaded, yet {} entities of a transient entity chunk are unloaded: they are not stored.",
                        x, z, getName(), added.size());
                return;
            }
            if (stored == null) {
                com.infernalsuite.asp.api.world.SlimeChunkSection[] sections =
                        new com.infernalsuite.asp.api.world.SlimeChunkSection[this.instance.getSectionsCount()];
                net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome = this.instance.registryAccess()
                        .lookupOrThrow(net.minecraft.core.registries.Registries.BIOME)
                        .get(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME,
                                net.minecraft.resources.Identifier.parse(getPropertyMap().getValue(SlimeProperties.DEFAULT_BIOME))))
                        .orElseThrow();
                java.util.Arrays.fill(sections, SlimeChunkConverter.airSection(this.instance, biome));
                this.chunkStorage.put(Util.chunkPosition(x, z), new SlimeChunkSkeleton(x, z, sections, CompoundBinaryTag.empty(),
                        new java.util.ArrayList<>(), dev.btc.core.slime.TransientEntities.merge(List.of(), added), new ConcurrentHashMap<>(),
                        null, null, null, null));
                return;
            }
            this.chunkStorage.put(Util.chunkPosition(x, z), new SlimeChunkSkeleton(x, z, stored.getSections(), stored.getHeightMaps(),
                    stored.getTileEntities(), dev.btc.core.slime.TransientEntities.merge(stored.getEntities(), added), stored.getExtraData(),
                    stored.getUpgradeData(), stored.getPoiChunkSections(), stored.getBlockTicks(), stored.getFluidTicks()));
        } catch (RuntimeException failure) {
            LOGGER.error("The entities that stood in chunk {},{} of world {}, whose entity data was not loaded, could not be stored: "
                    + "they are lost.", x, z, getName(), failure);
        }
    }

    /**
     * BTC-CORE (6.7): the stored data of chunk {@code x, z} could not be read, an empty chunk is served in its place:
     * that chunk is not stored at its unload. Any thread.
     */
    public void markUnreadable(int x, int z) {
        this.unreadableChunks.add(Util.chunkPosition(x, z));
    }

    /**
     * BTC-CORE (6.7): chunk {@code x, z} loaded well. A failed load that came before it left its marker, and its empty chunk
     * may never have been unloaded to consume it (the load was given up or retried): the chunk that loaded well must be
     * stored at its own unload, or the whole session in it is lost. Any thread.
     */
    public void markReadable(int x, int z) {
        this.unreadableChunks.remove(Util.chunkPosition(x, z));
    }

    @Override
    public SlimeChunk getChunk(int x, int z) {
        return this.chunkStorage.get(Util.chunkPosition(x, z));
    }

    @Override
    public Collection<SlimeChunk> getChunkStorage() {
        return this.chunkStorage.snapshot().values(); // BTC-CORE: a copy, never the live view
    }

    @Override
    public @NotNull World getBukkitWorld() {
        return this.instance.getWorld();
    }

    @Override
    public SlimeWorld getSerializableCopy() {
        // BTC-CORE: one copy of the chunk table, walked once the monitor is released.
        Long2ObjectMap<SlimeChunk> stored = this.chunkStorage.snapshot();
        SlimeWorld world = new SkeletonSlimeWorld(getName(), getLoader(), isReadOnly(), stored,
                new ConcurrentHashMap<>(getExtraData()), getPropertyMap().clone(), getDataVersion());

        // NMS "live" chunks need to be converted
        Long2ObjectMap<SlimeChunk> cloned = savedChunks(stored, chunk -> FastChunkPruner.canBePruned(world, chunk.getChunk()) ? null
                : PartiallySerializedSlimeChunk.of(
                        chunk,
                        getPropertyMap().getValue(SlimeProperties.SAVE_BLOCK_TICKS),
                        getPropertyMap().getValue(SlimeProperties.SAVE_FLUID_TICKS),
                        getPropertyMap().getValue(SlimeProperties.SAVE_POI)
                ));

        // Serialize Bukkit Values (PDC)


        var container = this.instance.persistentDataContainer;

        //Clone container to avoid changes during serialization affecting it since nms nbt is unfortunately mutable
        //Also see PaperWorldPDC
        var newContainer = new CraftPersistentDataContainer(SlimeNMSBridgeImpl.PERSISTENT_DATA_TYPE_REGISTRY);
        newContainer.putAll(container.getTagsCloned());

        // Bukkit stores the relevant tag as a tag with the key "BukkitValues" in the tag we supply to it
        var adventureTag = Converter.convertTag(newContainer.toTagCompound());
        world.getExtraData().put("BukkitValues", adventureTag);
        // BTC-CORE (6.5): the level data is made anew at each load; without this the game time starts at 0 again.
        dev.btc.core.slime.WorldGameTime.store(world.getExtraData(), this.instance.getGameTime());

        return new SkeletonSlimeWorld(world.getName(),
                world.getLoader(),
                world.isReadOnly(),
                cloned,
                world.getExtraData(),
                world.getPropertyMap(),
                world.getDataVersion()
        );
    }

    /**
     * BTC-CORE: the chunks a save writes. A loaded chunk goes through {@code loaded} (its partial
     * serialization; {@code null} leaves a pruned one out); a stored chunk gets its own copy of the
     * extra data, which used to go to the serializer as the live map plugins were still writing.
     */
    public static Long2ObjectMap<SlimeChunk> savedChunks(Long2ObjectMap<SlimeChunk> stored, Function<NMSSlimeChunk, SlimeChunk> loaded) {
        Long2ObjectMap<SlimeChunk> saved = new Long2ObjectOpenHashMap<>();
        for (Long2ObjectMap.Entry<SlimeChunk> entry : stored.long2ObjectEntrySet()) {
            SlimeChunk chunk = entry.getValue() instanceof NMSSlimeChunk live ? loaded.apply(live) : SlimeChunkSkeleton.savedCopy(entry.getValue());
            if (chunk != null) saved.put(entry.getLongKey(), chunk);
        }
        return saved;
    }

    @Override
    public SlimePropertyMap getPropertyMap() {
        return this.propertyMap;
    }

    @Override
    public boolean isReadOnly() {
        return this.getLoader() == null || this.readOnly;
    }

    @Override
    public SlimeWorld clone(String worldName) {
        try {
            return clone(worldName, null);
        } catch (WorldAlreadyExistsException | IOException ignored) {
            return null; // Never going to happen
        }
    }

    @Override
    public SlimeWorld clone(String worldName, SlimeLoader loader) throws WorldAlreadyExistsException, IOException {
        if (this.getName().equals(worldName)) {
            throw new IllegalArgumentException("The clone world cannot have the same name as the original world!");
        }

        if (worldName == null) {
            throw new IllegalArgumentException("The world name cannot be null!");
        }
        if (loader != null) {
            if (loader.worldExists(worldName)) {
                throw new WorldAlreadyExistsException(worldName);
            }
        }

        //Make new worlds always non-read-only. if the provided loader is null, the fullClone method will set it to true again
        SlimeWorld cloned = SkeletonCloning.fullClone(worldName, ownedCopy(), loader, false);
        if (loader instanceof LockableSlimeLoader) {
            // BTC-CORE (AD-096): a shared source only takes a new world through an explicit, leased creation.
            AdvancedSlimePaperAPI.instance().createWorld(loader, cloned);
        } else if (loader != null) {
            loader.saveWorld(worldName, SlimeSerializer.serialize(cloned));
        }

        return cloned;
    }

    /**
     * BTC-CORE: what a save of this world would write, taken on a thread that owns it - the calling
     * thread if it does, the main thread otherwise. A clone made off that thread (an async task) used
     * to walk the chunk storage and read live chunks while the world ticked.
     */
    private SlimeWorld ownedCopy() {
        if (TickThread.isTickThreadFor(this.instance)) {
            return getSerializableCopy();
        }
        if (TickThread.isTickThread()) {
            // The thread of another world (parallel-world-ticking): the main thread is parked until
            // this very tick is over, waiting for it would never end.
            throw new IllegalStateException("World " + getName() + " cannot be cloned from the thread ticking another world ("
                    + Thread.currentThread().getName() + "): clone it from a task of Bukkit.getGlobalRegionScheduler(), or from an async thread");
        }
        if (Bukkit.isStopping()) {
            throw new IllegalStateException("World " + getName() + " cannot be cloned off the main thread while the server "
                    + "stops: the main thread no longer runs the task that copies it");
        }
        // Not NmsUtil.runSyncAndWait: it waits for good, and a stop that begins right after the test
        // above leaves the task in a scheduler that no longer runs.
        CompletableFuture<SlimeWorld> copy = new CompletableFuture<>();
        Bukkit.getScheduler().runTask(new InternalPlugin(), () -> MainThreadHandOff.fulfil(copy, this::getSerializableCopy));
        return MainThreadHandOff.await(copy, MainThreadHandOff.SLICE_MILLIS, Bukkit::isStopping,
                waited -> LOGGER.warn("Thread '{}' has been waiting {} ms for the main thread to copy world {} for a clone. If the main "
                        + "thread is itself waiting for that clone, neither ends: never block the main thread on a clone made off it.",
                        Thread.currentThread().getName(), waited, getName()),
                "copy world " + getName() + " for a clone");
    }

    @Override
    public int getDataVersion() {
        return SharedConstants.getCurrentVersion().dataVersion().version();
    }

    @Override
    public ConcurrentMap<String, BinaryTag> getExtraData() {
        return this.extra;
    }

    @Override
    public Collection<CompoundBinaryTag> getWorldMaps() {
        return List.of();
    }

    public SlimeLevelInstance getInstance() {
        return instance;
    }

    @Override
    public @NotNull PersistentDataContainer getPersistentDataContainer() {
        // The Bukkit world PDC is the authoritative container: it is the one serialized into the
        // "BukkitValues" extra tag on save (ASP #177, Szybks/AdvancedSlimePaper-Fixes 56093e05).
        return this.instance.persistentDataContainer;
    }

    public void promoteInChunkStorage(SlimeChunkLevel chunk) {
        chunkStorage.put(Util.chunkPosition(chunk.locX, chunk.locZ), chunk.getNmsSlimeChunk());
    }
}
