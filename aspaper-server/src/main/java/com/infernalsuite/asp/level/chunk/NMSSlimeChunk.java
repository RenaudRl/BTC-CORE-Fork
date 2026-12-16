package com.infernalsuite.asp.level.chunk;

import ca.spottedleaf.moonrise.patches.chunk_system.level.poi.PoiChunk;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder;
import com.infernalsuite.asp.Converter;
import com.infernalsuite.asp.api.utils.NibbleArray;
import com.infernalsuite.asp.api.world.SlimeChunk;
import com.infernalsuite.asp.api.world.SlimeChunkSection;
import com.infernalsuite.asp.util.NmsUtil;
import dev.btc.core.slime.EntityRestore;
import dev.btc.core.slime.EntitySaveFailures;
import dev.btc.core.slime.NbtStrings;
import com.mojang.serialization.Codec;
import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.ChunkEntitySlices;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.nbt.LongArrayBinaryTag;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.storage.TagValueOutput;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

public class NMSSlimeChunk implements SlimeChunk {
    private static final Logger LOGGER = LoggerFactory.getLogger(NMSSlimeChunk.class);

    private LevelChunk chunk;
    private final Map<String, BinaryTag> extra;
    private final CompoundBinaryTag upgradeData;
    /**
     * BTC-CORE (6.3): per entity of the chunk, the state it was last saved with (or stored with); one tag per loaded entity,
     * replaced at every save. Written by the thread that saves the chunk, concurrent in case a save runs beside another.
     */
    private final Map<UUID, CompoundBinaryTag> lastSaved = new ConcurrentHashMap<>();

    public NMSSlimeChunk(LevelChunk chunk, SlimeChunk reference) {
        this.chunk = chunk;
        // BTC-CORE: the very map of the stored chunk when it is a concurrent one, which the map of a
        // SlimeChunkSkeleton always is. The reference stays in the chunk storage until this chunk is
        // promoted, and a plugin that got it from the world meanwhile (CraftEngine through FAWE)
        // writes its map: a copy taken here would never see that write. Shared, the map may be
        // walked by the save pool while it is written - hence concurrent, never a plain HashMap.
        this.extra = reference == null ? new ConcurrentHashMap<>()
                : reference.getExtraData() instanceof ConcurrentMap<String, BinaryTag> live ? live
                : new ConcurrentHashMap<>(reference.getExtraData()); // a chunk of another implementation: its writes before the promotion are not seen
        this.upgradeData = reference == null ? null : reference.getUpgradeData();
        // BTC-CORE (6.3): the state its entities were stored with is the first they can be kept at; the reference is
        // replaced by this chunk in the storage at the promotion, so this does not hold what was already held.
        if (reference != null && !(reference instanceof NMSSlimeChunk) && reference.getEntities() != null) {
            for (CompoundBinaryTag stored : reference.getEntities()) {
                UUID id = uuidOf(stored);
                if (id != null) this.lastSaved.put(id, stored);
            }
        }
    }

    public void updatePersistentDataContainer() {
        this.extra.put("ChunkBukkitValues", Converter.convertTag(chunk.persistentDataContainer.toTagCompound()));
    }

    @Override
    public int getX() {
        return chunk.getPos().x();
    }

    @Override
    public int getZ() {
        return chunk.getPos().z();
    }

