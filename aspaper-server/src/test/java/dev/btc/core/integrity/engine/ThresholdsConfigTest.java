package dev.btc.core.integrity.engine;

import dev.btc.core.config.AnticheatConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The thresholds that were Java constants are keys of anticheat.yml now, with the old values as defaults. */
class ThresholdsConfigTest {

    @TempDir
    Path dir;

    @AfterEach
    void restoreDefaults() throws IOException {
        // AnticheatConfig is static: leave it as delivered for the tests that read it after this one.
        FreshAnticheatConfig.load(dir);
    }

    @Test
    void theDeliveredDefaultsAreTheFormerConstantsAndTheFileDocumentsThem() throws IOException {
        Path file = FreshAnticheatConfig.load(dir);

        // The literals are the constants as they stood before they became keys.
        assertEquals(300.0, AnticheatConfig.timerViolationMillis);
        assertEquals(3_000.0, AnticheatConfig.timerMaxDebtMillis);
        assertEquals(0.5, AnticheatConfig.arrivalTolerance);
        assertEquals(0.05, AnticheatConfig.speedUncertainty);
        assertEquals(0.03, AnticheatConfig.flyUncertainty);
        assertEquals(0.3, AnticheatConfig.reachUncertainty);
        // And the code still uses the same numbers where it has no config to read.
        assertEquals(TimerCheck.VIOLATION_MILLIS, AnticheatConfig.timerViolationMillis);
        assertEquals(TimerCheck.MAX_DEBT_MILLIS, -AnticheatConfig.timerMaxDebtMillis);
        assertEquals(SentinelEngine.ARRIVAL_TOLERANCE, AnticheatConfig.arrivalTolerance);
        assertEquals(MovementPredictor.HORIZONTAL_UNCERTAINTY, AnticheatConfig.speedUncertainty);
        assertEquals(MovementPredictor.VERTICAL_UNCERTAINTY, AnticheatConfig.flyUncertainty);
        assertEquals(ReachCheck.REACH_UNCERTAINTY, AnticheatConfig.reachUncertainty);

        String written = Files.readString(file);
        for (String key : java.util.List.of("violation-millis: 300.0", "max-debt-millis: 3000.0", "tolerance: 0.5",
            "uncertainty: 0.05", "uncertainty: 0.03", "uncertainty: 0.3")) {
            assertTrue(written.contains(key), key + " in " + written);
        }
        assertTrue(written.contains("# Check sentinel:timer."), "the keys are documented: " + written);
        assertTrue(written.contains("# STAGE-1 THRESHOLDS"), "the section is documented: " + written);
    }

    @Test
    void anOperatorsValuesReachTheEngineThresholds() throws IOException {
        FreshAnticheatConfig.load(dir, """
            thresholds:
              timer:
                violation-millis: 450
                max-debt-millis: 2000
              teleport-arrival:
                tolerance: 0.25
              speed:
                uncertainty: 0.07
              fly:
                uncertainty: 0.04
              reach:
                uncertainty: 0.2
            """);

        assertEquals(new IntegrityThresholds(450, 2_000, 0.25, 0.07, 0.04, 0.2), IntegrityThresholds.configured());
    }

    @Test
    void aNegativeThresholdIsReadAsZeroAndATimerThresholdIsAtLeastOneMillisecond() throws IOException {
        FreshAnticheatConfig.load(dir, """
            thresholds:
              timer:
                violation-millis: -5
              speed:
                uncertainty: -1
            """);

        assertEquals(1.0, AnticheatConfig.timerViolationMillis);
        assertEquals(0.0, AnticheatConfig.speedUncertainty);
    }
}
