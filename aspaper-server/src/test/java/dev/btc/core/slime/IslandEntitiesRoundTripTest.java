package dev.btc.core.slime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.ChunkEntitySlices;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder;
import com.infernalsuite.asp.AdvancedSlimePaper;
import com.infernalsuite.asp.SlimeNMSBridgeImpl;
import com.infernalsuite.asp.api.exceptions.UnknownWorldException;
import com.infernalsuite.asp.api.loaders.SlimeLoader;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.api.world.properties.SlimeProperties;
import com.infernalsuite.asp.api.world.properties.SlimePropertyMap;
import com.infernalsuite.asp.level.SlimeBootstrap;
import com.infernalsuite.asp.level.SlimeInMemoryWorld;
import com.infernalsuite.asp.level.SlimeLevelInstance;
import com.infernalsuite.asp.level.chunk.NMSSlimeChunk;
import com.infernalsuite.asp.level.chunk.SlimeChunkLevel;
import com.infernalsuite.asp.level.moonrise.SlimeEntityDataLoader;
import com.infernalsuite.asp.serialization.slime.SlimeSerializer;
import com.infernalsuite.asp.serialization.slime.reader.SlimeWorldReaderRegistry;
import com.infernalsuite.asp.skeleton.SkeletonSlimeWorld;
import com.mojang.datafixers.util.Either;
import io.papermc.paper.configuration.ConfigurationPart;
import io.papermc.paper.configuration.WorldConfiguration;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.equine.Donkey;
import net.minecraft.world.entity.animal.equine.Horse;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.entity.npc.villager.VillagerType;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.storage.TagValueOutput;
import org.bukkit.NamespacedKey;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataContainer;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 6.1 - the mobs of an island survive what a Slime world does to them: the chunk is unloaded and loaded again, the
 * whole world is written to its file and read back. A player never loses a mob of their island.
 *
 * <p>Level of integration. The Slime half is the real code: {@link SlimeInMemoryWorld#unload} and
 * {@link SlimeInMemoryWorld#getSerializableCopy} (so {@code NMSSlimeChunk#getEntities} and
 * {@code PartiallySerializedSlimeChunk#of}), {@link SlimeSerializer} and the v13 reader, then
 * {@link SlimeEntityDataLoader#readData} and {@code ChunkEntitySlices#readEntities}. The Minecraft half is real too:
 * entities are real {@code Horse}, {@code Villager}, {@code ItemFrame}... saved by {@code Entity#save} and loaded by
 * {@code EntityType#loadEntitiesRecursive}, with the full vanilla registries. What is not real: the level (a Mockito
 * mock; a ServerLevel cannot be built without a server), the chunk (a mocked {@code SlimeChunkLevel} with no block
 * section), the chunk holder that hands out the entity slices, and {@code CraftEntity} (a mock that keeps the real
 * PDC code, {@code CraftEntity.getEntity} needs a CraftServer). So the entity lookup, ticking and the loader's disk
 * threads are not exercised: a leash is checked as what is saved (the delayed holder), not as a tied animal.
 */
class IslandEntitiesRoundTripTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(IslandEntitiesRoundTripTest.class);

    private static final int CHUNK_X = 3;
    private static final int CHUNK_Z = -2;
    private static final BlockPos POST = new BlockPos(CHUNK_X * 16 + 4, 65, CHUNK_Z * 16 + 5);
    private static final long RESTOCK_TIME = 123_456L;

    private static RegistryAccess registries;

    private MockedStatic<CraftEntity> craftEntities;

    @BeforeAll
    static void bootstrapRegistries() {
        // The registries of a running server: damage types, enchantments and biomes are data-driven.
        org.bukkit.support.RegistryHelper.setup(FeatureFlags.VANILLA_SET);
        registries = org.bukkit.support.RegistryHelper.registryAccess();
    }

    @BeforeEach
    void stubCraftEntities() {
        craftEntities = mockStatic(CraftEntity.class);
        craftEntities.when(() -> CraftEntity.getEntity(any(), any(Entity.class)))
            .thenAnswer(call -> craftEntity(call.getArgument(1)));
    }

    @AfterEach
    void releaseCraftEntities() {
        craftEntities.close();
    }

    // ------------------------------------------------------------------ the tests

    @Test
    void the_mobs_of_an_island_survive_the_unload_and_the_reload_of_their_chunk() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();

        island.unload(); // the chunk leaves memory: SlimeInMemoryWorld#unload keeps its entities in the chunk storage
        List<Entity> reloaded = island.load(island.level);

        assertSurvived(scene, reloaded);
    }

    @ParameterizedTest
    @ValueSource(strings = {"never", "aggressive"})
    void the_mobs_of_an_island_survive_the_save_of_the_world_and_its_reading_back(String pruning) throws Exception {
        SlimePropertyMap properties = new SlimePropertyMap();
        properties.setValue(SlimeProperties.CHUNK_PRUNING, pruning);
        Island island = new Island("island", properties);
        Scene scene = island.populate();

        island.unload();
        Island reread = island.writeAndReadBack("island");
        List<Entity> reloaded = reread.load(reread.level);

        assertSurvived(scene, reloaded);
    }

    @Test
    void the_mobs_of_a_chunk_still_loaded_when_the_world_is_saved_survive_the_save_and_the_reading_back() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();

        island.promote(); // the chunk stays loaded: the save reads the live entities, not a stored copy
        Island reread = island.writeAndReadBack("island");
        List<Entity> reloaded = reread.load(reread.level);

        assertSurvived(scene, reloaded);
    }

    // ------------------------------------------------------------------ 6.10: the world is read again while its last save is still written

    /**
     * The unload save of an island is written on the save pool, after the world has left the server. Islands use the
     * {@code file} source in production, which holds no lease: nothing used to make a read wait for that write, so a
     * player who came back at once got the island as it was before, and the late write was then overwritten.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void a_world_read_again_right_after_its_unload_save_has_the_mobs_of_that_save(boolean readOnly) throws Exception {
        SlowLoader loader = new SlowLoader(storage.resolve("islands"));
        Island island = new Island(RACE_WORLD, storedEmptyWorld(loader));
        Scene scene = island.populate();
        island.unload();

        CompletableFuture<?> lastSave = loader.holdNextWrite(island::save);
        CompletableFuture<SlimeWorld> reread = CompletableFuture.supplyAsync(() -> readWorld(loader, readOnly));
        Thread.sleep(STILL_BLOCKED_MS);
        assertFalse(reread.isDone(), "the read waits for the save still being written");

        loader.releaseWrite();
        lastSave.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertSurvived(scene, new Island(RACE_WORLD, reread.get(WAIT_SECONDS, TimeUnit.SECONDS)).loadAll());
    }

    @Test
    void a_world_migrated_right_after_its_unload_save_takes_the_mobs_of_that_save_and_leaves_nothing_behind() throws Exception {
        SlowLoader from = new SlowLoader(storage.resolve("from"));
        SlowLoader to = new SlowLoader(storage.resolve("to"));
        Island island = new Island(RACE_WORLD, storedEmptyWorld(from));
        Scene scene = island.populate();
        island.unload();

        CompletableFuture<?> lastSave = from.holdNextWrite(island::save);
        CompletableFuture<Void> migration = CompletableFuture.runAsync(() -> {
            try {
                AdvancedSlimePaper.instance().migrateWorld(RACE_WORLD, from, to);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(STILL_BLOCKED_MS);
        assertFalse(migration.isDone(), "the migration waits for the save still being written");

        from.releaseWrite();
        lastSave.get(WAIT_SECONDS, TimeUnit.SECONDS);
        migration.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertFalse(from.worldExists(RACE_WORLD), "the late save does not bring the world back to the source it left");
        SlimeWorld migrated = SlimeWorldReaderRegistry.readWorld(to, RACE_WORLD, to.readWorld(RACE_WORLD), new SlimePropertyMap(), false);
        assertSurvived(scene, new Island(RACE_WORLD, migrated).loadAll());
    }

    @Test
    void a_copy_saved_after_an_unload_save_is_not_overwritten_by_it() throws Exception {
        SlowLoader loader = new SlowLoader(storage.resolve("islands"));
        Island island = new Island(RACE_WORLD, storedEmptyWorld(loader));
        island.populate();
        island.unload();

        CompletableFuture<?> lastSave = loader.holdNextWrite(island::save);
        SkeletonSlimeWorld newer = emptyWorld(loader);
        newer.getExtraData().put("btc_copy", StringBinaryTag.stringBinaryTag("newer"));
        CompletableFuture<Void> explicit = CompletableFuture.runAsync(() -> {
            try {
                AdvancedSlimePaper.instance().saveWorld(newer);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(STILL_BLOCKED_MS);
        loader.releaseWrite();
        lastSave.get(WAIT_SECONDS, TimeUnit.SECONDS);
        explicit.get(WAIT_SECONDS, TimeUnit.SECONDS);

        SlimeWorld onDisk = SlimeWorldReaderRegistry.readWorld(loader, RACE_WORLD, loader.readWorld(RACE_WORLD), new SlimePropertyMap(), false);
        assertEquals(StringBinaryTag.stringBinaryTag("newer"), onDisk.getExtraData().get("btc_copy"),
            "the copy saved last is the one on disk, not the older unload save that was still being written");
    }

    /**
     * 6.11 - a world deleted while its last save is still being written (BTCSky erases an island after its unload,
     * {@code /swm delete}): the late write used to land after the delete and bring the world back into its source.
     */
    @Test
    void a_world_deleted_right_after_its_unload_save_does_not_come_back_when_that_save_lands() throws Exception {
        SlowLoader loader = new SlowLoader(storage.resolve("islands"));
        Island island = new Island(RACE_WORLD, storedEmptyWorld(loader));
        island.populate();
        island.unload();

        CompletableFuture<?> lastSave = loader.holdNextWrite(island::save);
        CompletableFuture<Void> deletion = CompletableFuture.runAsync(() -> {
            try {
                AdvancedSlimePaper.instance().deleteWorld(loader, RACE_WORLD);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Thread.sleep(STILL_BLOCKED_MS);
        assertFalse(deletion.isDone(), "the deletion waits for the save still being written");
        loader.releaseWrite();
        lastSave.get(WAIT_SECONDS, TimeUnit.SECONDS);
        deletion.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertFalse(loader.worldExists(RACE_WORLD), "the save still being written does not bring the deleted world back");
    }

    // ------------------------------------------------------------------ 6.2: the conversion of a chunk fails at its unload

    /**
     * A block entity that cannot be saved (a corrupt component on an item of a chest) threw out of the unload: the
     * chunk was left in storage as a view of a chunk that no longer holds its entities, and the rest of the unload batch
     * was never stored.
     */
    @Test
    void a_block_entity_that_cannot_be_saved_does_not_cost_the_chunk_its_mobs_at_its_unload() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        island.promote(); // loaded from storage: the storage holds the live chunk, there is no other copy of it
        BlockPos chestPos = new BlockPos(CHUNK_X * 16 + 1, 64, CHUNK_Z * 16 + 1);
        island.addBlockEntity(chestPos, savedAs(blockEntityTag("minecraft:chest", chestPos)));
        island.addBlockEntity(chestPos.above(), throwsOnSave());

        try (MockedStatic<net.minecraft.server.MinecraftServer> server = serverWithRegistries()) {
            org.junit.jupiter.api.Assertions.assertDoesNotThrow(island::unload, "the unload of the chunk goes through");
        }

        assertSurvived(scene, island.load(island.level));
        assertEquals(List.of(net.kyori.adventure.nbt.CompoundBinaryTag.builder().putString("id", "minecraft:chest")
                .putInt("x", chestPos.getX()).putInt("y", chestPos.getY()).putInt("z", chestPos.getZ()).build()),
            island.world.getChunk(CHUNK_X, CHUNK_Z).getTileEntities(), "the block entity that can be saved is kept");
    }

    /**
     * A chest that cannot be saved: the block stays, empty. Putting its last saved content back would give a player the items
     * taken out since (empty the chest, make its save fail). The old content goes to the log, in full, once for that position.
     */
    @Test
    void a_block_entity_that_cannot_be_saved_stays_empty_and_its_old_content_is_logged_once() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        island.populate();
        island.promote();
        BlockPos chestPos = new BlockPos(CHUNK_X * 16 + 1, 64, CHUNK_Z * 16 + 1);
        CompoundTag full = blockEntityTag("minecraft:chest", chestPos);
        ListTag items = new ListTag();
        CompoundTag diamonds = new CompoundTag();
        diamonds.putInt("Slot", 0);
        diamonds.putString("id", "minecraft:diamond");
        diamonds.putInt("count", 5);
        items.add(diamonds);
        full.put("Items", items);
        AtomicBoolean broken = new AtomicBoolean();
        net.minecraft.world.level.block.entity.BlockEntity chest = mock(net.minecraft.world.level.block.entity.BlockEntity.class);
        when(chest.saveWithFullMetadata(any(net.minecraft.core.HolderLookup.Provider.class))).thenAnswer(call -> {
            if (broken.get()) throw new IllegalStateException("an item component that cannot be encoded");
            return full.copy();
        });
        island.addBlockEntity(chestPos, chest);
        long reset = EntitySaveFailures.blockEntitiesResetCount();

        try (MockedStatic<net.minecraft.server.MinecraftServer> server = serverWithRegistries(); LogCapture log = new LogCapture(NMSSlimeChunk.class)) {
            NMSSlimeChunk live = island.chunk.getNmsSlimeChunk();
            assertEquals(1, live.getTileEntities().size(), "a first save goes well: the old content is known");
            broken.set(true);
            List<net.kyori.adventure.nbt.CompoundBinaryTag> saved = live.getTileEntities();
            live.getTileEntities(); // saved again: still failing

            assertEquals(List.of(net.kyori.adventure.nbt.CompoundBinaryTag.builder().putString("id", "minecraft:chest")
                .putInt("x", chestPos.getX()).putInt("y", chestPos.getY()).putInt("z", chestPos.getZ()).build()), saved,
                "the block entity is there, with nothing in it");
            List<String> reports = log.errors().stream().filter(line -> line.contains("minecraft:diamond")).toList();
            assertEquals(1, reports.size(), "the old content is logged in full, once for that position: " + log.errors());
        }
        assertEquals(reset + 2, EntitySaveFailures.blockEntitiesResetCount(), "every failure is counted");
    }

    /** The conversion throws elsewhere: the scheduled ticks, or the blocks themselves (then the copy stored before is kept). */
    @ParameterizedTest
    @ValueSource(strings = {"ticks", "sections"})
    void a_chunk_whose_conversion_fails_at_its_unload_keeps_its_mobs(String failing) throws Exception {
        SlimePropertyMap properties = new SlimePropertyMap();
        properties.setValue(SlimeProperties.SAVE_BLOCK_TICKS, true);
        Island island = new Island("island", properties);
        Scene scene = island.populate();
        when(island.chunk.getTicksForSerialization(org.mockito.ArgumentMatchers.anyLong()))
            .thenReturn(new net.minecraft.world.level.chunk.ChunkAccess.PackedTicks(List.of(), List.of()));
        try (MockedStatic<net.minecraft.server.MinecraftServer> server = serverWithRegistries()) { // the tick conversion builds its codecs from them
            island.unload(); // a first unload that goes well: the storage holds a copy of the chunk with its mobs

            if (failing.equals("ticks")) {
                when(island.chunk.getTicksForSerialization(org.mockito.ArgumentMatchers.anyLong())).thenThrow(new IllegalStateException("a tick that cannot be encoded"));
            } else {
                NMSSlimeChunk unreadable = org.mockito.Mockito.spy(island.chunk.getNmsSlimeChunk());
                org.mockito.Mockito.doThrow(new IllegalStateException("a section that cannot be encoded")).when(unreadable).getSections();
                when(island.chunk.getNmsSlimeChunk()).thenReturn(unreadable);
            }
            org.junit.jupiter.api.Assertions.assertDoesNotThrow(island::unload, "the unload of the chunk goes through");
        }

        assertSurvived(scene, island.load(island.level));
    }

    // ------------------------------------------------------------------ 6.7: the data of a chunk cannot be read when it loads

    /**
     * A stored chunk that cannot be read (a truncated section) is served as an empty chunk, so the world goes on. At its
     * unload, that empty chunk used to replace the stored one - or, with the default aggressive pruning, to remove it:
     * the blocks and mobs of the island chunk were gone for good.
     */
    @ParameterizedTest
    @ValueSource(strings = {"aggressive", "never"})
    void a_chunk_whose_data_cannot_be_read_is_never_overwritten_by_the_empty_chunk_served_in_its_place(String pruning) throws Exception {
        SlimePropertyMap properties = new SlimePropertyMap();
        properties.setValue(SlimeProperties.CHUNK_PRUNING, pruning);
        com.infernalsuite.asp.api.world.SlimeChunk stored = SlimeFixtures.chunk(CHUNK_X, CHUNK_Z)
            .sections(SlimeFixtures.section(truncatedBlockStates(), SlimeFixtures.biomes(SlimeFixtures.PLAINS), null, null))
            .entities(SlimeFixtures.entity("minecraft:pig", 10.0))
            .build();
        Island island = new Island("island", SlimeFixtures.world(properties, stored));
        // The height of an overworld and what the chunk converter reads to decode blocks: the failure must be the
        // truncated section, not a missing piece of the level.
        when(island.level.getMinY()).thenReturn(-64);
        when(island.level.getHeight()).thenReturn(384);
        when(island.level.getMinSectionY()).thenReturn(-4);
        when(island.level.getMaxSectionY()).thenReturn(19);
        when(island.level.getSectionsCount()).thenReturn(24);
        when(island.level.palettedContainerFactory()).thenReturn(net.minecraft.world.level.chunk.PalettedContainerFactory.create(registries));
        setField(net.minecraft.world.level.Level.class, island.level, "chunkPacketBlockController",
            io.papermc.paper.antixray.ChunkPacketBlockController.NO_OPERATION_INSTANCE);

        LevelChunk served;
        try (MockedStatic<net.minecraft.server.MinecraftServer> server = serverWithRegistries()) { // the chunk converter builds its codecs from them
            served = island.loadChunkData();
        }
        assertTrue(served.getSections().length == 0 || served.getSections()[0].hasOnlyAir(), "an empty chunk stands in for the unreadable one");
        island.world.unload(served, new ChunkEntitySlices(island.level, CHUNK_X, CHUNK_Z, FullChunkStatus.FULL, null, -4, 19), null);

        assertSame(stored, island.world.getChunk(CHUNK_X, CHUNK_Z), "the stored chunk, its blocks and its mobs, is kept as it was");
    }

    /**
     * A load that failed and then succeeded: the chunk that stood in for the unreadable data was never unloaded (the load was
     * given up, or retried), so the marker of the failure is still there when the chunk that loaded well is unloaded - and
     * the unload, believing it holds the empty chunk, stored nothing: everything done in that session was lost.
     */
    @Test
    void a_chunk_that_loads_well_after_a_failed_load_is_stored_at_its_unload() throws Exception {
        SlimePropertyMap properties = new SlimePropertyMap();
        properties.setValue(SlimeProperties.CHUNK_PRUNING, "never");
        com.infernalsuite.asp.api.world.SlimeChunk stored = SlimeFixtures.chunk(CHUNK_X, CHUNK_Z)
            .sections(SlimeFixtures.section(SlimeFixtures.blockStates(SlimeFixtures.STONE), SlimeFixtures.biomes(SlimeFixtures.PLAINS), null, null))
            .entities(SlimeFixtures.entity("minecraft:pig", 10.0))
            .build();
        Island island = new Island("island", SlimeFixtures.world(properties, stored));
        when(island.level.getMinY()).thenReturn(-64);
        when(island.level.getHeight()).thenReturn(384);
        when(island.level.getMinSectionY()).thenReturn(-4);
        when(island.level.getMaxSectionY()).thenReturn(19);
        when(island.level.getSectionsCount()).thenReturn(24);
        when(island.level.palettedContainerFactory()).thenReturn(net.minecraft.world.level.chunk.PalettedContainerFactory.create(registries));
        setField(net.minecraft.world.level.Level.class, island.level, "chunkPacketBlockController",
            io.papermc.paper.antixray.ChunkPacketBlockController.NO_OPERATION_INSTANCE);
        island.world.markUnreadable(CHUNK_X, CHUNK_Z); // an earlier load of this chunk failed, and its chunk was never unloaded

        try (MockedStatic<net.minecraft.server.MinecraftServer> server = serverWithRegistries()) {
            island.loadChunkData(); // this load goes well
            island.world.unload(island.chunk, island.slices, null);
        }

        org.junit.jupiter.api.Assertions.assertNotSame(stored, island.world.getChunk(CHUNK_X, CHUNK_Z),
            "the chunk that loaded well is stored at its unload, whatever an earlier load did");
    }

    /** Two block states and a packed array three longs long, where 4096 indices need 256: what a truncated file gives. */
    private static net.kyori.adventure.nbt.CompoundBinaryTag truncatedBlockStates() {
        net.kyori.adventure.nbt.CompoundBinaryTag complete = SlimeFixtures.blockStates(SlimeFixtures.STONE, "minecraft:dirt");
        return complete.putLongArray("data", new long[] {1L, 2L, 3L});
    }

    private static CompoundTag blockEntityTag(String id, BlockPos pos) {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        tag.putInt("x", pos.getX());
        tag.putInt("y", pos.getY());
        tag.putInt("z", pos.getZ());
        return tag;
    }

    private static net.minecraft.world.level.block.entity.BlockEntity savedAs(CompoundTag tag) {
        net.minecraft.world.level.block.entity.BlockEntity blockEntity = mock(net.minecraft.world.level.block.entity.BlockEntity.class);
        when(blockEntity.saveWithFullMetadata(any(net.minecraft.core.HolderLookup.Provider.class))).thenReturn(tag);
        return blockEntity;
    }

    private static net.minecraft.world.level.block.entity.BlockEntity throwsOnSave() {
        net.minecraft.world.level.block.entity.BlockEntity blockEntity = mock(net.minecraft.world.level.block.entity.BlockEntity.class);
        when(blockEntity.saveWithFullMetadata(any(net.minecraft.core.HolderLookup.Provider.class)))
            .thenThrow(new IllegalStateException("an item component that cannot be encoded"));
        return blockEntity;
    }

    /** NMSSlimeChunk#getTileEntities saves block entities with the registries of the running server. */
    private static MockedStatic<net.minecraft.server.MinecraftServer> serverWithRegistries() {
        net.minecraft.server.MinecraftServer server = mock(net.minecraft.server.MinecraftServer.class);
        org.mockito.Mockito.doReturn(registries).when(server).registryAccess();
        MockedStatic<net.minecraft.server.MinecraftServer> servers = mockStatic(net.minecraft.server.MinecraftServer.class);
        servers.when(net.minecraft.server.MinecraftServer::getServer).thenReturn(server);
        return servers;
    }

    // ------------------------------------------------------------------ 6.3: an entity whose own save fails

    /**
     * An entity that throws when it is saved (a component that cannot be encoded) used to be left out of the chunk, with
     * a line in the log: the mob was gone at the next load. The state it was last saved with is written instead.
     */
    @Test
    void an_entity_that_cannot_be_saved_is_written_with_the_state_of_its_last_save() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        island.promote();
        AtomicBoolean broken = new AtomicBoolean();
        breakable(island, scene.pig(), broken);
        island.writeAndReadBack("island"); // a first save that goes well: the state the entity is kept with
        long kept = EntitySaveFailures.keptCount();
        long lost = EntitySaveFailures.lostCount();

        broken.set(true);
        Island reread = island.writeAndReadBack("island");

        assertSurvived(scene, reread.load(reread.level));
        assertEquals(kept + 1, EntitySaveFailures.keptCount(), "the entity is counted as kept at its last known state");
        assertEquals(lost, EntitySaveFailures.lostCount(), "nothing is lost");
    }

    /** No earlier save to fall back on: the entity is the only one left out, the others and the world are saved. */
    @Test
    void an_entity_that_cannot_be_saved_and_never_was_is_left_out_and_counted_without_costing_the_others() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        island.promote();
        breakable(island, scene.pig(), new AtomicBoolean(true));
        long kept = EntitySaveFailures.keptCount();
        long lost = EntitySaveFailures.lostCount();

        Island reread = island.writeAndReadBack("island");
        List<Entity> reloaded = reread.load(reread.level);

        Set<UUID> expected = new HashSet<>();
        for (Entity entity : scene.saved()) {
            if (entity != scene.pig()) expected.add(entity.getUUID());
        }
        Set<UUID> actual = new HashSet<>();
        for (Entity entity : reloaded) actual.add(entity.getUUID());
        assertEquals(expected, actual, "every entity but the one that cannot be saved");
        assertEquals(lost + 1, EntitySaveFailures.lostCount(), "the entity is counted as lost");
        assertEquals(kept, EntitySaveFailures.keptCount());
    }

    /**
     * The first save after a chunk is loaded: nothing was saved yet by this server, but the file the chunk comes from
     * holds the state of its entities.
     */
    @Test
    void an_entity_read_from_the_file_that_cannot_be_saved_is_written_with_the_state_it_was_stored_with() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Pig pig = create(EntityTypes.PIG, island.level, 58.5, 64, -19.5);
        pig.setUUID(UUID.fromString("00000000-0000-4000-8000-000000000063"));
        net.kyori.adventure.nbt.CompoundBinaryTag stored = net.kyori.adventure.nbt.CompoundBinaryTag.builder()
            .putString("id", "minecraft:pig")
            .putIntArray("UUID", net.minecraft.core.UUIDUtil.uuidToIntArray(pig.getUUID()))
            .putDouble("Health", 10.0)
            .build();
        com.infernalsuite.asp.api.world.SlimeChunk reference = SlimeFixtures.chunk(CHUNK_X, CHUNK_Z).entities(stored).build();
        breakable(island, pig, new AtomicBoolean(true), false);
        NMSSlimeChunk loaded = new NMSSlimeChunk(island.chunk, reference);

        assertEquals(List.of(stored), loaded.getEntities(island.slices), "the state the entity was stored with is kept");
    }

    /**
     * Putting the whole last saved copy back would give a player the items taken out since: empty the chest of a donkey,
     * make its save fail, and the chest is full again. The mob is kept, with nothing that carries items; the old copy goes
     * to the log, in full, for an admin to restore by hand.
     */
    @Test
    void an_entity_with_an_inventory_is_restored_without_its_items_and_its_old_copy_is_logged() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        Donkey donkey = scene.donkeyOnVillager();
        donkey.setChest(true);
        donkey.createInventory();
        donkey.inventory.setItem(2, new ItemStack(Items.DIAMOND, 5));
        island.promote();
        AtomicBoolean broken = new AtomicBoolean();
        breakable(island, donkey, broken);
        island.writeAndReadBack("island"); // a first save that goes well: the old copy, with the diamonds
        donkey.inventory.clearContent(); // the player empties the chest
        long kept = EntitySaveFailures.keptCount();

        broken.set(true);
        List<Entity> reloaded;
        try (LogCapture log = new LogCapture(NMSSlimeChunk.class)) {
            Island reread = island.writeAndReadBack("island");
            reloaded = reread.load(reread.level);
            String report = log.errors().stream().filter(line -> line.contains(donkey.getUUID().toString())).findFirst().orElse(null);
            assertNotNull(report, "the failure is logged in ERROR, with the UUID: " + log.errors());
            assertTrue(report.contains("minecraft:diamond"), "the old copy, with its items, is in the log: " + report);
        }

        Entity back = reloaded.stream().filter(entity -> entity.getUUID().equals(donkey.getUUID())).findFirst().orElseThrow();
        CompoundTag saved = nbt(back);
        assertTrue(saved.getBooleanOr("ChestedHorse", false), "the donkey is still there, with its chest");
        assertFalse(carriesAnItem(com.infernalsuite.asp.Converter.convertTag(saved)), "but not what the chest held: " + saved);
        assertEquals(Either.left(scene.villager().getUUID()), ((Leashable) back).getLeashData().delayedLeashInfo, "the rest of the mob is as it was");
        assertEquals(kept + 1, EntitySaveFailures.keptCount());
    }

    /** Every kind of mob or object that holds items, as it is saved in 26.3: none of what carries them survives a restoration. */
    @Test
    void nothing_that_carries_items_survives_the_restoration_of_a_saved_copy() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        scene.villager().getInventory().addItem(new ItemStack(Items.EMERALD, 3));
        Donkey donkey = scene.donkeyOnVillager();
        donkey.setChest(true);
        donkey.createInventory();
        donkey.inventory.setItem(2, new ItemStack(Items.DIAMOND, 5));
        net.minecraft.world.entity.vehicle.minecart.MinecartChest minecart = create(EntityTypes.CHEST_MINECART, island.level, 50.5, 64, -30.5);
        minecart.setItem(0, new ItemStack(Items.GOLD_INGOT, 7));
        net.minecraft.world.entity.Display.ItemDisplay display = create(EntityTypes.ITEM_DISPLAY, island.level, 51.5, 64, -30.5);
        display.setItemStack(new ItemStack(Items.APPLE));
        net.minecraft.world.entity.animal.allay.Allay allay = create(EntityTypes.ALLAY, island.level, 52.5, 64, -30.5);
        allay.getInventory().addItem(new ItemStack(Items.AMETHYST_SHARD, 2));

        // the horse carries a saddle and a rider that wears a sword, the frame an item, the armor stand its equipment
        for (Entity entity : List.of(scene.horse(), scene.frame(), scene.stand(), scene.villager(), donkey, minecart, display, allay)) {
            net.kyori.adventure.nbt.CompoundBinaryTag saved = com.infernalsuite.asp.Converter.convertTag(nbt(entity));
            assertTrue(carriesAnItem(saved), "the control: " + entity.getType() + " carries an item as saved: " + saved);
            net.kyori.adventure.nbt.CompoundBinaryTag restored = EntityRestore.withoutItems(saved);
            assertFalse(carriesAnItem(restored), entity.getType() + " is restored with an item: " + restored);
            assertEquals(saved.getString("id"), restored.getString("id"));
            assertEquals(saved.get("Pos"), restored.get("Pos"), "its place is kept");
        }
    }

    @Test
    void an_item_lying_on_the_ground_that_cannot_be_saved_is_not_restored() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        net.minecraft.world.entity.item.ItemEntity dropped = create(EntityTypes.ITEM, island.level, 50.5, 64, -30.5);
        dropped.setItem(new ItemStack(Items.DIAMOND, 64));
        island.slices.entities.add(dropped);
        island.promote();
        AtomicBoolean broken = new AtomicBoolean();
        breakable(island, dropped, broken);
        island.writeAndReadBack("island"); // saved once
        broken.set(true);
        long lost = EntitySaveFailures.lostCount();

        Island reread = island.writeAndReadBack("island");

        for (Entity entity : reread.load(reread.level)) {
            assertFalse(entity.getUUID().equals(dropped.getUUID()), "a dropped item is never put back from an old copy: it may have been picked up since");
        }
        assertEquals(lost + 1, EntitySaveFailures.lostCount());
    }

    /** An item stack in NBT is a compound with an id and a count; no entity or block state is. */
    private static boolean carriesAnItem(net.kyori.adventure.nbt.BinaryTag tag) {
        if (tag instanceof net.kyori.adventure.nbt.CompoundBinaryTag compound) {
            if (compound.get("id") instanceof net.kyori.adventure.nbt.StringBinaryTag && compound.get("count") != null) return true;
            for (String key : compound.keySet()) {
                if (key.equals("Offers")) continue; // what a villager sells is not something it holds: the trades are not an inventory
                if (carriesAnItem(compound.get(key))) return true;
            }
        } else if (tag instanceof net.kyori.adventure.nbt.ListBinaryTag list) {
            for (net.kyori.adventure.nbt.BinaryTag element : list) {
                if (carriesAnItem(element)) return true;
            }
        }
        return false;
    }

    /** The lines the logger of {@code owner} wrote at ERROR while this was open. */
    private static final class LogCapture implements AutoCloseable {
        private final org.apache.logging.log4j.core.Logger logger;
        private final List<String> errors = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final org.apache.logging.log4j.core.appender.AbstractAppender appender;

        LogCapture(Class<?> owner) {
            this.logger = (org.apache.logging.log4j.core.Logger) org.apache.logging.log4j.LogManager.getLogger(owner.getName());
            this.appender = new org.apache.logging.log4j.core.appender.AbstractAppender("capture-" + owner.getSimpleName(), null, null, true,
                org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY) {
                @Override
                public void append(org.apache.logging.log4j.core.LogEvent event) {
                    if (event.getLevel() == org.apache.logging.log4j.Level.ERROR) errors.add(event.getMessage().getFormattedMessage());
                }
            };
            this.appender.start();
            this.logger.addAppender(this.appender);
        }

        List<String> errors() {
            return errors;
        }

        @Override
        public void close() {
            this.logger.removeAppender(this.appender);
            this.appender.stop();
        }
    }

    /** The real entity of the scene, replaced in the chunk by a copy that throws from its save once {@code broken} is set. */
    private static <T extends Entity> T breakable(Island island, T pig, AtomicBoolean broken) {
        return breakable(island, pig, broken, true);
    }

    private static <T extends Entity> T breakable(Island island, T pig, AtomicBoolean broken, boolean replace) {
        T spied = org.mockito.Mockito.spy(pig);
        org.mockito.Mockito.doAnswer(call -> {
            if (broken.get()) throw new IllegalStateException("a component that cannot be encoded");
            return call.callRealMethod();
        }).when(spied).save(any(net.minecraft.world.level.storage.ValueOutput.class));
        if (replace) island.slices.entities.remove(pig);
        island.slices.entities.add(spied);
        return spied;
    }

    // ------------------------------------------------------------------ 6.8: a string of an entity too long for the NBT format

    /**
     * The binary NBT format writes strings with {@code writeUTF}: more than 65 535 bytes fail. One mob carrying such a
     * string (a plugin's PDC) failed the save of the whole island, for as long as the mob lived: nothing of the island was
     * saved any more.
     */
    @Test
    void an_entity_with_a_string_over_65535_bytes_does_not_fail_the_save_of_the_world_and_keeps_its_last_saved_state() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        island.promote();
        island.writeAndReadBack("island"); // a first save that goes well
        long kept = EntitySaveFailures.keptCount();
        PersistentDataContainer pdc = scene.pig().getBukkitEntity().getPersistentDataContainer();
        pdc.set(key("huge"), PersistentDataType.STRING, "x".repeat(70_000));

        Island reread = org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> island.writeAndReadBack("island"),
            "the world is saved although one entity carries a string the format cannot write");
        pdc.remove(key("huge")); // the last saved state is the one without it
        assertSurvived(scene, reread.load(reread.level));
        assertEquals(kept + 1, EntitySaveFailures.keptCount(), "the entity is counted as kept at its last saved state");
    }

    @Test
    void an_entity_with_a_string_over_65535_bytes_and_no_earlier_save_is_left_out_without_costing_the_world() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        island.promote();
        scene.pig().getBukkitEntity().getPersistentDataContainer().set(key("huge"), PersistentDataType.STRING, "x".repeat(70_000));
        long lost = EntitySaveFailures.lostCount();

        Island reread = org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> island.writeAndReadBack("island"),
            "the world is saved although one entity carries a string the format cannot write");
        Set<UUID> actual = new HashSet<>();
        for (Entity entity : reread.load(reread.level)) actual.add(entity.getUUID());

        Set<UUID> expected = new HashSet<>();
        for (Entity entity : scene.saved()) {
            if (entity != scene.pig()) expected.add(entity.getUUID());
        }
        assertEquals(expected, actual, "every entity but the one that carries the string");
        assertEquals(lost + 1, EntitySaveFailures.lostCount());
    }

    /**
     * 6.11 - the same limit for a block entity: a chest holding a book or a named item whose text is over 65 535 bytes
     * failed the save of the whole island for as long as it stood. The block stays, empty (its content may not come back
     * from an older copy: no duplication), and what it holds now goes to the log, once for that position.
     */
    @Test
    void a_block_entity_with_a_string_over_65535_bytes_does_not_fail_the_save_of_the_world_and_stays_empty() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        island.promote();
        BlockPos chestPos = new BlockPos(CHUNK_X * 16 + 2, 64, CHUNK_Z * 16 + 2);
        CompoundTag chest = blockEntityTag("minecraft:chest", chestPos);
        ListTag items = new ListTag();
        CompoundTag book = new CompoundTag();
        book.putInt("Slot", 0);
        book.putString("id", "minecraft:writable_book");
        book.putInt("count", 1);
        book.putString("btc_text", "x".repeat(70_000));
        items.add(book);
        chest.put("Items", items);
        island.addBlockEntity(chestPos, savedAs(chest));
        long reset = EntitySaveFailures.blockEntitiesResetCount();

        Island reread;
        try (MockedStatic<net.minecraft.server.MinecraftServer> server = serverWithRegistries(); LogCapture log = new LogCapture(NMSSlimeChunk.class)) {
            reread = org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> island.writeAndReadBack("island"),
                "the world is saved although one block entity carries a string the format cannot write");
            island.writeAndReadBack("island"); // saved again: still too long

            List<String> reports = log.errors().stream().filter(line -> line.contains("minecraft:writable_book")).toList();
            assertEquals(1, reports.size(), "what the block entity holds is logged in full, once for that position: " + log.errors());
        }

        assertEquals(List.of(net.kyori.adventure.nbt.CompoundBinaryTag.builder().putString("id", "minecraft:chest")
                .putInt("x", chestPos.getX()).putInt("y", chestPos.getY()).putInt("z", chestPos.getZ()).build()),
            reread.world.getChunk(CHUNK_X, CHUNK_Z).getTileEntities(), "the chest is there, with nothing in it");
        assertSurvived(scene, reread.load(reread.level));
        assertEquals(reset + 2, EntitySaveFailures.blockEntitiesResetCount(), "every failure is counted");
    }

    // ------------------------------------------------------------------ 6.4: entities that stand in a chunk whose entity data is not loaded

    private static final UUID WANDERER = UUID.fromString("00000000-0000-4000-8000-0000000000b4");
    private static final UUID SECOND_WANDERER = UUID.fromString("00000000-0000-4000-8000-0000000000b5");

    /**
     * An entity that is added or pushed into a chunk whose entity data is not loaded (a projectile, a knocked mob, a teleported
     * animal) stands in a transient entity chunk. Moonrise merges it into the file when that chunk unloads; the Slime world cuts
     * that write, and nothing else wrote it: the entity was unloaded and gone. Here the real {@code NewChunkHolder#unloadStage2}.
     */
    @Test
    void an_entity_that_stood_in_a_chunk_without_entity_data_is_stored_with_the_mobs_that_chunk_already_had() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        island.unload(); // the island chunk is stored, its mobs with it, and its entity data is not loaded
        Cow wanderer = create(EntityTypes.COW, island.level, CHUNK_X * 16 + 3.5, 64, CHUNK_Z * 16 + 3.5);
        wanderer.setUUID(WANDERER);

        island.unloadEntityDataWithoutChunk(island.transientSlices(wanderer));

        Set<UUID> expected = new HashSet<>();
        for (Entity entity : scene.saved()) expected.add(entity.getUUID());
        expected.add(WANDERER);
        assertEquals(expected, uuids(island.load(island.level)), "the mobs of the chunk, and the one that stood in it");
    }

    @Test
    void an_entity_that_stood_in_a_chunk_that_was_never_stored_is_stored_in_a_chunk_of_the_world_with_the_default_biome() throws Exception {
        SlimePropertyMap properties = new SlimePropertyMap();
        properties.setValue(SlimeProperties.DEFAULT_BIOME, "minecraft:desert");
        Island island = new Island("island", SlimeFixtures.world(properties));
        stubLevelForBlocks(island);
        Cow wanderer = create(EntityTypes.COW, island.level, CHUNK_X * 16 + 3.5, 64, CHUNK_Z * 16 + 3.5);
        wanderer.setUUID(WANDERER);

        try (MockedStatic<net.minecraft.server.MinecraftServer> server = serverWithRegistries()) {
            island.unloadEntityDataWithoutChunk(island.transientSlices(wanderer));
        }

        com.infernalsuite.asp.api.world.SlimeChunk stored = island.world.getChunk(CHUNK_X, CHUNK_Z);
        assertNotNull(stored, "the world holds a chunk for the entity");
        assertEquals(24, stored.getSections().length, "with the sections of the world");
        assertTrue(stored.getSections()[0].getBiomeTag().toString().contains("minecraft:desert"),
            "an air chunk with the default biome of the world, not plains: " + stored.getSections()[0].getBiomeTag());
        Island reread = island.writeAndReadBack("island");
        assertEquals(Set.of(WANDERER), uuids(reread.load(reread.level)), "and it is written to the file, and read back");
    }

    @Test
    void an_entity_that_cannot_be_saved_does_not_stop_the_unload_of_the_entity_chunk_it_stood_in_nor_the_others() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        island.unload();
        Cow wanderer = create(EntityTypes.COW, island.level, CHUNK_X * 16 + 3.5, 64, CHUNK_Z * 16 + 3.5);
        wanderer.setUUID(WANDERER);
        Cow broken = org.mockito.Mockito.spy(create(EntityTypes.COW, island.level, CHUNK_X * 16 + 4.5, 64, CHUNK_Z * 16 + 4.5));
        broken.setUUID(SECOND_WANDERER);
        org.mockito.Mockito.doThrow(new IllegalStateException("a component that cannot be encoded")).when(broken).save(any(net.minecraft.world.level.storage.ValueOutput.class));
        long lost = EntitySaveFailures.lostCount();

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> island.unloadEntityDataWithoutChunk(island.transientSlices(wanderer, broken)),
            "an exception out of the unload would abort the unload of the chunks after it in the batch");

        Set<UUID> expected = new HashSet<>();
        for (Entity entity : scene.saved()) expected.add(entity.getUUID());
        expected.add(WANDERER);
        assertEquals(expected, uuids(island.load(island.level)), "every mob but the one that cannot be saved");
        assertEquals(lost + 1, EntitySaveFailures.lostCount(), "which is counted as lost");
    }

    @Test
    void an_entity_stored_twice_for_the_same_chunk_is_stored_once() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        island.populate();
        island.unload();
        int before = island.world.getChunk(CHUNK_X, CHUNK_Z).getEntities().size(); // root entities: a passenger is stored with its mount
        Cow wanderer = create(EntityTypes.COW, island.level, CHUNK_X * 16 + 3.5, 64, CHUNK_Z * 16 + 3.5);
        wanderer.setUUID(WANDERER);
        island.unloadEntityDataWithoutChunk(island.transientSlices(wanderer));

        Cow again = create(EntityTypes.COW, island.level, CHUNK_X * 16 + 5.5, 64, CHUNK_Z * 16 + 3.5);
        again.setUUID(WANDERER);
        island.unloadEntityDataWithoutChunk(island.transientSlices(again));

        assertEquals(before + 1, island.world.getChunk(CHUNK_X, CHUNK_Z).getEntities().size(), "one entity for one UUID");
    }

    private static Set<UUID> uuids(List<Entity> entities) {
        Set<UUID> uuids = new HashSet<>();
        for (Entity entity : entities) assertTrue(uuids.add(entity.getUUID()), "no UUID twice: " + entity.getUUID());
        return uuids;
    }

    // ------------------------------------------------------------------ 6.5: the game time of the island

    /**
     * Every Slime world used to wake up at game time 0. A villager keeps the game time of its last restock, so on an island that
     * had run for a while that time was in the future of the world, and nothing restocked until the clock caught up.
     */
    @Test
    void a_villager_of_a_reloaded_island_wakes_up_in_the_game_time_its_restock_time_belongs_to() throws Exception {
        Island island = new Island("island", new SlimePropertyMap());
        Scene scene = island.populate();
        long savedTime = RESTOCK_TIME + 20_000L; // more than half a day after the last restock: the villager restocks again
        when(island.level.getGameTime()).thenReturn(savedTime);
        island.unload();
        Island reread = island.writeAndReadBack("island");

        net.minecraft.world.level.storage.PrimaryLevelData data = newLevelData("island");
        WorldGameTime.restore(reread.world, data); // what SlimeNMSBridgeImpl does for the level data of a world it loads
        when(reread.level.getGameTime()).thenAnswer(call -> data.getGameTime());
        Villager villager = (Villager) reread.load(reread.level).stream()
            .filter(entity -> entity.getUUID().equals(scene.villager().getUUID())).findFirst().orElseThrow();

        assertEquals(savedTime, data.getGameTime(), "the island wakes up at the game time it was saved at");
        assertTrue(villager.level().getGameTime() > restockTime(villager) + 12_000L,
            "the clock is past the last restock of the villager (" + restockTime(villager) + "): it is a new day for it");
    }

    @Test
    void a_world_saved_before_the_game_time_was_kept_wakes_up_at_zero_as_it_always_did() throws Exception {
        net.minecraft.world.level.storage.PrimaryLevelData data = newLevelData("island");
        SlimeWorld old = SlimeFixtures.world(new SlimePropertyMap());

        WorldGameTime.restore(old, data);
        assertEquals(0L, data.getGameTime());

        old.getExtraData().put(WorldGameTime.EXTRA_KEY, StringBinaryTag.stringBinaryTag("not a time")); // damaged or foreign data is no reason to fail
        WorldGameTime.restore(old, data);
        assertEquals(0L, data.getGameTime());
    }

    /**
     * The scheduled ticks of a chunk are saved as delays (6 ticks from now), and become trigger times when the chunk is
     * registered in the level, from the game time the level has by then: restoring the clock does not move them.
     */
    @Test
    void the_scheduled_ticks_of_a_chunk_keep_their_delay_whatever_the_game_time_the_island_wakes_up_with() throws Exception {
        BlockPos pos = new BlockPos(CHUNK_X * 16 + 1, 64, CHUNK_Z * 16 + 1);
        net.kyori.adventure.nbt.ListBinaryTag ticks = com.infernalsuite.asp.level.chunk.SlimeChunkConverter.convertSavedBlockTicks(
            List.of(new net.minecraft.world.ticks.SavedTick<>(net.minecraft.world.level.block.Blocks.REPEATER, pos, 6,
                net.minecraft.world.ticks.TickPriority.NORMAL)));
        SlimePropertyMap properties = new SlimePropertyMap();
        properties.setValue(SlimeProperties.SAVE_BLOCK_TICKS, true);
        com.infernalsuite.asp.api.world.SlimeChunk stored = SlimeFixtures.chunk(CHUNK_X, CHUNK_Z)
            .sections(SlimeFixtures.stoneSection()).blockTicks(ticks).build();
        Island island = new Island("island", SlimeFixtures.world(properties, stored));
        stubLevelForBlocks(island);

        LevelChunk served;
        try (MockedStatic<net.minecraft.server.MinecraftServer> server = serverWithRegistries()) {
            served = island.loadChunkData();
        }
        long wakesUpAt = RESTOCK_TIME + 20_000L;
        served.unpackTicks(wakesUpAt); // what the level does when the chunk is registered in it
        List<net.minecraft.world.ticks.SavedTick<net.minecraft.world.level.block.Block>> packed =
            ((net.minecraft.world.ticks.LevelChunkTicks<net.minecraft.world.level.block.Block>) served.getBlockTicks()).pack(wakesUpAt);

        assertEquals(1, packed.size(), "the scheduled tick is there");
        assertEquals(6, packed.get(0).delay(), "still 6 ticks from the time the island woke up at");
    }

    private static net.minecraft.world.level.storage.PrimaryLevelData newLevelData(String name) {
        net.minecraft.world.level.LevelSettings settings = new net.minecraft.world.level.LevelSettings(name,
            net.minecraft.world.level.GameType.SURVIVAL, new net.minecraft.world.level.LevelSettings.DifficultySettings(Difficulty.NORMAL, false, false),
            true, net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
        return new net.minecraft.world.level.storage.PrimaryLevelData(settings, net.minecraft.world.level.storage.PrimaryLevelData.SpecialWorldProperty.FLAT,
            com.mojang.serialization.Lifecycle.stable());
    }

    /** The height of an overworld and what the chunk converter reads to decode blocks. */
    private static void stubLevelForBlocks(Island island) throws ReflectiveOperationException {
        when(island.level.getMinY()).thenReturn(-64);
        when(island.level.getHeight()).thenReturn(384);
        when(island.level.getMinSectionY()).thenReturn(-4);
        when(island.level.getMaxSectionY()).thenReturn(19);
        when(island.level.getSectionsCount()).thenReturn(24);
        when(island.level.palettedContainerFactory()).thenReturn(net.minecraft.world.level.chunk.PalettedContainerFactory.create(registries));
        setField(net.minecraft.world.level.Level.class, island.level, "chunkPacketBlockController",
            io.papermc.paper.antixray.ChunkPacketBlockController.NO_OPERATION_INSTANCE);
    }

    // ------------------------------------------------------------------ what survives

    private static void assertSurvived(Scene scene, List<Entity> reloaded) throws Exception {
        assertEquals(scene.saved().size(), reloaded.size(), "the chunk gets back as many entities as it had, passengers included");

        Map<UUID, Entity> byUuid = new HashMap<>();
        for (Entity entity : reloaded) {
            assertTrue(byUuid.put(entity.getUUID(), entity) == null, "no UUID is given twice: " + entity.getUUID());
        }
        Set<UUID> expected = new HashSet<>();
        for (Entity entity : scene.saved()) {
            expected.add(entity.getUUID());
        }
        assertEquals(expected, byUuid.keySet(), "the same UUIDs");
        for (Entity before : scene.saved()) {
            Entity after = byUuid.get(before.getUUID());
            assertEquals(before.getType(), after.getType(), "same type for " + before.getUUID());
        }

        // The rider is still on its horse.
        Entity horse = byUuid.get(scene.horse().getUUID());
        Entity rider = byUuid.get(scene.rider().getUUID());
        assertSame(horse, rider.getVehicle(), "the passenger is still mounted");
        assertEquals(List.of(rider), horse.getPassengers(), "the horse carries its one passenger");
        assertTrue(ItemStack.matches(new ItemStack(Items.SADDLE), ((Horse) horse).getItemBySlot(EquipmentSlot.SADDLE)), "the saddle");

        // The leashes: to a fence post (a block position, the post itself is not saved) and to another entity (its UUID).
        assertEquals(Either.right(POST), ((Leashable) byUuid.get(scene.cowOnPost().getUUID())).getLeashData().delayedLeashInfo,
            "the cow is still tied to the post");
        assertEquals(Either.left(scene.villager().getUUID()), ((Leashable) byUuid.get(scene.donkeyOnVillager().getUUID())).getLeashData().delayedLeashInfo,
            "the donkey is still tied to the villager");

        // The item frame and its item.
        ItemFrame frame = (ItemFrame) byUuid.get(scene.frame().getUUID());
        assertTrue(ItemStack.matches(scene.frame().getItem(), frame.getItem()), "the item of the frame: " + frame.getItem());
        assertEquals(scene.frame().getDirection(), frame.getDirection(), "the frame faces the same way");
        assertEquals(scene.frame().getPos(), frame.getPos(), "the frame hangs at the same block");
        assertEquals(scene.frame().getRotation(), frame.getRotation(), "the item is turned the same way");

        // The armor stand and what it wears.
        ArmorStand stand = (ArmorStand) byUuid.get(scene.stand().getUUID());
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            assertTrue(ItemStack.matches(scene.stand().getItemBySlot(slot), stand.getItemBySlot(slot)), "the armor stand wears the same in " + slot);
        }
        assertEquals(scene.stand().showArms(), stand.showArms(), "arms");

        // The villager: profession, trades, experience.
        Villager villager = (Villager) byUuid.get(scene.villager().getUUID());
        assertEquals(scene.villager().getVillagerData(), villager.getVillagerData(), "profession, type and level");
        assertEquals(scene.villager().getVillagerXp(), villager.getVillagerXp(), "experience");
        assertEquals(offers(scene.villager()), offers(villager), "the trades, uses included");
        assertEquals(RESTOCK_TIME, restockTime(villager), "the last restock");

        // The PDC of an entity, every primitive type, then the whole container as the NBT that is saved.
        PersistentDataContainer pdc = byUuid.get(scene.pig().getUUID()).getBukkitEntity().getPersistentDataContainer();
        assertPdc(pdc);
        assertEquals(((CraftPersistentDataContainer) scene.pig().getBukkitEntity().getPersistentDataContainer()).toTagCompound(),
            ((CraftPersistentDataContainer) pdc).toTagCompound(), "the PDC as a whole");

        // Everything else: the entities come back as vanilla alone brings them back (control: the same NBT, loaded with
        // no Slime in between). A first load of a fresh entity is not idempotent in vanilla (attributes, spawn reason),
        // hence the control rather than a comparison with the entities before the save.
        ListTag control = new ListTag();
        for (Entity before : scene.saved()) {
            if (!before.isPassenger()) control.add(nbt(before)); // a passenger is saved with its vehicle
        }
        CompoundTag controlChunk = new CompoundTag();
        controlChunk.put("Entities", control);
        ServerLevel level = (ServerLevel) reloaded.get(0).level();
        for (Entity expectedBack : ChunkEntitySlices.readEntities(level, new ChunkPos(CHUNK_X, CHUNK_Z), controlChunk)) {
            if (expectedBack.isPassenger()) continue;
            assertEquals(nbt(expectedBack), nbt(byUuid.get(expectedBack.getUUID())),
                "the entity is what a vanilla load of its own NBT gives: " + expectedBack.getType());
        }

        // A root entity that is outside the chunk it comes from is dropped by the entity lookup (ASP #82).
        for (Entity entity : reloaded) {
            if (entity.isPassenger()) continue;
            assertEquals(new ChunkPos(CHUNK_X, CHUNK_Z), ChunkPos.containing(entity.blockPosition()), "still in its chunk: " + entity.getType());
        }
    }

    private static void assertPdc(PersistentDataContainer pdc) {
        assertEquals((byte) 7, pdc.get(key("byte"), PersistentDataType.BYTE));
        assertEquals((short) 300, pdc.get(key("short"), PersistentDataType.SHORT));
        assertEquals(70_000, pdc.get(key("int"), PersistentDataType.INTEGER));
        assertEquals(5_000_000_000L, pdc.get(key("long"), PersistentDataType.LONG));
        assertEquals(1.5F, pdc.get(key("float"), PersistentDataType.FLOAT));
        assertEquals(Math.PI, pdc.get(key("double"), PersistentDataType.DOUBLE));
        assertEquals("islet 7", pdc.get(key("string"), PersistentDataType.STRING));
        assertEquals(true, pdc.get(key("boolean"), PersistentDataType.BOOLEAN));
        assertArrayEquals(new byte[] {1, 2, 3}, pdc.get(key("bytes"), PersistentDataType.BYTE_ARRAY));
        assertArrayEquals(new int[] {4, 5, 6}, pdc.get(key("ints"), PersistentDataType.INTEGER_ARRAY));
        assertArrayEquals(new long[] {7L, 8L, 9L}, pdc.get(key("longs"), PersistentDataType.LONG_ARRAY));
        assertEquals(List.of("a", "b"), pdc.get(key("strings"), PersistentDataType.LIST.strings()));
        assertEquals(List.of(), pdc.get(key("empty"), PersistentDataType.LIST.strings()), "an empty list stays a list");
        PersistentDataContainer nested = pdc.get(key("nested"), PersistentDataType.TAG_CONTAINER);
        assertNotNull(nested, "the nested container");
        assertEquals("inner", nested.get(key("inner"), PersistentDataType.STRING));
        List<PersistentDataContainer> containers = pdc.get(key("containers"), PersistentDataType.LIST.dataContainers());
        assertNotNull(containers, "the list of containers");
        assertEquals(2, containers.size());
        assertEquals(2, containers.get(1).get(key("index"), PersistentDataType.INTEGER));
    }

    // ------------------------------------------------------------------ the scene

    private record Scene(List<Entity> all, List<Entity> saved, Horse horse, Zombie rider, Cow cowOnPost, Donkey donkeyOnVillager,
                         ItemFrame frame, ArmorStand stand, Villager villager, Pig pig) {
    }

    /** A Slime world with one island chunk in it, and the level that chunk belongs to. */
    private final class Island {
        final SlimeLevelInstance level;
        final SlimeInMemoryWorld world;
        final SlimeChunkLevel chunk;
        final ChunkEntitySlices slices;

        Island(String name, SlimePropertyMap properties) throws Exception {
            this(name, SlimeFixtures.world(properties));
        }

        Island(String name, SlimeWorld initial) throws Exception {
            this.level = newLevel(name);
            this.world = new SlimeInMemoryWorld(new SlimeBootstrap(initial), level);
            when(level.getSlimeInstance()).thenReturn(world);
            // What the constructor of a SlimeLevelInstance sets and its saves and chunk loads read.
            setField(ServerLevel.class, level, "slimeInstance", world);
            setField(SlimeLevelInstance.class, level, "saveLock", new Object());
            setField(SlimeLevelInstance.class, level, "saves", new SaveChain());
            setField(SlimeLevelInstance.class, level, "saveAlignment", new dev.btc.core.playerdata.SaveAlignment(System::nanoTime));
            this.slices = new ChunkEntitySlices(level, CHUNK_X, CHUNK_Z, FullChunkStatus.FULL, null, -4, 19);
            this.chunk = newChunk(level);
            wireChunkHolder(level, slices);
        }

        Scene populate() throws Exception {
            Scene scene = buildScene(level);
            for (Entity entity : scene.all()) {
                slices.entities.add(entity);
            }
            return scene;
        }

        /** The chunk leaves memory, the way NewChunkHolder hands it to the Slime world before it removes the entities. */
        void unload() {
            world.unload(chunk, slices, null);
        }

        /** The entity chunk a Moonrise holder makes for entities added to a chunk whose entity data is not loaded: transient. */
        ChunkEntitySlices transientSlices(Entity... entities) {
            ChunkEntitySlices transientSlices = new ChunkEntitySlices(level, CHUNK_X, CHUNK_Z, FullChunkStatus.INACCESSIBLE, null, -4, 19);
            transientSlices.setTransient(true);
            for (Entity entity : entities) transientSlices.entities.add(entity);
            return transientSlices;
        }

        /**
         * The entity chunk unloads with no chunk beside it: the real {@code NewChunkHolder#unloadStage2} on a holder that holds
         * nothing else. Only the two things it asks of the rest of Moonrise are simulated: the platform hook that unloads an
         * entity (which takes it out of its slices, as the entity lookup callback does) and the entity lookup.
         */
        void unloadEntityDataWithoutChunk(ChunkEntitySlices unloading) throws Exception {
            when(level.moonrise$getEntityLookup()).thenReturn(mock(ca.spottedleaf.moonrise.patches.chunk_system.level.entity.server.ServerEntityLookup.class));
            org.mockito.Mockito.doCallRealMethod().when(level).unloadEntitiesWithoutChunk(org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt(), any(ChunkEntitySlices.class));
            ca.spottedleaf.moonrise.common.PlatformHooks hooks = mock(ca.spottedleaf.moonrise.common.PlatformHooks.class);
            org.mockito.Mockito.doAnswer(call -> {
                unloading.entities.remove(call.<Entity>getArgument(0));
                return null;
            }).when(hooks).unloadEntity(any(Entity.class));

            NewChunkHolder holder = mock(NewChunkHolder.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
            setField(NewChunkHolder.class, holder, "world", level);
            setField(NewChunkHolder.class, holder, "chunkX", CHUNK_X);
            setField(NewChunkHolder.class, holder, "chunkZ", CHUNK_Z);
            setField(NewChunkHolder.class, holder, "entityDataUnload",
                new NewChunkHolder.UnloadTask(new ca.spottedleaf.concurrentutil.completable.CallbackCompletable<>(), null, null));
            Class<?> stateType = Class.forName(NewChunkHolder.class.getName() + "$UnloadState");
            java.lang.reflect.Constructor<?> constructor = stateType.getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            Object state = constructor.newInstance(holder, null, unloading, null);
            java.lang.reflect.Method stage2 = NewChunkHolder.class.getDeclaredMethod("unloadStage2", stateType);
            stage2.setAccessible(true);
            try (MockedStatic<ca.spottedleaf.moonrise.common.PlatformHooks> platform = mockStatic(ca.spottedleaf.moonrise.common.PlatformHooks.class)) {
                platform.when(ca.spottedleaf.moonrise.common.PlatformHooks::get).thenReturn(hooks);
                try {
                    stage2.invoke(holder, state);
                } catch (java.lang.reflect.InvocationTargetException failure) {
                    if (failure.getCause() instanceof Exception exception) throw exception;
                    throw failure;
                }
            }
        }

        /** The chunk becomes the live one of the world, as at the load callback of a SlimeChunkLevel. */
        void promote() {
            world.promoteInChunkStorage(chunk);
        }

        /** The chunk data as the Slime chunk loader serves it to the chunk system: ChunkDataLoadTask, run as its scheduler runs it. */
        LevelChunk loadChunkData() {
            ChunkTaskScheduler scheduler = mock(ChunkTaskScheduler.class);
            Runnable[] task = new Runnable[1];
            when(scheduler.createChunkTask(org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt(), any(Runnable.class),
                any(ca.spottedleaf.concurrentutil.util.Priority.class))).thenAnswer(call -> {
                    task[0] = call.getArgument(2);
                    return mock(ca.spottedleaf.concurrentutil.executor.PrioritisedExecutor.PrioritisedTask.class);
                });
            List<ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.GenericDataLoadTask.TaskResult<net.minecraft.world.level.chunk.ChunkAccess, Throwable>> results = new ArrayList<>();
            new com.infernalsuite.asp.level.moonrise.ChunkDataLoadTask(null, scheduler, level, CHUNK_X, CHUNK_Z,
                ca.spottedleaf.concurrentutil.util.Priority.NORMAL, results::add);
            task[0].run();
            assertEquals(1, results.size(), "the load reports back once");
            assertNotNull(results.get(0).left(), "a chunk is served: " + results.get(0).right());
            return ((net.minecraft.world.level.chunk.ImposterProtoChunk) results.get(0).left()).getWrapped();
        }

        @SuppressWarnings("unchecked")
        void addBlockEntity(BlockPos pos, net.minecraft.world.level.block.entity.BlockEntity blockEntity) throws ReflectiveOperationException {
            Field field = net.minecraft.world.level.chunk.ChunkAccess.class.getDeclaredField("blockEntities");
            field.setAccessible(true);
            ((Map<BlockPos, net.minecraft.world.level.block.entity.BlockEntity>) field.get(chunk)).put(pos, blockEntity);
        }

        /** What the loader of the Slime world serves for the chunk, as entities of {@code into}. */
        List<Entity> load(ServerLevel into) throws Exception {
            SlimeEntityDataLoader loader = new SlimeEntityDataLoader(null, mock(ChunkTaskScheduler.class), level);
            var data = loader.readData(CHUNK_X, CHUNK_Z);
            CompoundTag tag = loader.finishRead(CHUNK_X, CHUNK_Z, data);
            assertNotNull(tag, "the loader has entity data for the chunk");
            return ChunkEntitySlices.readEntities(into, new ChunkPos(CHUNK_X, CHUNK_Z), tag);
        }

        /** The world as a save writes it, then as the next start reads it: a new level, a new world. */
        Island writeAndReadBack(String name) throws Exception {
            byte[] file = SlimeSerializer.serialize(world.getSerializableCopy());
            SlimeWorld read = SlimeFixtures.read(file);
            return new Island(name, read);
        }

        /** A save of the world, as every save of a Slime level is made: SlimeLevelInstance#saveInternal, written on the save pool. */
        CompletableFuture<?> save() {
            try {
                java.lang.reflect.Method saveInternal = SlimeLevelInstance.class.getDeclaredMethod("saveInternal");
                saveInternal.setAccessible(true);
                return (CompletableFuture<?>) saveInternal.invoke(level);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }

        /** The entities of the island chunk, as {@link #load} serves them into this island's level. */
        List<Entity> loadAll() throws Exception {
            return load(level);
        }
    }

    // ------------------------------------------------------------------ 6.10 helpers

    private static final String RACE_WORLD = "btcsky_isle_race_0001";
    private static final long STILL_BLOCKED_MS = 300L;
    private static final long WAIT_SECONDS = 20L;

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path storage;

    private static SkeletonSlimeWorld emptyWorld(SlimeLoader loader) {
        return new SkeletonSlimeWorld(RACE_WORLD, loader, false, new Long2ObjectOpenHashMap<>(), new ConcurrentHashMap<>(),
            new SlimePropertyMap(), net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version());
    }

    /** The island as it was in its source before the player built on it: no chunk, no mob. */
    private static SkeletonSlimeWorld storedEmptyWorld(SlimeLoader loader) throws IOException {
        SkeletonSlimeWorld world = emptyWorld(loader);
        loader.saveWorld(RACE_WORLD, SlimeSerializer.serialize(world));
        return world;
    }

    private static SlimeWorld readWorld(SlimeLoader loader, boolean readOnly) {
        try {
            return AdvancedSlimePaper.instance().readWorld(loader, RACE_WORLD, readOnly, new SlimePropertyMap());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A source that holds no lease, written as the production {@code file} loader writes (one file per world, opened and
     * truncated, then written), whose next write can be held before it starts: a slow disk, a large island.
     */
    private static final class SlowLoader implements SlimeLoader {
        private final java.nio.file.Path directory;
        private final java.util.concurrent.atomic.AtomicBoolean holdNext = new java.util.concurrent.atomic.AtomicBoolean();
        private final CountDownLatch held = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        SlowLoader(java.nio.file.Path directory) throws IOException {
            this.directory = java.nio.file.Files.createDirectories(directory);
        }

        /** Starts {@code save} with its write held; returns once the write is held. */
        CompletableFuture<?> holdNextWrite(java.util.function.Supplier<CompletableFuture<?>> save) throws InterruptedException {
            this.holdNext.set(true);
            CompletableFuture<?> started = save.get();
            assertTrue(this.held.await(WAIT_SECONDS, TimeUnit.SECONDS), "the save reaches its write");
            return started;
        }

        void releaseWrite() {
            this.released.countDown();
        }

        private java.io.File file(String worldName) {
            return this.directory.resolve(worldName + ".slime").toFile();
        }

        @Override
        public byte[] readWorld(String worldName) throws UnknownWorldException, IOException {
            if (!worldExists(worldName)) throw new UnknownWorldException(worldName);
            try (java.io.FileInputStream in = new java.io.FileInputStream(file(worldName))) {
                return in.readAllBytes();
            }
        }

        @Override
        public boolean worldExists(String worldName) {
            return file(worldName).exists();
        }

        @Override
        public List<String> listWorlds() {
            return List.of();
        }

        @Override
        public void saveWorld(String worldName, byte[] serializedWorld) throws IOException {
            if (this.holdNext.compareAndSet(true, false)) {
                this.held.countDown();
                try {
                    if (!this.released.await(WAIT_SECONDS, TimeUnit.SECONDS)) throw new IOException("the held write was never released");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new java.io.InterruptedIOException();
                }
            }
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file(worldName))) {
                out.write(serializedWorld);
            }
        }

        @Override
        public void deleteWorld(String worldName) throws UnknownWorldException, IOException {
            if (!worldExists(worldName)) throw new UnknownWorldException(worldName);
            if (!file(worldName).delete()) throw new IOException("could not delete " + worldName);
        }
    }

    private Scene buildScene(ServerLevel level) throws Exception {
        // A mount and its passenger.
        Horse horse = create(EntityTypes.HORSE, level, 49.5, 64, -29.5);
        horse.setItemSlot(EquipmentSlot.SADDLE, new ItemStack(Items.SADDLE));
        horse.setCustomName(Component.literal("Eclair"));
        Zombie rider = create(EntityTypes.ZOMBIE, level, 49.5, 64, -29.5);
        rider.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
        assertTrue(rider.startRiding(horse, true, false), "the zombie rides the horse");

        // A cow tied to a fence post, a donkey tied to the villager.
        LeashFenceKnotEntity knot = new LeashFenceKnotEntity(level, POST);
        Cow cow = create(EntityTypes.COW, level, 52.5, 64, -26.5);
        cow.setLeashedTo(knot, false);
        assertSame(knot, cow.getLeashData().leashHolder, "the cow is tied");

        // A villager with a trade list, experience and a restock time.
        Villager villager = create(EntityTypes.VILLAGER, level, 55.5, 64, -22.5);
        villager.setVillagerData(new VillagerData(BuiltInRegistries.VILLAGER_TYPE.getOrThrow(VillagerType.PLAINS),
            BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.FARMER), 3));
        villager.setVillagerDataFinalized(true);
        villager.setVillagerXp(75);
        MerchantOffers offers = new MerchantOffers();
        MerchantOffer wheat = new MerchantOffer(new ItemCost(Items.WHEAT, 20), new ItemStack(Items.EMERALD), 16, 2, 0.05F);
        wheat.increaseUses();
        offers.add(wheat);
        offers.add(new MerchantOffer(new ItemCost(Items.EMERALD, 1), Optional.of(new ItemCost(Items.WHEAT, 5)), new ItemStack(Items.BREAD, 6),
            4, 12, 5, 0.05F, 0, false, null));
        villager.setOffers(offers);
        setField(Villager.class, villager, "lastRestockGameTime", RESTOCK_TIME);
        Donkey donkey = create(EntityTypes.DONKEY, level, 56.5, 64, -21.5);
        donkey.setLeashedTo(villager, false);
        assertSame(villager, donkey.getLeashData().leashHolder, "the donkey is tied");

        // An item frame holding an item with data, an armor stand dressed up.
        ItemFrame frame = new ItemFrame(level, new BlockPos(CHUNK_X * 16 + 8, 66, CHUNK_Z * 16 + 3), Direction.NORTH);
        ItemStack framed = new ItemStack(Items.DIAMOND_SWORD);
        framed.set(DataComponents.CUSTOM_NAME, Component.literal("Epee de l'ile"));
        CompoundTag custom = new CompoundTag();
        custom.putString("btc", "island sword");
        framed.set(DataComponents.CUSTOM_DATA, CustomData.of(custom));
        frame.setItem(framed, false);
        frame.setRotation(3);
        ArmorStand stand = new ArmorStand(level, CHUNK_X * 16 + 10.5, 64, CHUNK_Z * 16 + 10.5);
        stand.setShowArms(true);
        stand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
        stand.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
        stand.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.TRIDENT));

        // A pig that carries the PDC of a plugin: every primitive type, a nested container, lists.
        Pig pig = create(EntityTypes.PIG, level, 58.5, 64, -19.5);
        fillPdc(pig.getBukkitEntity().getPersistentDataContainer());

        List<Entity> all = List.of(horse, rider, knot, cow, villager, donkey, frame, stand, pig);
        List<Entity> saved = all.stream().filter(entity -> entity != knot).toList(); // a fence knot is never saved: it is made again
        return new Scene(all, saved, horse, rider, cow, donkey, frame, stand, villager, pig);
    }

    private static void fillPdc(PersistentDataContainer pdc) {
        pdc.set(key("byte"), PersistentDataType.BYTE, (byte) 7);
        pdc.set(key("short"), PersistentDataType.SHORT, (short) 300);
        pdc.set(key("int"), PersistentDataType.INTEGER, 70_000);
        pdc.set(key("long"), PersistentDataType.LONG, 5_000_000_000L);
        pdc.set(key("float"), PersistentDataType.FLOAT, 1.5F);
        pdc.set(key("double"), PersistentDataType.DOUBLE, Math.PI);
        pdc.set(key("string"), PersistentDataType.STRING, "islet 7");
        pdc.set(key("boolean"), PersistentDataType.BOOLEAN, true);
        pdc.set(key("bytes"), PersistentDataType.BYTE_ARRAY, new byte[] {1, 2, 3});
        pdc.set(key("ints"), PersistentDataType.INTEGER_ARRAY, new int[] {4, 5, 6});
        pdc.set(key("longs"), PersistentDataType.LONG_ARRAY, new long[] {7L, 8L, 9L});
        pdc.set(key("strings"), PersistentDataType.LIST.strings(), List.of("a", "b"));
        pdc.set(key("empty"), PersistentDataType.LIST.strings(), List.of());
        PersistentDataContainer nested = pdc.getAdapterContext().newPersistentDataContainer();
        nested.set(key("inner"), PersistentDataType.STRING, "inner");
        pdc.set(key("nested"), PersistentDataType.TAG_CONTAINER, nested);
        List<PersistentDataContainer> containers = new ArrayList<>();
        for (int index = 1; index <= 2; index++) {
            PersistentDataContainer element = pdc.getAdapterContext().newPersistentDataContainer();
            element.set(key("index"), PersistentDataType.INTEGER, index);
            containers.add(element);
        }
        pdc.set(key("containers"), PersistentDataType.LIST.dataContainers(), containers);
    }

    private static NamespacedKey key(String name) {
        return new NamespacedKey("btc", name);
    }

    // ------------------------------------------------------------------ helpers

    private static <T extends Entity> T create(EntityType<T> type, ServerLevel level, double x, double y, double z) {
        T entity = type.create(level, EntitySpawnReason.LOAD);
        assertNotNull(entity, "an entity of type " + type + " is created");
        entity.setPos(x, y, z);
        return entity;
    }

    private static CompoundTag nbt(Entity entity) {
        try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(LOGGER)) {
            TagValueOutput output = TagValueOutput.createWithContext(reporter, entity.registryAccess());
            assertTrue(entity.save(output), "the entity is saved: " + entity.getType());
            return output.buildResult();
        }
    }

    private static CompoundTag offers(Villager villager) {
        return (CompoundTag) MerchantOffers.CODEC.encodeStart(RegistryOps.create(NbtOps.INSTANCE, registries), villager.getOffers()).getOrThrow();
    }

    private static long restockTime(Villager villager) throws ReflectiveOperationException {
        Field field = Villager.class.getDeclaredField("lastRestockGameTime");
        field.setAccessible(true);
        return field.getLong(villager);
    }

    /** What a CraftEntity is to the entity code here: its PDC, saved as BukkitValues and read back. The rest is not needed. */
    private static CraftEntity craftEntity(Entity entity) {
        try {
            // The Craft class CraftEntity#getEntity would pick, found by name from the most specific class up: CraftHorse for a Horse...
            Class<?> craftType = CraftEntity.class;
            search:
            for (Class<?> type = entity.getClass(); type != null; type = type.getSuperclass()) {
                try {
                    Class<?> candidate = Class.forName("org.bukkit.craftbukkit.entity.Craft" + type.getSimpleName());
                    if (CraftEntity.class.isAssignableFrom(candidate)) {
                        craftType = candidate;
                        break search;
                    }
                } catch (ClassNotFoundException notThisOne) {
                    // try the parent class
                }
            }
            CraftEntity craft = (CraftEntity) mock(craftType, withSettings().defaultAnswer(CALLS_REAL_METHODS));
            setField(CraftEntity.class, craft, "persistentDataContainer", new CraftPersistentDataContainer(SlimeNMSBridgeImpl.PERSISTENT_DATA_TYPE_REGISTRY));
            setField(CraftEntity.class, craft, "entity", entity);
            return craft;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Class<?> type = owner;
        while (true) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException notHere) {
                type = type.getSuperclass(); // the field of a parent class: ChunkAccess for a chunk
                if (type == null) throw notHere;
            }
        }
    }

    /** A level that holds what the entity code and the Slime world read from it. */
    private SlimeLevelInstance newLevel(String name) throws Exception {
        SlimeLevelInstance level = mock(SlimeLevelInstance.class);
        AtomicInteger ids = new AtomicInteger();
        when(level.getNextEntityId()).thenAnswer(call -> ids.incrementAndGet());
        when(level.registryAccess()).thenReturn(registries);
        when(level.getRandom()).thenReturn(RandomSource.create());
        when(level.enabledFeatures()).thenReturn(FeatureFlags.VANILLA_SET);
        when(level.getDifficulty()).thenReturn(Difficulty.NORMAL);
        when(level.getMinecraftWorld()).thenReturn(level);
        when(level.getServer()).thenReturn(mock(net.minecraft.server.MinecraftServer.class, org.mockito.Mockito.RETURNS_DEEP_STUBS));
        // A villager asks its schedule for the activity at its position when it is made.
        net.minecraft.world.attribute.EnvironmentAttributeSystem attributes = mock(net.minecraft.world.attribute.EnvironmentAttributeSystem.class);
        when(attributes.getValue(any(net.minecraft.world.attribute.EnvironmentAttribute.class), any(net.minecraft.world.phys.Vec3.class)))
            .thenAnswer(call -> net.minecraft.world.entity.schedule.Activity.IDLE);
        when(level.environmentAttributes()).thenReturn(attributes);
        CraftWorld world = mock(CraftWorld.class);
        when(world.getUID()).thenReturn(UUID.nameUUIDFromBytes(name.getBytes()));
        when(world.getName()).thenReturn(name);
        when(level.getWorld()).thenReturn(world);
        when(level.paperConfig()).thenReturn(configPart(WorldConfiguration.class));
        ServerChunkCache source = mock(ServerChunkCache.class);
        when(source.getLightEngine()).thenReturn(mock(net.minecraft.server.level.ThreadedLevelLightEngine.class));
        when(level.getChunkSource()).thenReturn(source);

        io.papermc.paper.world.saveddata.PaperLevelOverrides data = mock(io.papermc.paper.world.saveddata.PaperLevelOverrides.class);
        when(data.getLevelName()).thenReturn(name);
        org.spigotmc.SpigotWorldConfig spigot = mock(org.spigotmc.SpigotWorldConfig.class);
        spigot.hangingTickFrequency = 100; // hanging entities take their first check from it, as a modulus
        setField(net.minecraft.world.level.Level.class, level, "spigotConfig", spigot);
        setField(ServerLevel.class, level, "serverLevelData", data);
        setField(ServerLevel.class, level, "persistentDataContainer", new CraftPersistentDataContainer(SlimeNMSBridgeImpl.PERSISTENT_DATA_TYPE_REGISTRY));
        return level;
    }

    /** The Paper config of a world, with every section there and every map empty: what entities read at creation and load. */
    private static <T> T configPart(Class<T> type) throws ReflectiveOperationException {
        T part = mock(type);
        for (Field field : type.getFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            Class<?> fieldType = field.getType();
            Object value = null;
            if (ConfigurationPart.class.isAssignableFrom(fieldType)) value = configPart(fieldType);
            else if (fieldType == it.unimi.dsi.fastutil.objects.Reference2ObjectMap.class) value = new Reference2ObjectOpenHashMap<>();
            else if (fieldType == it.unimi.dsi.fastutil.objects.Reference2IntMap.class) value = new Reference2IntOpenHashMap<>();
            else if (field.getName().equals("doorBreakingDifficulty")) value = new java.util.IdentityHashMap<>(Map.of(EntityTypes.ZOMBIE, List.of(Difficulty.HARD))); // read by the Zombie constructor
            else if (fieldType == Map.class) value = new HashMap<>();
            else if (fieldType == List.class) value = new ArrayList<>();
            else if (fieldType == Set.class) value = new HashSet<>();
            if (value != null) {
                field.setAccessible(true);
                field.set(part, value);
            }
        }
        return part;
    }

    /** The chunk of the island: no block, it is the entities that matter here. */
    private static SlimeChunkLevel newChunk(SlimeLevelInstance level) throws Exception {
        SlimeChunkLevel chunk = mock(SlimeChunkLevel.class);
        setField(net.minecraft.world.level.chunk.ChunkAccess.class, chunk, "locX", CHUNK_X);
        setField(net.minecraft.world.level.chunk.ChunkAccess.class, chunk, "locZ", CHUNK_Z);
        setField(LevelChunk.class, chunk, "level", level);
        setField(net.minecraft.world.level.chunk.ChunkAccess.class, chunk, "persistentDataContainer",
            new org.bukkit.craftbukkit.persistence.DirtyCraftPersistentDataContainer(SlimeNMSBridgeImpl.PERSISTENT_DATA_TYPE_REGISTRY));
        setField(net.minecraft.world.level.chunk.ChunkAccess.class, chunk, "heightmaps", new HashMap<>());
        setField(LevelChunk.class, chunk, "blockEntities", new HashMap<>());
        when(chunk.getPos()).thenReturn(new ChunkPos(CHUNK_X, CHUNK_Z));
        when(chunk.getLevel()).thenReturn(level);
        when(chunk.getSectionsCount()).thenReturn(0);
        when(chunk.getSections()).thenReturn(new LevelChunkSection[0]);
        // The chunk of the world storage is a view of this one, created when the chunk loads.
        when(chunk.getNmsSlimeChunk()).thenReturn(new NMSSlimeChunk(chunk, null));
        return chunk;
    }

    /** The holder of the chunk hands out the entity slices, as NewChunkHolder does for NmsUtil#getChunkHolder. */
    private static void wireChunkHolder(SlimeLevelInstance level, ChunkEntitySlices slices) throws ReflectiveOperationException {
        NewChunkHolder holder = mock(NewChunkHolder.class);
        when(holder.getEntityChunk()).thenReturn(slices);
        ChunkHolderManager manager = mock(ChunkHolderManager.class);
        when(manager.getChunkHolder(CHUNK_X, CHUNK_Z)).thenReturn(holder);
        ChunkTaskScheduler scheduler = mock(ChunkTaskScheduler.class);
        setField(ChunkTaskScheduler.class, scheduler, "chunkHolderManager", manager);
        when(level.moonrise$getChunkTaskScheduler()).thenReturn(scheduler);
    }
}
