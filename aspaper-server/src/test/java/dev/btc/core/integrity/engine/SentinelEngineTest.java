package dev.btc.core.integrity.engine;

import dev.btc.core.api.integrity.IntegrityAPI.CheckGroup;
import dev.btc.core.api.integrity.IntegrityAPI.CheckId;
import dev.btc.core.api.integrity.IntegrityAPI.ClientPlatform;
import dev.btc.core.api.integrity.IntegrityAPI.CustomMechanic;
import dev.btc.core.api.integrity.IntegrityAPI.ExemptionReason;
import dev.btc.core.api.integrity.IntegrityAPI.MechanicType;
import dev.btc.core.api.integrity.IntegrityAPI.ExemptionScope;
import dev.btc.core.api.integrity.IntegrityAPI.TeleportKind;
import dev.btc.core.api.integrity.IntegrityAPI.ViolationEvent;
import dev.btc.core.integrity.CheckRegistry;
import dev.btc.core.integrity.ExemptionRegistry;
import dev.btc.core.integrity.PlatformRegistry;
import dev.btc.core.integrity.SentinelHooks;
import dev.btc.core.integrity.engine.ReachCheck.Box;
import dev.btc.core.integrity.engine.ReachCheck.ReachContext;
import dev.btc.core.security.exploit.DeterministicChecks;
import dev.btc.core.security.exploit.InteractBurst;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The stage-1 engine driven through the seam, with a recorder where the server would be.
 *
 * <p>What is pinned: a teleport the fork armed is never a violation; the positions in flight during
 * it are ignored rather than judged; an arrival elsewhere is; an exemption on the group silences the
 * violation; and — the property that makes it safe to deploy — no level the engine can reach ever
 * produces a response, because the checks are registered as observing.
 */
class SentinelEngineTest {

    private static final UUID PLAYER = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private final CheckRegistry checks = new CheckRegistry();
    private final ExemptionRegistry exemptions = new ExemptionRegistry();
    private final Recorder server = new Recorder();
    private final Plugin owner = Mockito.mock(Plugin.class);
    private AutoCloseable installation;

    @BeforeEach
    void install() {
        Mockito.when(owner.getName()).thenReturn("test");
        installation = SentinelEngine.install(owner, checks, exemptions, server);
    }

    @AfterEach
    void uninstall() throws Exception {
        installation.close();
        assertFalse(SentinelHooks.observing(), "closing the installation must leave the seam empty");
        assertTrue(checks.registered().isEmpty(), "closing the installation must remove its checks");
    }

