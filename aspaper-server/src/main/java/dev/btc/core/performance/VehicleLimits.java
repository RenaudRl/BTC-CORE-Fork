package dev.btc.core.performance;

import dev.btc.core.config.BTCCoreConfig;

/**
 * What a crowd of minecarts and boats may cost: the number of minecarts a chunk takes before a new one is refused, and the
 * work a vehicle may spend looking for the entities it collides with. From Scissors-ASP b3d0a42ada and ed6f5763df
 * (Telesphoreo, GPL-3.0), patch 0007. Both are off by default ({@code performance.minecarts.limit-per-chunk},
 * {@code performance.vehicle-collisions.bound-work}): with them off, nothing of the game changes.
 */
public final class VehicleLimits {
    private VehicleLimits() {
    }

    /** Whether a new minecart is refused in a chunk that already holds {@code minecartsInChunk} of them. */
    public static boolean minecartSpawnRefused(final int minecartsInChunk) {
        return BTCCoreConfig.minecartLimitPerChunk && minecartsInChunk >= BTCCoreConfig.minecartMaxPerChunk;
    }

    public static int maxMinecartsPerChunk() {
        return BTCCoreConfig.minecartMaxPerChunk;
    }

    /** Whether the collision queries of vehicles (movement, push and pickup) are bounded. */
    public static boolean collisionsBounded() {
        return BTCCoreConfig.vehicleCollisionBound;
    }

    /** The raw candidates a vehicle looks at per phase and per tick, at most; the configured limit of Paper may be lower. */
    public static int maxCollisionCandidates() {
        return BTCCoreConfig.vehicleCollisionMaxCandidates;
    }

    /** The chunk, section and entity visits a vehicle may make per phase and per tick. */
    public static int maxCollisionScanSteps() {
        return BTCCoreConfig.vehicleCollisionMaxScanSteps;
    }
}
