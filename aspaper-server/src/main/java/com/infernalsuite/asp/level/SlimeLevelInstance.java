package com.infernalsuite.asp.level;

import ca.spottedleaf.concurrentutil.util.Priority;
import ca.spottedleaf.moonrise.common.util.TickThread;
import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.ChunkEntitySlices;
import ca.spottedleaf.moonrise.patches.chunk_system.level.poi.PoiChunk;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.ChunkLoadTask;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.GenericDataLoadTask;
import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.infernalsuite.asp.AdvancedSlimePaper;
import com.infernalsuite.asp.Converter;
import com.infernalsuite.asp.api.exceptions.WorldLockedException;
import com.infernalsuite.asp.api.loaders.LockableSlimeLoader;
import com.infernalsuite.asp.level.moonrise.ChunkDataLoadTask;
import com.infernalsuite.asp.level.moonrise.SlimeEntityDataLoader;
import com.infernalsuite.asp.level.moonrise.SlimePoiDataLoader;
import com.infernalsuite.asp.serialization.slime.SlimeSerializer;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.api.world.SlimeWorldInstance;
import com.infernalsuite.asp.api.world.properties.SlimeProperties;
import com.infernalsuite.asp.api.world.properties.SlimePropertyMap;
import com.mojang.logging.LogUtils;
import dev.btc.core.world.WorldTickLoop;
import io.papermc.paper.world.PaperWorldLoader;
import io.papermc.paper.world.saveddata.PaperLevelOverrides;
import io.papermc.paper.world.saveddata.PaperWorldPDC;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.util.TriState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.ProgressListener;
import net.minecraft.util.Util;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.minecraft.world.level.validation.DirectoryValidator;
import org.apache.commons.io.FileUtils;
import org.bukkit.Bukkit;
import org.bukkit.event.world.WorldSaveEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.spigotmc.AsyncCatcher;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;

public class SlimeLevelInstance extends ServerLevel {


    public static LevelStorageSource.LevelStorageAccess CUSTOM_LEVEL_STORAGE_ACCESS;
    private static final Logger LOGGER = LogUtils.getClassLogger();

    static {
        try {
            Path path = Files.createTempDirectory("swm-" + UUID.randomUUID().toString().substring(0, 5)).toAbsolutePath();
            DirectoryValidator directoryvalidator = LevelStorageSource.parseValidator(path.resolve("allowed_symlinks.txt"));
            CUSTOM_LEVEL_STORAGE_ACCESS = new LevelStorageSource(path, path, directoryvalidator, DataFixers.getDataFixer())
                    .createAccess("slime");

            FileUtils.forceDeleteOnExit(path.toFile());

        } catch (IOException ex) {
            throw new IllegalStateException("Couldn't create dummy file directory.", ex);
        }
    }

    /** Threads that serialize and write the saves; also how many saves a parallel shutdown keeps unfinished. */
    public static final int WORLD_SAVER_THREADS = 4;
    private static final ExecutorService WORLD_SAVER_SERVICE = Executors.newFixedThreadPool(WORLD_SAVER_THREADS, new ThreadFactoryBuilder()
            .setNameFormat("SWM Pool Thread #%1$d").build());

    private final Object saveLock = new Object();
    private final boolean isFlat;
    /**
     * BTC-CORE (AD-096): the lease generation every save of this instance is written under, taken
     * from the loader when the world is loaded; {@code null} when its source is not lockable or
     * holds no lease on it — every save is then refused. Never changes: a lease lost is lost for
     * this instance, whatever happens to the world afterwards.
     */
    private final @Nullable Long lockGeneration;
    private final dev.btc.core.slime.SaveChain saves = new dev.btc.core.slime.SaveChain();
    /** BTC-CORE (5.1): who the saves of this world are aligned with; fed by SaveAlignmentListener, dies with the world. */
    private final dev.btc.core.playerdata.SaveAlignment saveAlignment = new dev.btc.core.playerdata.SaveAlignment(System::nanoTime);
    /**
     * BTC-CORE (world.quarantine): set when this world leaves the server after a failing tick, from
     * the moment nothing more of it may be written. Never cleared: the instance does not come back.
     */
    private volatile boolean savesRefused;

