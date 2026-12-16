package dev.btc.core.world;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Checkup 10.5.1 (btccore.yml {@code world.autosave-spread}). Vanilla gives every world its full autosave on the
 * same tick ({@code tickCount % autosavePeriod == 0}): measured on the 2.3 bench, 13 worlds (10 Slime islands of
 * 16 filled chunks) saved together and that tick took 10 to 20 ms against 0.3 ms for the others. With the option
 * on, each world keeps one full save per period but at its own phase, drawn at random when the world is created,
 * so the copies a save takes on the tick thread are spread over the period.
 *
 * <p>Ported from CraftCanvas/Canvas 1a05366bb22c5d01fcded204fe6408414fb09118 ("Region Threading",
 * {@code createInitialAutosavePoint}: a random initial offset per world, GPL-3.0); here in ticks.
 */
public final class AutosaveSpread {

    private AutosaveSpread() {
    }

    /** @return the phase of a new world, the same for its whole life; any non-negative int */
    public static int newPhase() {
        return ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE);
    }

    /**
     * @param tickCount the server tick
     * @param period    the autosave period in ticks ({@code bukkit.yml ticks-per.autosave}); 0 or less = no autosave
     * @param phase     the world's phase from {@link #newPhase()}
     * @param spread    {@code world.autosave-spread}; false = vanilla, every world on the same tick
     * @return whether this world makes its full save on this tick
     */
    public static boolean isFullSave(final int tickCount, final int period, final int phase, final boolean spread) {
        if (period <= 0) {
            return false;
        }
        final int offset = spread ? Math.floorMod(phase, period) : 0;
        // long: tickCount + offset may pass Integer.MAX_VALUE on a server that has run for years.
        return Math.floorMod((long) tickCount + offset, (long) period) == 0L;
    }
}
