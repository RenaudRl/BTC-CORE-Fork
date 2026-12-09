package dev.btc.core.integrity.engine;

import dev.btc.core.config.AnticheatConfig;

/**
 * The thresholds of the stage-1 checks that used to be Java constants, now keys of {@code anticheat.yml}
 * ({@code thresholds.*}). The defaults are the old constants: a server that sets nothing behaves as before.
 *
 * <p>These are the values for a Java client. What a Bedrock client gets on top is {@link BedrockPolicy},
 * per check; nothing here reads a platform.
 *
 * @param timerViolationMillis how far ahead of real time the packet cadence may run before it is a line
 * @param timerMaxDebtMillis how far behind real time the cadence balance may fall: bounds the burst a stall forgives
 * @param arrivalTolerance blocks between the confirmed teleport destination and the first position sent after it
 * @param speedUncertainty slack on the horizontal bound, in blocks per tick
 * @param flyUncertainty slack on the vertical bound, in blocks per tick
 * @param reachUncertainty slack on the granted reach, in blocks
 */
public record IntegrityThresholds(double timerViolationMillis, double timerMaxDebtMillis,
                                  double arrivalTolerance, double speedUncertainty,
                                  double flyUncertainty, double reachUncertainty) {

    public static final double DEFAULT_TIMER_VIOLATION_MILLIS = 300.0;
    public static final double DEFAULT_TIMER_MAX_DEBT_MILLIS = 3_000.0;
    public static final double DEFAULT_ARRIVAL_TOLERANCE = 0.5;
    public static final double DEFAULT_SPEED_UNCERTAINTY = 0.05;
    public static final double DEFAULT_FLY_UNCERTAINTY = 0.03;
    public static final double DEFAULT_REACH_UNCERTAINTY = 0.3;

    /** The values of {@code anticheat.yml}, as loaded. */
    public static IntegrityThresholds configured() {
        return new IntegrityThresholds(AnticheatConfig.timerViolationMillis, AnticheatConfig.timerMaxDebtMillis,
            AnticheatConfig.arrivalTolerance, AnticheatConfig.speedUncertainty,
            AnticheatConfig.flyUncertainty, AnticheatConfig.reachUncertainty);
    }
}