    @Override
    public SlimeChunkSection[] getSections() {
        SlimeChunkSection[] sections = new SlimeChunkSection[this.chunk.getSectionsCount()];
        LevelLightEngine lightEngine = chunk.getLevel().getChunkSource().getLightEngine();

        Registry<Biome> biomeRegistry = chunk.getLevel().registryAccess().lookupOrThrow(Registries.BIOME);

        for (int sectionId = 0; sectionId < chunk.getSections().length; sectionId++) {
            LevelChunkSection section = chunk.getSections()[sectionId];
            // Sections CANNOT be null in 1.18

            // Block Light Nibble Array
            NibbleArray blockLightArray = Converter.convertArray(lightEngine.getLayerListener(LightLayer.BLOCK).getDataLayerData(SectionPos.of(chunk.getPos(), chunk.getSectionYFromSectionIndex(sectionId))));

            // Sky light Nibble Array
            NibbleArray skyLightArray = Converter.convertArray(lightEngine.getLayerListener(LightLayer.SKY).getDataLayerData(SectionPos.of(chunk.getPos(), chunk.getSectionYFromSectionIndex(sectionId))));

            sections[sectionId] = SlimeChunkConverter.convertChunkSection(chunk.level.palettedContainerFactory().biomeContainerCodec(),
                    chunk.level.palettedContainerFactory().blockStatesContainerCodec(), section, blockLightArray, skyLightArray);
        }

        return sections;
    }

    @Override
    public @Nullable ListBinaryTag getFluidTicks() {
        return SlimeChunkConverter.convertSavedFluidTicks(this.chunk.getTicksForSerialization(chunk.level.getGameTime()).fluids());
    }

    @Override
    public @Nullable CompoundBinaryTag getPoiChunkSections() {
        NewChunkHolder chunkHolder = NmsUtil.getChunkHolder(chunk);
        if(chunkHolder == null) return null;

        PoiChunk slices = chunkHolder.getPoiChunk();
        return getPoiChunkSections(slices);
    }

    public CompoundBinaryTag getPoiChunkSections(PoiChunk poiChunk) {
        return SlimeChunkConverter.toSlimeSections(poiChunk);
    }

    @Override
    public @Nullable ListBinaryTag getBlockTicks() {
        return SlimeChunkConverter.convertSavedBlockTicks(this.chunk.getTicksForSerialization(chunk.level.getGameTime()).blocks());
    }

    @Override
    public CompoundBinaryTag getHeightMaps() {
        CompoundBinaryTag.Builder heightMapsTagBuilder = CompoundBinaryTag.builder();

        this.chunk.heightmaps.forEach((type, map) -> {
            if (type.keepAfterWorldgen()) {
                heightMapsTagBuilder.put(type.name(), LongArrayBinaryTag.longArrayBinaryTag(map.getRawData()));
            }
        });

        return heightMapsTagBuilder.build();
    }

    @Override
    public List<CompoundBinaryTag> getTileEntities() {
        Collection<BlockEntity> blockEntities = this.chunk.blockEntities.values();
        List<CompoundBinaryTag> tileEntities = new ArrayList<>(blockEntities.size());

        for (BlockEntity entity : blockEntities) {
            // BTC-CORE (6.2): one block entity that cannot be saved no longer fails the whole chunk - at its unload
            // that cost the chunk its mobs and the rest of the unload batch, at a world save the whole save. It is
            // left out and reported, as an entity that cannot be saved is (getEntities).
            try {
                CompoundTag entityNbt = entity.saveWithFullMetadata(net.minecraft.server.MinecraftServer.getServer().registryAccess());
                tileEntities.add(Converter.convertTag(entityNbt));
            } catch (final Exception e) {
                LOGGER.error("Could not save the block entity {} at {} of chunk {}: it is left out of the chunk's data",
                        entity.getType(), entity.getBlockPos(), this.chunk.getPos(), e);
            }
        }

        return tileEntities;
    }

    @Override
    public List<CompoundBinaryTag> getEntities() {
        NewChunkHolder chunkHolder = NmsUtil.getChunkHolder(chunk);
        if(chunkHolder == null) return new ArrayList<>();

        ChunkEntitySlices slices = chunkHolder.getEntityChunk();
        return getEntities(slices);
    }

