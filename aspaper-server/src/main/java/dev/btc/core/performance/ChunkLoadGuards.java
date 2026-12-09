package dev.btc.core.performance;

import dev.btc.core.config.BTCCoreConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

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
     * Chunk loads a world grants per tick to projectiles flying into unloaded chunks. One per world, held by the
     * level and used by the thread that ticks it, so nothing is shared between worlds.
     */
    public static final class Budget {
        private long tick = Long.MIN_VALUE;
        private int used;

        /** Takes one load of the tick {@code now}; false once {@code max} were taken in it. */
        public boolean tryTake(long now, int max) {
            if (now != tick) {
                tick = now;
                used = 0;
            }
            if (used >= max) return false;
            used++;
            return true;
        }
    }

    /** What a projectile that wants to enter a given chunk is told. */
    public enum Entry { GO, REFUSED, STOP }

    /**
     * Projectiles: whether a projectile that moves from chunk to chunk may enter one that is not loaded. A load
     * costs one of the world's {@code max-per-tick} and one of the projectile's {@code max-per-projectile};
     * {@link Entry#REFUSED} leaves the projectile where it is until the tick budget allows, {@link Entry#STOP}
     * means it spent its own and must stop moving sideways. Airplane's "reduce projectile chunk loading"
     * (Technove, GPL-3.0), via Gale (Martijn Muijsers) and Leaf 0009; the counters are per world and per
     * projectile instead of static, so worlds ticked in parallel do not share them.
     */
    public static Entry projectileEntry(Level level, Budget budget, int loadedByProjectile, int fromX, int fromZ, int toX, int toZ) {
        if (!BTCCoreConfig.chunkLoadGuardProjectiles) return Entry.GO;
        if (fromX == toX && fromZ == toZ) return Entry.GO;
        if (level.getChunkIfLoadedImmediately(toX, toZ) != null) return Entry.GO;
        if (loadedByProjectile >= BTCCoreConfig.chunkLoadGuardProjectilesPerProjectile) return Entry.STOP;
        return budget.tryTake(level.getGameTime(), BTCCoreConfig.chunkLoadGuardProjectilesPerTick) ? Entry.GO : Entry.REFUSED;
    }

    /**
     * Zombie reinforcements: whether the spot picked for one lies in a chunk that is not loaded and must be
     * skipped, as {@code isSpawnPositionOk} would load it to read the block. Paper#11175 (Newwind, GPL-3.0-only), via Leaf 0144.
     */
    public static boolean skipReinforcementAt(Level level, BlockPos pos) {
        return BTCCoreConfig.chunkLoadGuardZombieReinforcements
            && level.getChunkIfLoadedImmediately(pos.getX() >> 4, pos.getZ() >> 4) == null;
    }

    /**
     * Phantoms: the block a phantom would appear in. With the guard on, {@code null} when its chunk is not
     * loaded, and the spawn attempt is dropped instead of loading it. MultiPaper (PureGero, GPL-3.0), via Gale and Leaf 0062.
     */
    public static @Nullable BlockState phantomSpawnState(Level level, BlockPos pos) {
        return BTCCoreConfig.chunkLoadGuardPhantomSpawns ? level.getBlockStateIfLoaded(pos) : level.getBlockState(pos);
    }
}
