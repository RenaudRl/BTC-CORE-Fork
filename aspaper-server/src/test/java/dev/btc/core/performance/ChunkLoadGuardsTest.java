package dev.btc.core.performance;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.btc.core.config.BTCCoreConfig;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Each guard of {@code performance.chunk-load-guards} does nothing when its key is off and refuses an unloaded chunk when on. */
class ChunkLoadGuardsTest {

    private boolean savedZombies;
    private boolean savedPhantoms;
    private boolean savedProjectiles;
    private int savedPerTick;
    private int savedPerProjectile;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void save() {
        savedZombies = BTCCoreConfig.chunkLoadGuardZombieReinforcements;
        savedPhantoms = BTCCoreConfig.chunkLoadGuardPhantomSpawns;
        savedProjectiles = BTCCoreConfig.chunkLoadGuardProjectiles;
        savedPerTick = BTCCoreConfig.chunkLoadGuardProjectilesPerTick;
        savedPerProjectile = BTCCoreConfig.chunkLoadGuardProjectilesPerProjectile;
    }

    @AfterEach
    void restore() {
        BTCCoreConfig.chunkLoadGuardZombieReinforcements = savedZombies;
        BTCCoreConfig.chunkLoadGuardPhantomSpawns = savedPhantoms;
        BTCCoreConfig.chunkLoadGuardProjectiles = savedProjectiles;
        BTCCoreConfig.chunkLoadGuardProjectilesPerTick = savedPerTick;
        BTCCoreConfig.chunkLoadGuardProjectilesPerProjectile = savedPerProjectile;
    }

    @Test
    void phantoms_off_the_block_is_read_the_vanilla_way_and_on_an_unloaded_chunk_gives_nothing() {
        BlockPos pos = new BlockPos(5, 90, 5);
        BlockState stone = Blocks.STONE.defaultBlockState();
        Level level = mock(Level.class);
        when(level.getBlockState(pos)).thenReturn(stone);
        when(level.getBlockStateIfLoaded(pos)).thenReturn(null);

        BTCCoreConfig.chunkLoadGuardPhantomSpawns = false;
        assertSame(stone, ChunkLoadGuards.phantomSpawnState(level, pos));
        verify(level, never()).getBlockStateIfLoaded(pos);

        BTCCoreConfig.chunkLoadGuardPhantomSpawns = true;
        assertNull(ChunkLoadGuards.phantomSpawnState(level, pos));
        when(level.getBlockStateIfLoaded(pos)).thenReturn(stone);
        assertSame(stone, ChunkLoadGuards.phantomSpawnState(level, pos));
    }

    @Test
    void projectiles_off_every_move_goes_ahead_untouched() {
        BTCCoreConfig.chunkLoadGuardProjectiles = false;
        Level level = mock(Level.class);

        assertSame(ChunkLoadGuards.Entry.GO, ChunkLoadGuards.projectileEntry(level, new ChunkLoadGuards.Budget(), 99, 0, 0, 5, 5));
        verifyNoInteractions(level);
    }

    @Test
    void projectiles_on_a_world_grants_a_few_loads_per_tick_and_a_projectile_a_few_in_its_life() {
        BTCCoreConfig.chunkLoadGuardProjectiles = true;
        BTCCoreConfig.chunkLoadGuardProjectilesPerTick = 2;
        BTCCoreConfig.chunkLoadGuardProjectilesPerProjectile = 3;
        Level level = mock(Level.class);
        ChunkLoadGuards.Budget budget = new ChunkLoadGuards.Budget();
        when(level.getGameTime()).thenReturn(100L);

        assertSame(ChunkLoadGuards.Entry.GO, ChunkLoadGuards.projectileEntry(level, budget, 0, 0, 0, 0, 0), "same chunk, nothing to load");
        when(level.getChunkIfLoadedImmediately(1, 1)).thenReturn(mock(ChunkAccess.class));
        assertSame(ChunkLoadGuards.Entry.GO, ChunkLoadGuards.projectileEntry(level, budget, 0, 0, 0, 1, 1), "loaded chunk, nothing to load");

        assertSame(ChunkLoadGuards.Entry.GO, ChunkLoadGuards.projectileEntry(level, budget, 0, 0, 0, 2, 2));
        assertSame(ChunkLoadGuards.Entry.GO, ChunkLoadGuards.projectileEntry(level, budget, 0, 0, 0, 3, 3));
        assertSame(ChunkLoadGuards.Entry.REFUSED, ChunkLoadGuards.projectileEntry(level, budget, 0, 0, 0, 4, 4), "the world spent its two loads");

        when(level.getGameTime()).thenReturn(101L);
        assertSame(ChunkLoadGuards.Entry.GO, ChunkLoadGuards.projectileEntry(level, budget, 0, 0, 0, 4, 4), "a new tick, a new budget");
        assertSame(ChunkLoadGuards.Entry.STOP, ChunkLoadGuards.projectileEntry(level, budget, 3, 0, 0, 6, 6), "the projectile spent its three");
    }

    @Test
    void reinforcements_off_the_chunk_is_not_even_looked_at() {
        BTCCoreConfig.chunkLoadGuardZombieReinforcements = false;
        Level level = mock(Level.class);

        assertFalse(ChunkLoadGuards.skipReinforcementAt(level, new BlockPos(100, 64, 100)));
        verifyNoInteractions(level);
    }

    @Test
    void reinforcements_on_an_unloaded_chunk_is_skipped_and_a_loaded_one_is_not() {
        BTCCoreConfig.chunkLoadGuardZombieReinforcements = true;
        Level level = mock(Level.class);
        when(level.getChunkIfLoadedImmediately(6, 6)).thenReturn(null);
        when(level.getChunkIfLoadedImmediately(7, 7)).thenReturn(mock(ChunkAccess.class));

        assertTrue(ChunkLoadGuards.skipReinforcementAt(level, new BlockPos(100, 64, 100)));
        assertFalse(ChunkLoadGuards.skipReinforcementAt(level, new BlockPos(112, 64, 112)));
    }
}