    @Test
    void anExpectedTeleportConfirmedAndReachedIsNotAViolation() {
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, true);
        SentinelHooks.teleportExpected(PLAYER, 100.5, 70, -20.5);
        // The client keeps talking about the old place until it confirms.
        SentinelHooks.move(PLAYER, 0.3, 64, 0.1, 0f, 0f, true, true, true);
        SentinelHooks.move(PLAYER, 0.6, 64, 0.2, 0f, 0f, true, true, true);
        SentinelHooks.teleportAcknowledged(PLAYER);
        SentinelHooks.move(PLAYER, 100.5, 70, -20.5, 0f, 0f, false, true, true);

        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);
    }

    @Test
    void aCorrectionKeepsTheClientsMomentumSoTheTickAfterTheArrivalIsNotJudged() {
        // Bench 16/09: vanilla set-backs (Relative.DELTA) keep the client's velocity. Judging the
        // tick after the arrival against a zero momentum journalled 5 117 honest "fly" lines in 10 min.
        server.movement = Optional.of(MovementContext.airborne());
        SentinelHooks.move(PLAYER, 0, 70, 0, 0f, 0f, false, true, false);
        SentinelHooks.teleportExpected(PLAYER, 0, 70.753, 0);
        SentinelHooks.teleportAcknowledged(PLAYER);
        SentinelHooks.move(PLAYER, 0, 70.753, 0, 0f, 0f, false, true, false);
        sleepOneTick();
        // Mid-jump with the momentum the client kept: neither its horizontal step nor its hover
        // can be bounded from a reference.
        SentinelHooks.move(PLAYER, 0.5, 70.753, 0, 0f, 0f, false, true, false);
        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);

        // The next tick has a known momentum again: a hover in the air is judged.
        sleepOneTick();
        SentinelHooks.move(PLAYER, 1.0, 70.753, 0, 0f, 0f, false, true, false);
        assertEquals(1, server.violations.size(), () -> server.violations.toString());
        assertEquals(SentinelEngine.FLY, server.violations.get(0).check());
    }

    @Test
    void supportIsAlsoLookedForWhereTheClientResolvedItsFall() {
        // Vanilla resolves the vertical axis first, at the horizontal position the tick started from
        // (Direction#axisStepOrder), then slides: stepping off an edge, the client lands on the block
        // it is leaving and ends the tick beside it, claiming ground. Bench 24/09/2026: 56 honest fall
        // lines, every one on a block edge.
        server.movement = Optional.of(MovementContext.grounded());
        SentinelHooks.move(PLAYER, 3.38, 62, 4.70, 0f, 0f, true, true, false);
        sleepOneTick();
        SentinelHooks.move(PLAYER, 3.43, 62, 4.75, 0f, 0f, true, true, false);

        assertArrayEquals(new double[] {3.38, 4.70, 3.38, 62, 4.70}, server.probes.get(0), 1e-9,
            "a reference position has no other column to offer");
        assertArrayEquals(new double[] {3.38, 4.70, 3.43, 62, 4.75}, server.probes.get(1), 1e-9,
            "the column of the last position is probed with the claimed one");
    }

    @Test
    void anIntrusionTheServerSetsBackOnTheSamePacketIsNotJournalled() {
        // Bench 16/09: at every join the client fell a gravity tick into ground it had not received
        // (110.000 -> 109.922); vanilla refused the step (CLIPPED_INTO_BLOCK) and set it back.
        server.movement = Optional.of(MovementContext.grounded());
        SentinelHooks.move(PLAYER, 0, 110, 0, 0f, 0f, false, true, false);
        server.movement = Optional.of(MovementContext.grounded().withInsideSolid(true));
        SentinelHooks.move(PLAYER, 0, 109.922, 0, 0f, 0f, false, true, false);
        SentinelHooks.teleportExpected(PLAYER, 0, 110, 0);
        SentinelHooks.teleportAcknowledged(PLAYER);
        server.movement = Optional.of(MovementContext.grounded());
        SentinelHooks.move(PLAYER, 0, 110, 0, 0f, 0f, true, true, false);

        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);
    }

    @Test
    void anIntrusionTheServerAcceptsIsJournalledWithTheNextPacket() {
        server.movement = Optional.of(MovementContext.grounded());
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        server.movement = Optional.of(MovementContext.grounded().withInsideSolid(true));
        SentinelHooks.move(PLAYER, 0.1, 64, 0, 0f, 0f, true, true, false);
        assertTrue(server.violations.isEmpty(), "held until the server has handled the step");

        SentinelHooks.move(PLAYER, 0.1, 64, 0, 0f, 0f, true, false, true);
        assertEquals(1, server.violations.size(), () -> server.violations.toString());
        assertEquals(SentinelEngine.PHASE, server.violations.get(0).check());
    }

    @Test
    void packetsInFlightDuringATeleportAreNeitherJudgedNorCounted() {
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, true);
        SentinelHooks.teleportExpected(PLAYER, 100, 70, 100);
        // A client that lags through a world change flushes everything at once when it catches up.
        // Charged to the cadence, that flush would be a Timer violation on every honest teleport.
        for (int packet = 0; packet < 100; packet++) {
            SentinelHooks.move(PLAYER, packet * 0.1, 64, 0, 0f, 0f, true, true, true);
        }
        SentinelHooks.teleportAcknowledged(PLAYER);
        SentinelHooks.move(PLAYER, 100, 70, 100, 0f, 0f, false, true, true);

        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);
    }

    @Test
    void aDeclaredTeleportAddsItsKindToTheVerboseAndNothingElse() {
        server.declared = Optional.of(TeleportKind.MOB_ABILITY);
        SentinelHooks.teleportExpected(PLAYER, 10, 65, 10);
        SentinelHooks.teleportAcknowledged(PLAYER);
        SentinelHooks.move(PLAYER, 10, 65, 10, 0f, 0f, false, true, true);

        assertTrue(server.violations.isEmpty());
        assertEquals(1, server.verbose.size());
        assertTrue(server.verbose.get(0).contains("MOB_ABILITY"), server.verbose.get(0));
    }

    @Test
    void arrivingSomewhereElseThanTheConfirmedDestinationIsAViolation() {
        SentinelHooks.teleportExpected(PLAYER, 10, 65, 10);
        SentinelHooks.teleportAcknowledged(PLAYER);
        SentinelHooks.move(PLAYER, 14, 65, 10, 0f, 0f, false, true, true);

        assertEquals(1, server.violations.size());
        ViolationEvent violation = server.violations.get(0);
        assertEquals(SentinelEngine.TELEPORT_ARRIVAL, violation.check());
        assertEquals(PLAYER, violation.playerId());
        assertTrue(violation.verboseDetail().contains("4.00 blocks"), violation.verboseDetail());
        assertEquals(1, server.journal.size(), "a violation is journalled");
        // The event carries the level at the instant of the violation; the registry has already
        // started decaying it by the time the assertion reads it.
        assertEquals(1.0, violation.violationLevel(), 1e-9);
    }

    @Test
    void aRotationOnlyPacketAfterTheAcknowledgementIsNotAnArrival() {
        SentinelHooks.teleportExpected(PLAYER, 10, 65, 10);
        SentinelHooks.teleportAcknowledged(PLAYER);
        // Rotation only: the position fields carry the server's current value, not a claim.
        SentinelHooks.move(PLAYER, 0, 64, 0, 90f, 0f, false, false, true);
        SentinelHooks.move(PLAYER, 10, 65, 10, 90f, 0f, false, true, true);

        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);
    }

    @Test
    void aPositionExemptionSilencesTheArrivalCheck() {
        exemptions.grant(owner, PLAYER,
            new ExemptionScope(CheckGroup.POSITION, ExemptionReason.SCRIPTED_TELEPORT), Duration.ofSeconds(5));
        SentinelHooks.teleportExpected(PLAYER, 10, 65, 10);
        SentinelHooks.teleportAcknowledged(PLAYER);
        SentinelHooks.move(PLAYER, 40, 65, 10, 0f, 0f, false, true, true);

        assertTrue(server.violations.isEmpty());
    }

    @Test
    void aBurstOfMovementPacketsIsATimerViolation() {
        // A hundred packets in a few microseconds: no honest client tick fits in there.
        for (int packet = 0; packet < 100; packet++) {
            SentinelHooks.move(PLAYER, packet * 0.1, 64, 0, 0f, 0f, true, true, false);
        }
        assertFalse(server.violations.isEmpty(), "a burst must be reported");
        assertTrue(server.violations.stream().allMatch(v -> v.check().equals(SentinelEngine.TIMER)));
        assertTrue(server.violations.get(0).verboseDetail().contains("ahead of real time"));
    }

    @Test
    void aMovementExemptionSilencesTheTimerButKeepsMeasuring() {
        exemptions.grant(owner, PLAYER,
            new ExemptionScope(CheckGroup.MOVEMENT, ExemptionReason.CINEMATIC), Duration.ofSeconds(5));
        for (int packet = 0; packet < 100; packet++) {
            SentinelHooks.move(PLAYER, packet * 0.1, 64, 0, 0f, 0f, true, true, false);
        }
        assertTrue(server.violations.isEmpty(), "exempted: no violation");
    }

    @Test
    void theObservingChecksNeverRespondWhateverTheLevel() {
        for (CheckId check : List.of(SentinelEngine.TIMER, SentinelEngine.TELEPORT_ARRIVAL)) {
            checks.addViolation(PLAYER, check, 1_000_000);
            assertEquals(CheckRegistry.Response.NONE, checks.responseFor(check, 1_000_000),
                check + " is registered to observe, never to act");
        }
    }

    @Test
    void forgettingAPlayerDropsTheirSession() {
        SentinelHooks.teleportExpected(PLAYER, 10, 65, 10);
        SentinelEngine.forgetSession(PLAYER, 1);
        // A fresh session has no pending teleport: this position is judged as ordinary movement.
        SentinelHooks.teleportAcknowledged(PLAYER);
        SentinelHooks.move(PLAYER, 99, 65, 99, 0f, 0f, false, true, true);

        assertTrue(server.violations.isEmpty(), "no stale expectation survives a forget");
    }

    // ------------------------------------------------------------------ envelope (3.2, 3.4)

    @Test
    void aVanillaWalkOnTheGroundProducesNothing() {
        server.movement = Optional.of(MovementContext.grounded());
        for (int tick = 0; tick < 20; tick++) {
            SentinelHooks.move(PLAYER, tick * 0.1, 64, 0, 0f, 0f, true, true, false);
            sleepOneTick();
        }
        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);
    }

    @Test
    void anEnvelopeDivergenceIsJournalledWithTheSessionOrigin() {
        server.movement = Optional.of(MovementContext.grounded().withPlatform(ClientPlatform.BEDROCK));
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        sleepOneTick();
        // Standing still: from here the momentum is known — zero — and the next step is judged.
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        sleepOneTick();
        SentinelHooks.move(PLAYER, 4, 64, 0, 0f, 0f, true, true, false);

        assertEquals(1, server.violations.size(), () -> server.violations.toString());
        ViolationEvent violation = server.violations.get(0);
        assertEquals(SentinelEngine.SPEED, violation.check());
        assertTrue(violation.verboseDetail().startsWith("[origin BEDROCK]"), violation.verboseDetail());
        assertEquals(1, server.journal.size());
        assertTrue(server.journal.get(0).contains("[origin BEDROCK]"), server.journal.get(0));
    }

    @Test
    void aMovementExemptionSilencesTheEnvelopeButTheReferenceKeepsMoving() {
        server.movement = Optional.of(MovementContext.grounded());
        exemptions.grant(owner, PLAYER,
            new ExemptionScope(CheckGroup.MOVEMENT, ExemptionReason.CINEMATIC), Duration.ofSeconds(5));
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        sleepOneTick();
        SentinelHooks.move(PLAYER, 40, 64, 0, 0f, 0f, true, true, false);
        assertTrue(server.violations.isEmpty(), "exempted: no violation");

        // The exemption ends; the next honest step is judged from where the player actually is.
        exemptions.clearOwner(owner);
        sleepOneTick();
        SentinelHooks.move(PLAYER, 40.2, 64, 0, 0f, 0f, true, true, false);
        assertTrue(server.violations.isEmpty(), () -> "the reference moved under the exemption: " + server.violations);
    }

    @Test
    void aVelocityTheServerSentIsFoldedIntoThePrediction() {
        server.movement = Optional.of(MovementContext.grounded());
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        sleepOneTick();
        SentinelEngine.serverVelocity(PLAYER, 1.0, 0.5, 0);
        SentinelHooks.move(PLAYER, 1.0, 64.5, 0, 0f, 0f, false, true, false);
        assertTrue(server.violations.isEmpty(), () -> "knockback is expected, not flagged: " + server.violations);
    }

    @Test
    void aLateDeclarationDoesNotRewriteTheVerdictAlreadyGiven() {
        // 9.1, "déclaration tardive": the launch is declared after the packet it explains arrived.
        // The packet was judged against what was known; the declaration covers the next one only.
        server.movement = Optional.of(MovementContext.airborne());
        SentinelHooks.move(PLAYER, 0, 70, 0, 0f, 0f, false, true, false);
        sleepOneTick();
        // One falling tick from the reference makes the momentum known: dy -0.08, no horizontal.
        SentinelHooks.move(PLAYER, 0, 69.92, 0, 0f, 0f, false, true, false);
        sleepOneTick();
        SentinelHooks.move(PLAYER, 1.2, 69.7, 0, 0f, 0f, false, true, false);
        assertEquals(1, server.violations.size(), "judged before the declaration: a divergence");

        server.movement = Optional.of(MovementContext.airborne().withMechanics(List.of(
            new CustomMechanic(MechanicType.LAUNCH, Optional.of(new Vector(1.2, 0, 0))))));
        sleepOneTick();
        SentinelHooks.move(PLAYER, 2.4, 69.4, 0, 0f, 0f, false, true, false);
        assertEquals(1, server.violations.size(), "declared in time for this one: nothing new");
    }

    @Test
    void withoutAContextTheNextPositionIsAReferenceNotAMove() {
        server.movement = Optional.empty();
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        sleepOneTick();
        server.movement = Optional.of(MovementContext.grounded());
        // First judged position after the gap: a reference. Only the one after is judged.
        SentinelHooks.move(PLAYER, 50, 64, 0, 0f, 0f, true, true, false);
        sleepOneTick();
        SentinelHooks.move(PLAYER, 50.1, 64, 0, 0f, 0f, true, true, false);
        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);
    }

    @Test
    void aRotationOnlyPacketDoesNotMoveTheReference() {
        server.movement = Optional.of(MovementContext.grounded());
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        sleepOneTick();
        // The handler defaults the position fields to the server's current value, which here is
        // wherever the mock says; the engine must not read them as a claim.
        SentinelHooks.move(PLAYER, 99, 64, 99, 90f, 0f, true, false, true);
        sleepOneTick();
        SentinelHooks.move(PLAYER, 0.1, 64, 0, 90f, 0f, true, true, true);
        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);
    }

    // ------------------------------------------------------------------ reach

    @Test
    void anAttackBeyondTheGrantedReachIsJournalledWithTheOrigin() {
        server.reach = Optional.of(new ReachContext(0, 0, 0, List.of(new Box(4, -0.5, -0.5, 5, 0.5, 0.5)),
            3.3, false, ClientPlatform.JAVA, -1));
        SentinelHooks.attack(PLAYER, 42);
        assertEquals(1, server.violations.size());
        assertEquals(SentinelEngine.REACH, server.violations.get(0).check());
        assertTrue(server.violations.get(0).verboseDetail().startsWith("[origin JAVA]"));
    }

    @Test
    void aCombatExemptionSilencesReach() {
        exemptions.grant(owner, PLAYER,
            new ExemptionScope(CheckGroup.COMBAT, ExemptionReason.CINEMATIC), Duration.ofSeconds(5));
        server.reach = Optional.of(new ReachContext(0, 0, 0, List.of(new Box(40, -0.5, -0.5, 41, 0.5, 0.5)),
            3.3, false, ClientPlatform.JAVA, -1));
        SentinelHooks.attack(PLAYER, 42);
        assertTrue(server.violations.isEmpty());
    }

    // ------------------------------------------------------------------ round trip (3.5)

    @Test
    void aMovingSessionIsPingedOncePerIntervalNotOncePerPacket() {
        for (int packet = 0; packet < 5; packet++) {
            SentinelHooks.move(PLAYER, packet * 0.1, 64, 0, 0f, 0f, true, true, false);
        }
        assertEquals(1, server.pings.size(), "five packets within the interval: one ping");
        assertTrue(server.pings.get(0) <= RoundTripMeter.FIRST_ID + 1_000_000
            && server.pings.get(0) >= RoundTripMeter.FIRST_ID, "an id from the engine's range");
    }

    @Test
    void theAnswerToOurPingIsTheRoundTripTheReachCheckCompensatesWith() {
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        int id = server.pings.get(0);
        server.reach = Optional.of(new ReachContext(0, 0, 0, List.of(new Box(1, -0.5, -0.5, 2, 0.5, 0.5)),
            3.3, false, ClientPlatform.JAVA, -1));

        SentinelHooks.attack(PLAYER, 42);
        assertEquals(-1L, server.roundTripsSeen.get(0), "before any answer, the reach check is told so");

        sleepOneTick();
        SentinelHooks.pong(PLAYER, id);
        SentinelHooks.attack(PLAYER, 42);
        long measured = server.roundTripsSeen.get(1);
        assertTrue(measured >= 50_000_000L, () -> "at least the tick slept: " + measured);

        SentinelHooks.pong(PLAYER, 12345);
        SentinelHooks.attack(PLAYER, 42);
        assertEquals(measured, server.roundTripsSeen.get(2), "an answer to a ping we did not send changes nothing");
    }

    // ------------------------------------------------------------------ Paper 26.3 build 191 (3.9)
    //
    // The seam of patch 0007 sits in ServerGamePacketListenerImpl#handleMovePlayer right after
    // ensureRunningOnSameThread, BEFORE containsInvalidValues, the
    // awaiting-teleport test and every Mth.wrapDegrees: the yaw the engine is handed is the raw float of
    // the packet, and the packets Paper goes on to ignore, refuse or kick for are all seen. What follows
    // pins what the engine makes of that, at the three points build 191 moved.

    @ParameterizedTest
    @ValueSource(floats = {0f, 179.9f, 180f, -180f, 181f, -181f, 360f, 540f, -721.5f, 36_000f, 1.0E10f, Float.MAX_VALUE,
        Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY})
    void theYawOfAPacketIsNotAnInputOfTheEnvelopeNorOfTheReach(float yaw) {
        // handlePlayerPositionChange wraps the yaw (Mth.wrapDegrees) only after the seam: the
        // engine meets wrapped and unwrapped angles alike, and neither may change a verdict.
        float pitch = yaw / 2;
        server.movement = Optional.of(MovementContext.grounded());
        server.reach = Optional.of(new ReachContext(0, 0, 0, List.of(new Box(4, -0.5, -0.5, 5, 0.5, 0.5)),
            3.3, false, ClientPlatform.JAVA, -1));

        SentinelHooks.move(PLAYER, 0, 64, 0, yaw, pitch, true, true, true);
        SentinelHooks.move(PLAYER, 0, 64, 0, yaw, pitch, true, true, true);
        // Rotation only: the position fields carry the server's value, whatever it is.
        SentinelHooks.move(PLAYER, 99, 64, 99, yaw, pitch, true, false, true);
        SentinelHooks.move(PLAYER, 4, 64, 0, yaw, pitch, true, true, true);
        SentinelHooks.attack(PLAYER, 42);

        assertEquals(List.of(SentinelEngine.SPEED, SentinelEngine.REACH),
            server.violations.stream().map(ViolationEvent::check).toList(), () -> "yaw " + yaw);
        assertTrue(server.violations.get(0).verboseDetail().contains("moved 4.000 blocks horizontally"),
            server.violations.get(0).verboseDetail());
    }

    @Test
    void steppingOffABlockEdgeAndClaimingGroundIsNotFallWhenTheColumnLeftStillHoldsTheFeet() {
        // Collision, build 191: Paper runs hasNewCollision only when the move collided or the box changed,
        // which decides what it sets back, never what the seam is handed - so support stays
        // the engine's own probe. Vanilla resolves the vertical axis in the column the tick started
        // from, so the client lands on the block it is leaving and ends the tick beside it.
        server.movementAt = BLOCK_EDGE_WORLD;
        SentinelHooks.move(PLAYER, 1.25, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 1.25, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 1.35, 64, 0, 0f, 0f, true, true, false);

        assertTrue(server.violations.isEmpty(), () -> "unexpected: " + server.violations);
    }

    @Test
    void claimingGroundBesideTheEdgeWithNothingUnderEitherColumnIsStillFall() {
        // The other half: the leniency above is the column the tick started from, not any column near.
        // A descent that is vanilla's own, so that fall is the only line there is.
        server.movementAt = BLOCK_EDGE_WORLD;
        SentinelHooks.move(PLAYER, 1.5, 64, 0, 0f, 0f, false, true, false);
        SentinelHooks.move(PLAYER, 1.5, 63.92, 0, 0f, 0f, false, true, false);
        SentinelHooks.move(PLAYER, 1.55, 63.7632, 0, 0f, 0f, true, true, false);

        assertEquals(List.of(SentinelEngine.FALL), server.violations.stream().map(ViolationEvent::check).toList(),
            () -> server.violations.toString());
    }

    @Test
    void aPositionRepeatedAfterItWasFlaggedIsNotFlaggedAgain() {
        // Paper kicks a second position in the same tick (receivedPositionThisTick), but the
        // seam is before that: the engine sees the repeat, and the step it already judged is not a new
        // one. One unexplained impulse is one line.
        server.movement = Optional.of(MovementContext.grounded());
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 4, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 4, 64, 0, 0f, 0f, true, true, false);

        assertEquals(List.of(SentinelEngine.SPEED), server.violations.stream().map(ViolationEvent::check).toList(),
            () -> server.violations.toString());
    }

    @Test
    void repeatedPositionsAreAStopSoNoMomentumSurvivesThem() {
        // A client that stopped has no momentum, however many packets say so: an engine that skipped
        // the unchanged positions would judge the restart against the speed from before the stop.
        server.movement = Optional.of(MovementContext.grounded()
            .withLimits(PlayerLimits.vanilla().withMovementSpeed(0.13)));
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 0.28, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 0.56, 64, 0, 0f, 0f, true, true, false);
        assertTrue(server.violations.isEmpty(), () -> "the run is honest: " + server.violations);

        SentinelHooks.move(PLAYER, 0.56, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 0.56, 64, 0, 0f, 0f, true, true, false);
        // 0.25 is inside the bound of a client that kept running (0.33) and outside a restart's (0.18).
        SentinelHooks.move(PLAYER, 0.81, 64, 0, 0f, 0f, true, true, false);

        assertEquals(List.of(SentinelEngine.SPEED), server.violations.stream().map(ViolationEvent::check).toList(),
            () -> server.violations.toString());
    }

    @Test
    void packetsPaperIgnoresWhileATeleportWaitsAreNotPingedEither() {
        // handleMovePlayer drops them (updateAwaitingTeleport) and so does the engine. A ping
        // sent into the stall would measure the stall, and the reach check would then compensate a hit
        // by the lag of a world change.
        SentinelHooks.teleportExpected(PLAYER, 100, 70, 100);
        for (int packet = 0; packet < 5; packet++) {
            SentinelHooks.move(PLAYER, packet * 0.1, 64, 0, 0f, 0f, true, true, true);
        }
        assertEquals(List.of(), server.pings);

        SentinelHooks.teleportAcknowledged(PLAYER);
        SentinelHooks.move(PLAYER, 100, 70, 100, 0f, 0f, false, true, true);
        assertEquals(1, server.pings.size(), "the first packet about the new place is the first ping");
    }

    /** One block spanning x 0..1 under y 64; a player box (half width 0.3) rests on it while it overlaps. */
    private static final Function<double[], Optional<MovementContext>> BLOCK_EDGE_WORLD = probe -> {
        boolean onBlock = isOnBlock(probe[0]) || isOnBlock(probe[2]);
        return Optional.of(onBlock ? MovementContext.grounded() : MovementContext.airborne());
    };

    private static boolean isOnBlock(double boxCentreX) {
        return boxCentreX > -0.3 && boxCentreX < 1.3;
    }

    @Test
    void allFourteenChecksAreRegisteredObserving() {
        for (CheckId check : List.of(SentinelEngine.TIMER, SentinelEngine.TELEPORT_ARRIVAL,
            SentinelEngine.SPEED, SentinelEngine.FLY, SentinelEngine.FALL, SentinelEngine.PHASE,
            SentinelEngine.REACH, InteractBurst.CHECK, DeterministicChecks.MULTI_TARGET,
            DeterministicChecks.SLOT_SWAP, DeterministicChecks.UNKNOWN_WINDOW, DeterministicChecks.CLOSED_WINDOW,
            DeterministicChecks.WALL_HIT, DeterministicChecks.TICK_END_FLOOD)) {
            checks.addViolation(PLAYER, check, 1_000_000);
            assertEquals(CheckRegistry.Response.NONE, checks.responseFor(check, 1_000_000),
                check + " is registered to observe, never to act");
        }
        assertEquals(14, checks.registered().size());
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    void aNonFinitePositionIsIgnoredAndTheReferenceStaysPut(double bad) {
        // The seam fires before vanilla's containsInvalidValues, so a NaN or infinite claim reaches the
        // engine. As a reference it would make every later step incomparable: the 4-block jump below
        // would pass unjudged.
        server.movement = Optional.of(MovementContext.grounded());
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 0, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, bad, 64, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 0, bad, 0, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 0, 64, bad, 0f, 0f, true, true, false);
        SentinelHooks.move(PLAYER, 4, 64, 0, 0f, 0f, true, true, false);

        assertTrue(server.probes.stream().flatMapToDouble(java.util.Arrays::stream).allMatch(Double::isFinite),
            "the world is never probed for a position that is not one");
        assertEquals(List.of(SentinelEngine.SPEED), server.violations.stream().map(ViolationEvent::check).toList(),
            () -> server.violations.toString());
    }

    /** One client tick of real time, so the timer check stays out of envelope tests. */
    private static void sleepOneTick() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Records what the engine would have told the server. */
    static final class Recorder implements ServerAdapter {
        ClientPlatform platform = ClientPlatform.JAVA;

        /**
         * When set, the platform of a session is read here, as {@code BukkitServerAdapter} reads it in production:
         * the contexts handed to the engine carry it, and {@link #platform} is ignored.
         */
        PlatformRegistry registry;
        String name = "Tester";
        final List<ViolationEvent> violations = new ArrayList<>();
        final List<String> journal = new ArrayList<>();
        final List<String> verbose = new ArrayList<>();
        Optional<TeleportKind> declared = Optional.empty();
        Optional<MovementContext> movement = Optional.empty();
        Optional<ReachContext> reach = Optional.empty();
        final List<Integer> pings = new ArrayList<>();
        final List<Long> roundTripsSeen = new ArrayList<>();

        @Override
        public Optional<String> playerName(UUID player) {
            return Optional.of(name);
        }

        @Override
        public Optional<TeleportKind> consumeDeclaredTeleport(UUID player, double x, double y, double z) {
            Optional<TeleportKind> kind = declared;
            declared = Optional.empty();
            return kind;
        }

        final List<double[]> probes = new ArrayList<>();

        /** When set, answers each probe from its coordinates instead of the fixed {@link #movement}. */
        Function<double[], Optional<MovementContext>> movementAt;

        @Override
        public Optional<MovementContext> movementContext(UUID player, double fromX, double fromZ,
                                                         double x, double y, double z) {
            double[] probe = {fromX, fromZ, x, y, z};
            probes.add(probe);
            Optional<MovementContext> read = movementAt != null ? movementAt.apply(probe) : movement;
            return registry == null ? read : read.map(context -> context.withPlatform(registry.platformOf(player)));
        }

        @Override
        public Optional<ReachContext> reachContext(UUID player, int targetEntityId, long roundTripNanos) {
            roundTripsSeen.add(roundTripNanos);
            return registry == null ? reach : reach.map(c -> new ReachContext(c.eyeX(), c.eyeY(), c.eyeZ(),
                c.targetBoxes(), c.maxReach(), c.targetIgnored(), registry.platformOf(player), c.roundTripMillis()));
        }

        /** The container the Recorder says the player has open; 0 is their own inventory. */
        int openContainer = 0;
        boolean exemptGameMode;
        /** Answers a line-of-sight probe from {from xyz, to xyz}; nothing is blocked by default. */
        java.util.function.Predicate<double[]> blocked = probe -> false;
        final List<double[]> rays = new ArrayList<>();

        @Override
        public int openContainerId(UUID player) {
            return openContainer;
        }

        long tickNanos = TimeUnit.MILLISECONDS.toNanos(50);

        @Override
        public long tickNanos() {
            return tickNanos;
        }

        @Override
        public boolean exemptGameMode(UUID player) {
            return exemptGameMode;
        }

        @Override
        public boolean blockedBetween(UUID player, double fromX, double fromY, double fromZ,
                                      double toX, double toY, double toZ) {
            double[] ray = {fromX, fromY, fromZ, toX, toY, toZ};
            rays.add(ray);
            return blocked.test(ray);
        }

        /** What the Recorder says the server saw on the ray of a wall hit. */
        String wallEvidence = "";
        final List<double[]> evidenceRays = new ArrayList<>();
        final List<Integer> evidenceTargets = new ArrayList<>();

        @Override
        public String describeWallHit(UUID player, int targetEntityId, double fromX, double fromY, double fromZ,
                                      double toX, double toY, double toZ) {
            evidenceRays.add(new double[] {fromX, fromY, fromZ, toX, toY, toZ});
            evidenceTargets.add(targetEntityId);
            return wallEvidence;
        }

        @Override
        public ClientPlatform platformOf(UUID player) {
            return registry == null ? platform : registry.platformOf(player);
        }

        @Override
        public void ping(UUID player, int id) {
            pings.add(id);
        }

        @Override
        public void journal(UUID player, String playerName, CheckId check, String detail) {
            journal.add(check + " " + detail);
        }

        @Override
        public void publish(UUID player, ViolationEvent event) {
            violations.add(event);
        }

        @Override
        public void verbose(String line) {
            verbose.add(line);
        }
    }
}