    public SlimeLevelInstance(SlimeBootstrap slimeBootstrap, PrimaryLevelData primaryLevelData,
                              ResourceKey<net.minecraft.world.level.Level> dimensionKey,
                              ResourceKey<LevelStem> levelStemKey, LevelStem levelStem,
                              org.bukkit.World.Environment environment) throws IOException {
        WorldGenSettings settings = WorldGenSettings.of(
                // BTC-CORE: seed stable par nom de monde (au lieu d'aléatoire à chaque chargement), car le client
                // Voxy range ses LOD sous (adresse, hash du seed, dimension) : un seed qui change = cache vide.
                new WorldOptions(UUID.nameUUIDFromBytes(slimeBootstrap.initial().getName()
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)).getMostSignificantBits(), false, false),
                MinecraftServer.getServer().registryAccess()
        );
        ConcurrentMap<String, BinaryTag> initialExtraData = slimeBootstrap.initial().getExtraData();
        PaperWorldPDC pdc = null;
        if(initialExtraData.containsKey("BukkitValues")) {
            pdc = PaperWorldPDC.CODEC.parse(NbtOps.INSTANCE, Converter.convertTag(initialExtraData.get("BukkitValues")))
                    .getOrThrow();
        }

        final PaperWorldLoader.LoadedWorldData data = new PaperWorldLoader.LoadedWorldData(
                slimeBootstrap.initial().getName(),
                slimeBootstrap.generateId(), // BTC-CORE: random per load, or derived from the name with world.stable-uuid
                pdc,
                PaperLevelOverrides.createFromLiveLevelData(primaryLevelData)
        );

        SlimePropertyMap propertyMap = slimeBootstrap.initial().getPropertyMap();
        data.levelOverrides().setSpawn(
                new LevelData.RespawnData(
                        GlobalPos.of(
                                ResourceKey.create(Registries.DIMENSION, dimensionKey.identifier()),
                                new BlockPos(
                                        propertyMap.getValue(SlimeProperties.SPAWN_X),
                                        propertyMap.getValue(SlimeProperties.SPAWN_Y),
                                        propertyMap.getValue(SlimeProperties.SPAWN_Z)
                                )
                        ),
                        Mth.wrapDegrees(propertyMap.getValue(SlimeProperties.SPAWN_YAW)),
                        Mth.wrapDegrees(0F)
                )
        );
        data.levelOverrides().setDifficulty(Difficulty.valueOf(propertyMap.getValue(SlimeProperties.DIFFICULTY).toUpperCase()));
        data.levelOverrides().attach(primaryLevelData, dimensionKey);
        data.levelOverrides().setInitialized(true);

        super(
                slimeBootstrap,
                MinecraftServer.getServer(),
                Util.backgroundExecutor(),
                CUSTOM_LEVEL_STORAGE_ACCESS,
                settings,
                dimensionKey,
                levelStem,

                false,
                0L,
                Collections.emptyList(),
                true,
                levelStemKey,

                environment,
                null,
                null,
                new ReadOnlyDimensionDataStorage(CUSTOM_LEVEL_STORAGE_ACCESS.getDimensionPath(dimensionKey), MinecraftServer.getServer().getFixerUpper(), MinecraftServer.getServer().registryAccess()),
                data
        );
        this.isFlat = slimeBootstrap.initial().getPropertyMap().getValue(SlimeProperties.WORLD_TYPE).equalsIgnoreCase("flat");
        this.lockGeneration = slimeBootstrap.initial().getLoader() instanceof LockableSlimeLoader lockable
                ? lockable.heldLocks().get(slimeBootstrap.initial().getName())
                : null;

        this.slimeInstance = new SlimeInMemoryWorld(slimeBootstrap, this);

        super.getChunkSource().setSpawnSettings(propertyMap.getValue(SlimeProperties.ALLOW_MONSTERS), propertyMap.getValue(SlimeProperties.ALLOW_ANIMALS));


        propertyMap.getOptionalValue(SlimeProperties.PVP)
                .ifPresent(val -> getGameRules().set(GameRules.PVP, val, this));

