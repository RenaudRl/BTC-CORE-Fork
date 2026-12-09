package dev.btc.core.integrity.engine;

import dev.btc.core.api.integrity.IntegrityAPI.CheckId;
import dev.btc.core.api.integrity.IntegrityAPI.ClientPlatform;
import dev.btc.core.config.AnticheatConfig;
import dev.btc.core.security.exploit.DeterministicChecks;
import dev.btc.core.security.exploit.InteractBurst;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What each check does for a Bedrock client: a margin on its own threshold, the same threshold with
 * the reason it stays, or a disabling with the reason it is off (design D5 ter).
 *
 * <p>The rule this class exists to keep: a platform is never exempted as a whole. Every check has
 * exactly one {@link Treatment}, decided for that check alone, and the engine asks for it per check.
 * A check registered without a treatment is a gap that {@code BedrockPolicyTest} fails on.
 *
 * <p>The platform is the one the caller read from {@code PlatformRegistry}, bound by the backend's
 * own Floodgate session: this class never derives it from a name, a prefix or a UUID. Only
 * {@link ClientPlatform#BEDROCK} receives a margin or a disabling; {@code JAVA} and {@code UNKNOWN}
 * are judged exactly as before.
 *
 * <p>The values are starting points, not measurements: {@code research/integrite-bedrock.md} (BTCVelocity
 * change bedrock-natif-et-veille-serveurs-2026-12) lists what the big bench must confirm.
 */
public final class BedrockPolicy {

    public static final String TIMER_KEY = "bedrock.timer.margin-millis";
    public static final String ARRIVAL_KEY = "bedrock.teleport-arrival.margin";
    public static final String SPEED_KEY = "bedrock.speed.margin";
    public static final String FLY_KEY = "bedrock.fly.margin";
    public static final String FALL_KEY = "bedrock.fall.extra-consecutive-ticks";
    public static final String REACH_KEY = "bedrock.reach.margin";
    public static final String INTERACT_BURST_KEY = "bedrock.interact-burst.margin";
    public static final String MULTI_TARGET_KEY = "bedrock.multi-target.margin";
    public static final String TICK_END_FLOOD_KEY = "bedrock.tick-end-flood.margin";
    public static final String PHASE_KEY = "bedrock.phase.disabled";

    /** Why {@code sentinel:phase} is off for Bedrock; also the comment of {@link #PHASE_KEY} in the file. */
    public static final List<String> PHASE_REASON = List.of(
        "Geyser corrects every Bedrock position against the Java collisions before Paper sees it (or cancels",
        "the packet with a rubber band), so an overlap left over measures Geyser's rounding and collision shapes,",
        "not the client's good faith: the check no longer tells a cheater from an honest player.",
        "Re-enable (false) once the bench shows a forced overlap is not corrected, or an honest line appears.");

    /** The checks with no threshold to widen, with why they stay as they are for Bedrock. */
    public static final Map<CheckId, String> UNCHANGED_REASONS = unchangedReasons();

    private static Map<CheckId, String> unchangedReasons() {
        final Map<CheckId, String> reasons = new LinkedHashMap<>();
        reasons.put(DeterministicChecks.SLOT_SWAP,
            "Geyser calls switchHeldSlot before any attack or item use of a transaction: Java's order is kept.");
        reasons.put(DeterministicChecks.UNKNOWN_WINDOW,
            "A container id the server never sent stays invented; redo when menus become forms (phase 2).");
        reasons.put(DeterministicChecks.CLOSED_WINDOW,
            "The 300 ms race excuse already covers Geyser's hop; redo when menus become forms (phase 2).");
        reasons.put(DeterministicChecks.WALL_HIT,
            "Server-side geometry, independent of the client; only the eye height when sneaking or swimming is unchecked.");
        // Not Map.copyOf: the order of the lines written in anticheat.yml stays the table's.
        return java.util.Collections.unmodifiableMap(reasons);
    }

    /** What a check does for a Bedrock client. */
    public sealed interface Treatment {

        /** The check's own threshold is widened by {@code value}, in the unit of that threshold. */
        record Margin(String configKey, double value) implements Treatment {
            public Margin {
                if (configKey == null || configKey.isBlank() || !Double.isFinite(value) || value < 0) {
                    throw new IllegalArgumentException("a margin names its key and is a finite, non-negative number");
                }
            }
        }

        /** No threshold to widen, or the table keeps it as it is; {@code reason} says why. */
        record Unchanged(String reason) implements Treatment {
            public Unchanged {
                requireReason(reason);
            }
        }

        /** The check does not judge Bedrock clients, for {@code reason}; this check only. */
        record Disabled(String configKey, String reason) implements Treatment {
            public Disabled {
                if (configKey == null || configKey.isBlank()) {
                    throw new IllegalArgumentException("a disabling names its key");
                }
                requireReason(reason);
            }
        }
    }

    private static void requireReason(final String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("a check left as it is or disabled for Bedrock carries its reason");
        }
    }

    private final Map<CheckId, Treatment> treatments;

    public BedrockPolicy(final Map<CheckId, Treatment> treatments) {
        this.treatments = Map.copyOf(treatments);
    }

    /** The treatments of {@code anticheat.yml}, as loaded. */
    public static BedrockPolicy configured() {
        final Map<CheckId, Treatment> treatments = new LinkedHashMap<>();
        treatments.put(SentinelEngine.TIMER, new Treatment.Margin(TIMER_KEY, AnticheatConfig.bedrockTimerMarginMillis));
        treatments.put(SentinelEngine.TELEPORT_ARRIVAL,
            new Treatment.Margin(ARRIVAL_KEY, AnticheatConfig.bedrockArrivalMargin));
        treatments.put(SentinelEngine.SPEED, new Treatment.Margin(SPEED_KEY, AnticheatConfig.bedrockSpeedMargin));
        treatments.put(SentinelEngine.FLY, new Treatment.Margin(FLY_KEY, AnticheatConfig.bedrockFlyMargin));
        treatments.put(SentinelEngine.FALL, new Treatment.Margin(FALL_KEY, AnticheatConfig.bedrockFallExtraTicks));
        treatments.put(SentinelEngine.PHASE, AnticheatConfig.bedrockPhaseDisabled
            ? new Treatment.Disabled(PHASE_KEY, String.join(" ", PHASE_REASON))
            : new Treatment.Unchanged("Re-enabled for Bedrock by " + PHASE_KEY + ": false."));
        treatments.put(SentinelEngine.REACH, new Treatment.Margin(REACH_KEY, AnticheatConfig.bedrockReachMargin));
        treatments.put(InteractBurst.CHECK,
            new Treatment.Margin(INTERACT_BURST_KEY, AnticheatConfig.bedrockInteractBurstMargin));
        treatments.put(DeterministicChecks.MULTI_TARGET,
            new Treatment.Margin(MULTI_TARGET_KEY, AnticheatConfig.bedrockMultiTargetMargin));
        treatments.put(DeterministicChecks.TICK_END_FLOOD,
            new Treatment.Margin(TICK_END_FLOOD_KEY, AnticheatConfig.bedrockTickEndFloodMargin));
        UNCHANGED_REASONS.forEach((check, reason) -> treatments.put(check, new Treatment.Unchanged(reason)));
        return new BedrockPolicy(treatments);
    }

    /** The checks this policy has a treatment for. */
    public Set<CheckId> checks() {
        return treatments.keySet();
    }

    public Optional<Treatment> treatmentOf(final CheckId check) {
        return Optional.ofNullable(treatments.get(check));
    }

    /**
     * What {@code check} adds to its own threshold for a client of {@code platform}: the configured
     * margin for Bedrock, {@code 0} for everyone else and for a check without a margin.
     */
    double margin(final CheckId check, final ClientPlatform platform) {
        return platform == ClientPlatform.BEDROCK ? configuredMargin(check) : 0;
    }

    /** The margin as configured, whatever the platform: what a structure shared by every session is sized for. */
    double configuredMargin(final CheckId check) {
        return treatments.get(check) instanceof Treatment.Margin margin ? margin.value() : 0;
    }

    /** Whether {@code check} does not judge a client of {@code platform}; true for Bedrock and a disabled check only. */
    boolean disabled(final CheckId check, final ClientPlatform platform) {
        return platform == ClientPlatform.BEDROCK && treatments.get(check) instanceof Treatment.Disabled;
    }
}