    public List<CompoundBinaryTag> getEntities(ChunkEntitySlices slices) {
        if (slices == null) return new ArrayList<>();
        List<CompoundBinaryTag> entities = new ArrayList<>(slices.entities.size());
        Set<UUID> present = new HashSet<>();

        try(final ProblemReporter.ScopedCollector scopedCollector = new ProblemReporter.ScopedCollector(ChunkAccess.problemPath(chunk.getPos()), LOGGER))  {
            // Work by <gunther@gameslabs.net>
            for (Entity entity : slices.entities) {
                present.add(entity.getUUID());
                try {
                    TagValueOutput tagValueOutput = TagValueOutput.createWithContext(scopedCollector, entity.registryAccess());

                    if (entity.save(tagValueOutput)) {
                        CompoundBinaryTag saved = Converter.convertTag(tagValueOutput.buildResult());
                        // BTC-CORE (6.8): a string the NBT format cannot write (writeUTF: 65 535 bytes) failed the save of the
                        // whole world, for as long as the entity lived. The entity is treated as one that cannot be saved.
                        String unwritable = NbtStrings.firstUnwritable(saved);
                        if (unwritable != null) throw new IllegalStateException("its data holds a " + unwritable + ", more than the NBT format can write");
                        entities.add(saved);
                        this.lastSaved.put(entity.getUUID(), saved);
                    }
                } catch (final Exception e) {
                    // BTC-CORE (6.3): the entity that cannot be saved no longer drops out of the chunk when its last
                    // known state exists; the others, and the save of the world, are not affected either way.
                    keepLastKnown(entity, e, entities);
                }
            }
        }
        this.lastSaved.keySet().retainAll(present); // what is not in the chunk any more has no state to keep

        return entities;
    }

    /**
     * BTC-CORE (6.3): {@code entity} could not be saved. Its last known state - written by an earlier save of this chunk, or
     * read from the file the chunk was loaded from - goes into the chunk instead; without one the entity is left out,
     * counted and logged (type, UUID, position).
     */
    private void keepLastKnown(Entity entity, Exception failure, List<CompoundBinaryTag> entities) {
        CompoundBinaryTag known = this.lastSaved.get(entity.getUUID());
        if (known != null && EntityRestore.restorable(known)) {
            // Not as it was: what carries items is left out, or a player who emptied a chest and made the save fail would
            // get its content back. The whole old copy is in the log, for an admin to restore by hand.
            entities.add(EntityRestore.withoutItems(known));
            EntitySaveFailures.kept();
            LOGGER.error("Entity {} {} at {} in world {} (chunk {}) could not be saved: it is written with the state it was last saved "
                    + "with, WITHOUT its items, equipment and inventory. Its last saved copy, to restore by hand if it held something: {}",
                    entity.getType(), entity.getUUID(), entity.position(), this.worldName(), this.chunk.getPos(), snbt(known), failure);
            return;
        }
        EntitySaveFailures.lost();
        LOGGER.warn("Entity {} {} at {} in world {} (chunk {}) could not be saved and has no earlier state it may be written with: it is not "
                + "in the chunk that is written.", entity.getType(), entity.getUUID(), entity.position(), this.worldName(),
                this.chunk.getPos(), failure);
    }

    /** Only for the log of a failure: it must not raise another one. */
    private String worldName() {
        try {
            return this.chunk.getLevel().getWorld().getName();
        } catch (RuntimeException unknown) {
            return "?";
        }
    }

    private static String snbt(CompoundBinaryTag tag) {
        try {
            return net.kyori.adventure.nbt.TagStringIO.tagStringIO().asString(tag);
        } catch (java.io.IOException unwritable) {
            return String.valueOf(tag);
        }
    }

    /** BTC-CORE (6.3): the UUID of an entity, of the state it was stored with, when that state has one. */
    private static UUID uuidOf(CompoundBinaryTag entity) {
        int[] ints = entity.getIntArray("UUID");
        return ints.length == 4 ? net.minecraft.core.UUIDUtil.uuidFromIntArray(ints) : null;
    }


    @Override
    public Map<String, BinaryTag> getExtraData() {
        return extra;
    }

    @Override
    public CompoundBinaryTag getUpgradeData() {
        return upgradeData;
    }

    public LevelChunk getChunk() {
        return chunk;
    }

    public void setChunk(LevelChunk chunk) {
        this.chunk = chunk;
    }

}