        this.entityDataController = new SlimeEntityDataLoader(
                new ca.spottedleaf.moonrise.patches.chunk_system.io.datacontroller.EntityDataController.EntityRegionFileStorage(
                        new RegionStorageInfo(CUSTOM_LEVEL_STORAGE_ACCESS.getLevelId(), dimensionKey, "entities"),
                        CUSTOM_LEVEL_STORAGE_ACCESS.getDimensionPath(dimensionKey).resolve("entities"),
                        MinecraftServer.getServer().forceSynchronousWrites()
                ),
                this.chunkTaskScheduler,
                this
        );
        this.poiDataController = new SlimePoiDataLoader(this, this.chunkTaskScheduler);
    }

    @Override
    public boolean isFlat() {
        return isFlat;
    }

    @Override
    public @NotNull ChunkGenerator getGenerator(SlimeBootstrap slimeBootstrap) {
        String biomeStr = slimeBootstrap.initial().getPropertyMap().getValue(SlimeProperties.DEFAULT_BIOME);
        ResourceKey<Biome> biomeKey = ResourceKey.create(Registries.BIOME, Identifier.parse(biomeStr));
        Holder<Biome> defaultBiome = MinecraftServer.getServer().registryAccess().lookupOrThrow(Registries.BIOME).get(biomeKey).orElseThrow();
        return new SlimeLevelGenerator(defaultBiome, this);
    }

    @Override
    public void save(@Nullable ProgressListener progressUpdate, boolean forceSave, boolean savingDisabled, boolean close) {
        if (!savingDisabled) save();
    }

    public void unload(@NotNull LevelChunk chunk, ChunkEntitySlices slices, PoiChunk poiChunk) {
        slimeInstance.unload(chunk, slices, poiChunk);
    }

    /** BTC-CORE (6.4): the entity data of chunk {@code x, z} unloads with no chunk to go with it; see {@link SlimeInMemoryWorld#unloadEntitiesWithoutChunk}. */
    public void unloadEntitiesWithoutChunk(int x, int z, ChunkEntitySlices slices) {
        slimeInstance.unloadEntitiesWithoutChunk(x, z, slices);
    }

    @Override
    public void saveIncrementally(boolean doFull) {
        if(doFull) {
            //Avoid doing the internal save because it saves the level.dat into the temp folder. That causes pterodactyl users to have issues.
            save();
        }
    }

    public Future<?> save() {
        AsyncCatcher.catchOp("SWM world save");
        // BTC-CORE (parallel-world-ticking): the copy a save takes reads the live chunks of this world,
        // which only its own thread or the main thread may do. Asked on the thread of another world (a
        // listener, /save-all of a command block), the save is made by the main thread once every world
        // has ticked. Nothing here waits for it: the main thread is parked until the calling world's
        // tick ends.
        if (WorldTickLoop.PARALLEL && !TickThread.isTickThreadFor(this)) {
            CompletableFuture<Object> later = new CompletableFuture<>();
            if (WorldTickLoop.deferToMain(() -> this.saveLater(later))) return later;
            TickThread.ensureTickThread(this, "Cannot save a world from a thread that ticks nothing: save it from a task of Bukkit.getGlobalRegionScheduler()");
        }
        return this.saveNow(true);
    }

    /**
     * BTC-CORE (slime-world.save.parallel-shutdown): {@link #save()} without the wait a stopped
     * server adds to it. The copy is taken here, on the calling thread, which must own this world
     * (the main thread, in the stop sequence); the caller waits for the future, and may start the
     * save of other worlds meanwhile. Lease, quarantine and order of the saves are those of every save.
     */
    public CompletableFuture<?> submitSave() {
        AsyncCatcher.catchOp("SWM world save");
        TickThread.ensureTickThread(this, "Cannot start the save of a world off the thread that owns it");
        return this.saveNow(false);
    }

    /** BTC-CORE (parallel-world-ticking): the save another world's thread asked for, on the main thread. */
    private void saveLater(CompletableFuture<Object> asked) {
        if (MinecraftServer.getServer().getLevel(this.dimension()) != this) {
            // Its unload decided whether it was saved: a save made now could write a world unloaded without one.
            LOGGER.warn("World {} left the server before the save asked on the thread of another world was made: it is not saved again.",
                this.slimeInstance.getName());
            asked.completeExceptionally(new IOException("World " + this.slimeInstance.getName() + " was unloaded before it was saved"));
            return;
        }
        this.saveNow(true).whenComplete((done, failure) -> {
            if (failure == null) asked.complete(null);
            else asked.completeExceptionally(failure);
        });
    }

    /** @param waitWhenStopped false only for {@link #submitSave()}, whose caller waits itself */
    private CompletableFuture<?> saveNow(boolean waitWhenStopped) {
        try {
            if (!this.slimeInstance.isReadOnly() && this.slimeInstance.getLoader() != null) {
                Bukkit.getPluginManager().callEvent(new WorldSaveEvent(getWorld()));

                //this.getChunkSource().save(forceSave);
                if (waitWhenStopped && MinecraftServer.getServer().isStopped()) { // Make sure the world gets saved before stopping the server by running it from the main thread
                    saveInternal().get(); // Async wait for it to finish
                } else {
                    return this.saveInternal();
                }
            }
        } catch (Throwable e) {
            LOGGER.error("There was a problem saving the SlimeLevelInstance {}", serverLevelData.getLevelName(), e);
            return CompletableFuture.failedFuture(e);
        }
        return CompletableFuture.completedFuture(null);
    }

    private CompletableFuture<?> saveInternal() {
        synchronized (saveLock) { // Don't want to save the SlimeWorld from multiple threads simultaneously
            SlimeWorldInstance slimeWorld = this.slimeInstance;
            // BTC-CORE (world.quarantine): checked here, where every save ends up - the autosave, a
            // plugin, the stop sequence, the crash of another world.
            IOException refusal = saveRefusal();
            if (refusal != null) {
                LOGGER.warn("World {} is not saved: it is quarantined after a failing tick, and leaves the server as "
                        + "it was last saved.", slimeWorld.getName());
                return CompletableFuture.failedFuture(refusal);
            }
            // BTC-CORE (AD-096): on a shared source, write only under this instance's own lease.
            LockableSlimeLoader lockable = slimeWorld.getLoader() instanceof LockableSlimeLoader l ? l : null;
            if (lockable != null && (lockGeneration == null || !lockGeneration.equals(lockable.heldLocks().get(slimeWorld.getName()))
                    || AdvancedSlimePaper.instance().isLeaseLost(slimeWorld.getName()))) {
                return refusedSave();
            }
            LOGGER.debug("Saving world {}...", this.slimeInstance.getName());
            long start = System.currentTimeMillis();

            SlimeWorld world = this.slimeInstance.getSerializableCopy();
            // BTC-CORE (AD-096, 5.5): written after the save in progress, whatever its outcome, so an older
            // copy never lands after a newer one; and at most one save waits: a later request replaces it (this
            // copy is the newest) and its caller is completed by the write of the newest copy.
            CompletableFuture<Void> save = this.saves.then(() -> {
                try {
                    byte[] serializedWorld = SlimeSerializer.serialize(world);
                    long saveStart = System.currentTimeMillis();
                    if (lockable != null) lockable.saveWorld(slimeWorld.getName(), serializedWorld, lockGeneration);
                    else slimeWorld.getLoader().saveWorld(slimeWorld.getName(), serializedWorld);
                    this.saveAlignment.onWritten(); // BTC-CORE (5.1): stamped only once the write has succeeded
                    LOGGER.debug("World {} serialized in {}ms and saved in {}ms.", slimeWorld.getName(), saveStart - start, System.currentTimeMillis() - saveStart);
                } catch (WorldLockedException refused) {
                    // A failure, not a success: the caller of saveWorld sees it, the data stays as it was.
                    LOGGER.warn("World {} was not saved: the source refused it. {}", slimeWorld.getName(), refused.getMessage());
                    throw new CompletionException(refused);
                } catch (Exception ex) {
                    LOGGER.error("There was an issue saving world {} asynchronously.", slimeWorld.getName(), ex);
                    throw new CompletionException(ex);
                }
            }, WORLD_SAVER_SERVICE);
            // BTC-CORE (6.10): known by world name from the moment it is submitted - the unload save outlives this
            // instance, and the file source of the islands has no lease to make the next read wait for it.
            AdvancedSlimePaper.instance().trackSave(slimeWorld.getName(), save);
            return save;
        }
    }

    /** BTC-CORE (AD-096): a save this server may not write, because it does not hold the world's lease. */
    private CompletableFuture<?> refusedSave() {
        String name = this.slimeInstance.getName();
        if (AdvancedSlimePaper.instance().leasesStopped()) {
            LOGGER.info("World {} is not saved again: it was saved before its lease was released at shutdown.", name);
            return CompletableFuture.completedFuture(null);
        }
        LOGGER.warn("World {} is not saved: this server does not hold its lease (lost to another server, or never "
                + "taken). Its data in the source is left untouched.", name);
        return CompletableFuture.failedFuture(new WorldLockedException(name));
    }

    /** BTC-CORE (world.quarantine): from now on every save of this world is refused. Any thread. */
    public void refuseSaves() {
        this.savesRefused = true;
    }

    /**
     * BTC-CORE (world.quarantine): why this world may not be saved, {@code null} when it may. An
     * {@link IOException}, which is what {@code saveWorld} declares; still asked once the world is
     * unloaded, so that the instance a plugin kept cannot be written back either.
     */
    public @Nullable IOException saveRefusal() {
        return this.savesRefused ? new IOException("World " + this.slimeInstance.getName()
                + " is quarantined after a failing tick: its saves are refused") : null;
    }

    /** BTC-CORE (AD-096): the lease generation this instance writes under, {@code null} for none. */
    public @Nullable Long lockGeneration() {
        return this.lockGeneration;
    }

    /** BTC-CORE (5.1): see {@link #saveAlignment}. */
    public dev.btc.core.playerdata.SaveAlignment saveAlignment() {
        return this.saveAlignment;
    }

    /** BTC-CORE (AD-096): the last save submitted for this world; its lease is released after it. */
    public CompletableFuture<?> pendingSave() {
        return this.saves.last();
    }

    public SlimeWorldInstance getSlimeInstance() {
        return this.slimeInstance;
    }

    public ChunkDataLoadTask getLoadTask(ChunkLoadTask task, ChunkTaskScheduler scheduler, ServerLevel world, int chunkX, int chunkZ, Priority priority, Consumer<GenericDataLoadTask.TaskResult<ChunkAccess, Throwable>> onRun) {
        return new ChunkDataLoadTask(task, scheduler, world, chunkX, chunkZ, priority, onRun);
    }

    public void deleteTempFiles() {
        // BTC-CORE (AD-096): called by CraftServer.unloadWorld once the unload save, if any, was submitted.
        AdvancedSlimePaper.instance().onWorldClosed(this);
        WORLD_SAVER_SERVICE.execute(() -> {
            Path path = CUSTOM_LEVEL_STORAGE_ACCESS.getDimensionPath(this.dimension());
            try {
                // We do this manually and not use the deleteLevel function as it would cause a level deleted message
                // to appear in the log which might be confusing for our users
                Files.walkFileTree(path, new SimpleFileVisitor<>() {
                    @Override
                    public @NotNull FileVisitResult visitFile(Path file, @NotNull BasicFileAttributes attrs) throws IOException {
                        if (!file.equals(path)) {
                            Files.deleteIfExists(file);
                        }

                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public @NotNull FileVisitResult postVisitDirectory(Path dir, @javax.annotation.Nullable IOException exception) throws IOException {
                        if (exception != null) {
                            throw exception;
                        } else {
                            if (dir.equals(CUSTOM_LEVEL_STORAGE_ACCESS.getDimensionPath(dimension()))) {
                                Files.deleteIfExists(path);
                            }

                            Files.deleteIfExists(dir);
                            return FileVisitResult.CONTINUE;
                        }
                    }
                });
            } catch (IOException e) {
                LOGGER.warn("Unable to delete temp level directory" , e);
            }
        });
    }
}
