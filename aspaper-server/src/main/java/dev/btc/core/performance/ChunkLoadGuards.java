package dev.btc.core.performance;

import dev.btc.core.config.BTCCoreConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * Things the game does that load a chunk on the tick thread, and that a server of islands does not want to
 * wait for: each guard is a key of {@code performance.chunk-load-guards}, off by default. A guard only ever
 * answers "this chunk is not loaded, do not go there"; the world it looks at is the one of the caller, so
 * every world thread of parallel-world-ticking asks its own.
 */
public final class ChunkLoadGuards {

    private ChunkLoadGuards() {
    }

    /**
     * Zombie reinforcements: whether the spot picked for one lies in a chunk that is not loaded and must be
     * skipped, as {@code isSpawnPositionOk} would load it to read the block. Paper#11175 (Newwind, GPL-3.0-only), via Leaf 0144.
     */
    public static boolean skipReinforcementAt(Level level, BlockPos pos) {
        return BTCCoreConfig.chunkLoadGuardZombieReinforcements
            && level.getChunkIfLoadedImmediately(pos.getX() >> 4, pos.getZ() >> 4) == null;
    }
}
