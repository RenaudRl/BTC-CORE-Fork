package dev.btc.core.slime;

import java.util.concurrent.atomic.AtomicLong;

/**
 * What the saves of Slime worlds could not keep of the entities of islands (6.3, 6.8), since the server started: the
 * figures {@code /btccore} shows. An entity whose own save fails is either kept as it was last saved, or - when it never
 * was - left out of the chunk; either way the world around it still saves.
 */
public final class EntitySaveFailures {

    private static final AtomicLong KEPT = new AtomicLong();
    private static final AtomicLong LOST = new AtomicLong();
    private static final AtomicLong RESET_BLOCK_ENTITIES = new AtomicLong();

    private EntitySaveFailures() {
    }

    /** An entity could not be saved, and the state it was last saved with was written in its place. Any thread. */
    public static void kept() {
        KEPT.incrementAndGet();
    }

    /** An entity could not be saved and was never saved before: it is not in the chunk that was written. Any thread. */
    public static void lost() {
        LOST.incrementAndGet();
    }

    /** A block entity could not be saved: it is written empty, or left out, and its container is rebuilt empty at the next load. Any thread. */
    public static void blockEntityReset() {
        RESET_BLOCK_ENTITIES.incrementAndGet();
    }

    /** Block entities that could not be saved since the server started. */
    public static long blockEntitiesResetCount() {
        return RESET_BLOCK_ENTITIES.get();
    }

    /** Entities written with their last known state instead of their current one. */
    public static long keptCount() {
        return KEPT.get();
    }

    /** Entities left out of a save because nothing of them could be written. */
    public static long lostCount() {
        return LOST.get();
    }
}
