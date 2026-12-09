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

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void save() {
        savedZombies = BTCCoreConfig.chunkLoadGuardZombieReinforcements;
        savedPhantoms = BTCCoreConfig.chunkLoadGuardPhantomSpawns;
    }

    @AfterEach
    void restore() {
        BTCCoreConfig.chunkLoadGuardZombieReinforcements = savedZombies;
        BTCCoreConfig.chunkLoadGuardPhantomSpawns = savedPhantoms;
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
