package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Checkup 10.5.1: the full autosave of each world at its own phase, one per period (world.autosave-spread). */
class AutosaveSpreadTest {

    private static final int PERIOD = 6000;

    @Test
    void off_every_world_saves_on_the_vanilla_tick_whatever_its_phase() {
        for (int phase : new int[] {0, 1, 1234, 5999, 6000, Integer.MAX_VALUE - 1}) {
            for (int tick = 0; tick < 3 * PERIOD; tick++) {
                assertEquals(tick % PERIOD == 0, AutosaveSpread.isFullSave(tick, PERIOD, phase, false), "phase " + phase + " tick " + tick);
            }
        }
    }

    @Test
    void on_a_world_saves_once_per_period_at_its_own_phase() {
        int phase = 1234;
        int saves = 0;
        int firstSave = -1;
        for (int tick = 1; tick <= 3 * PERIOD; tick++) {
            if (AutosaveSpread.isFullSave(tick, PERIOD, phase, true)) {
                saves++;
                if (firstSave < 0) firstSave = tick;
            }
        }
        assertEquals(3, saves);
        assertEquals(PERIOD - 1234, firstSave);
    }

    @Test
    void on_twelve_worlds_no_longer_share_one_tick() {
        int[] phases = new int[12];
        for (int i = 0; i < phases.length; i++) phases[i] = 17 + 487 * i; // distinct phases, as random ones would be
        Map<Integer, Integer> worldsPerTick = new HashMap<>();
        for (int tick = 0; tick < PERIOD; tick++) {
            for (int phase : phases) {
                if (AutosaveSpread.isFullSave(tick, PERIOD, phase, true)) worldsPerTick.merge(tick, 1, Integer::sum);
            }
        }
        assertEquals(12, worldsPerTick.values().stream().mapToInt(Integer::intValue).sum(), "each world saves once");
        assertEquals(1, worldsPerTick.values().stream().mapToInt(Integer::intValue).max().orElseThrow(), "one world per tick");
    }

    @Test
    void no_period_no_autosave_and_no_overflow_near_the_last_tick() {
        assertFalse(AutosaveSpread.isFullSave(0, 0, 5, true));
        assertFalse(AutosaveSpread.isFullSave(6000, -1, 5, false));
        int saves = 0;
        for (int tick = Integer.MAX_VALUE - 2 * PERIOD; tick > 0 && tick <= Integer.MAX_VALUE - 1; tick++) {
            if (AutosaveSpread.isFullSave(tick, PERIOD, Integer.MAX_VALUE - 1, true)) saves++;
        }
        assertTrue(saves >= 1 && saves <= 2, "one save per period up to the last tick, got " + saves);
    }

    @Test
    void a_new_phase_is_never_negative() {
        for (int i = 0; i < 1000; i++) assertTrue(AutosaveSpread.newPhase() >= 0);
    }
}
