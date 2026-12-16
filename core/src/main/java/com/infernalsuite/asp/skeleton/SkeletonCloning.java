package com.infernalsuite.asp.skeleton;

import com.infernalsuite.asp.util.Util;
import com.infernalsuite.asp.api.loaders.SlimeLoader;
import com.infernalsuite.asp.api.utils.NibbleArray;
import com.infernalsuite.asp.api.world.SlimeChunk;
import com.infernalsuite.asp.api.world.SlimeChunkSection;
import com.infernalsuite.asp.api.world.SlimeWorld;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.kyori.adventure.nbt.CompoundBinaryTag;

import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SkeletonCloning {

    /**
     * BTC-CORE {@code slime-world.clone.share-sections}, set by BTCCoreConfig: a clone keeps the stored
     * sections of its source instead of copying their light. Safe while nothing writes the light of a
     * stored section in place (a loaded chunk copies it, a save builds new sections).
     */
    public static volatile boolean shareSections; // set by the main thread at startup, read by the threads that clone

    public static SkeletonSlimeWorld fullClone(String worldName, SlimeWorld world, SlimeLoader loader, boolean readOnly) {
        return new SkeletonSlimeWorld(worldName,
                loader == null ? world.getLoader() : loader,
                loader == null || readOnly,
                cloneChunkStorage(world.getChunkStorage()),
                new ConcurrentHashMap<>(world.getExtraData()),
                world.getPropertyMap().clone(),
                world.getDataVersion());
    }

    public static SkeletonSlimeWorld weakCopy(SlimeWorld world) {
        Long2ObjectMap<SlimeChunk> cloned = new Long2ObjectOpenHashMap<>();
        for (SlimeChunk chunk : world.getChunkStorage()) {
            long pos = Util.chunkPosition(chunk.getX(), chunk.getZ());

            cloned.put(pos, chunk);
        }

        return new SkeletonSlimeWorld(world.getName(),
                world.getLoader(),
                world.isReadOnly(),
                cloned,
                new ConcurrentHashMap<>(world.getExtraData()),
                world.getPropertyMap().clone(),
                world.getDataVersion());
    }


    private static Long2ObjectMap<SlimeChunk> cloneChunkStorage(Collection<SlimeChunk> slimeChunkMap) {
        Long2ObjectMap<SlimeChunk> cloned = new Long2ObjectOpenHashMap<>();
        // BTC-CORE (6.6): a clone has entities of its own. Asked once per chunk (a partially serialized chunk converts them on each call).
        Map<SlimeChunk, List<CompoundBinaryTag>> entitiesOf = new IdentityHashMap<>();
        for (SlimeChunk chunk : slimeChunkMap) {
            entitiesOf.put(chunk, chunk.getEntities());
        }
        Map<UUID, UUID> newUuids = CloneEntityUuids.newUuids(entitiesOf.values());
        for (SlimeChunk chunk : slimeChunkMap) {
            long pos = Util.chunkPosition(chunk.getX(), chunk.getZ());

            SlimeChunkSection[] sections = chunk.getSections(); // BTC-CORE: once - a PartiallySerializedSlimeChunk encodes all its sections on each call
            SlimeChunkSection[] copied = new SlimeChunkSection[sections.length];
            for (int i = 0; i < copied.length; i++) {
                SlimeChunkSection original = sections[i];
                if (original == null) continue; // This shouldn't happen, yet it does, not gonna figure out why.
                if (shareSections && original instanceof SlimeChunkSectionSkeleton stored) {
                    copied[i] = stored; // BTC-CORE: never written once stored - tags are immutable, a loaded chunk copies the light
                    continue;
                }

                NibbleArray blockLight = original.getBlockLight();
                NibbleArray skyLight = original.getSkyLight();

                copied[i] = new SlimeChunkSectionSkeleton(
                        original.getBlockStatesTag(), //No need to copy block states since adventure nbt is immutable
                        original.getBiomeTag(), //No need to copy biome since adventure nbt is immutable
                        blockLight == null ? null : blockLight.clone(),
                        skyLight == null ? null : skyLight.clone()
                );
            }

            cloned.put(pos,
                    new SlimeChunkSkeleton(
                            chunk.getX(),
                            chunk.getZ(),
                            copied,
                            chunk.getHeightMaps(), //No need to copy heightmaps since adventure nbt is immutable
                            CloneEntityUuids.rewriteAll(chunk.getTileEntities(), newUuids), //No need to copy contents since adventure nbt is immutable
                            CloneEntityUuids.rewriteAll(entitiesOf.get(chunk), newUuids), //Same, but with the UUIDs of the clone's own entities
                            new ConcurrentHashMap<>(chunk.getExtraData()),
                            null,
                            chunk.getPoiChunkSections(),
                            chunk.getBlockTicks(),
                            chunk.getFluidTicks()
                    ));
        }

        return cloned;
    }
}
