package dev.btc.core.integrity.engine;

import dev.btc.core.api.integrity.IntegrityAPI.CheckId;
import dev.btc.core.api.integrity.IntegrityAPI.ClientPlatform;
import dev.btc.core.api.integrity.IntegrityAPI.ViolationEvent;
import dev.btc.core.integrity.CheckRegistry;
import dev.btc.core.integrity.ExemptionRegistry;
import dev.btc.core.integrity.PlatformRegistry;
import dev.btc.core.integrity.SentinelHooks;
import dev.btc.core.integrity.engine.BedrockPolicy.Treatment;
import dev.btc.core.integrity.engine.ReachCheck.Box;
import dev.btc.core.integrity.engine.ReachCheck.ReachContext;
import dev.btc.core.integrity.engine.SentinelEngineTest.Recorder;
import dev.btc.core.security.exploit.DeterministicChecks;
import dev.btc.core.security.exploit.InteractBurst;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Bedrock treatments applied by the engine: a session the {@link PlatformRegistry} says is Bedrock gets
 * its check's margin, everyone else is judged as before, and no check goes quiet for a platform as a whole.
 *
 * <p>The platform is read from the registry, the way the server adapter reads it, and nowhere else: the
 * names below are there to show they change nothing.
 */
class BedrockEngineTest {

    private static final String FLOODGATE = "floodgate";
    private static final UUID JAVA = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID BEDROCK = UUID.fromString("00000000-0000-0000-0009-0123456789ab");

    @TempDir
    Path dir;

    private final CheckRegistry checks = new CheckRegistry();
    private final Recorder server = new Recorder();
    private final PlatformRegistry registry = new PlatformRegistry();
    private final Plugin owner = Mockito.mock(Plugin.class);
    private final AtomicLong clock = new AtomicLong(1_000);
    private AutoCloseable installation;

    @BeforeEach
    void install() throws IOException {
        FreshAnticheatConfig.load(dir);
        server.registry = registry;
        installWith(BedrockPolicy.configured(), new InteractBurst.Settings(InteractBurst.Mode.OBSERVE, 60_000, 5),
            DeterministicChecks.Settings.configured());
    }

    private void installWith(BedrockPolicy policy, InteractBurst.Settings burst, DeterministicChecks.Settings deterministic) {
        Mockito.when(owner.getName()).thenReturn("test");
        installation = SentinelEngine.install(owner, checks, new ExemptionRegistry(), server, burst, deterministic,
            clock::get, IntegrityThresholds.configured(), policy);
    }

    private void reinstallWith(BedrockPolicy policy, InteractBurst.Settings burst, DeterministicChecks.Settings deterministic)
        throws Exception {
        installation.close();
        installWith(policy, burst, deterministic);
    }

    @AfterEach
    void uninstall() throws Exception {
        installation.close();
        FreshAnticheatConfig.load(dir);
    }

    // ------------------------------------------------------------------ helpers

    private void bind(UUID player, ClientPlatform platform) {
        registry.bind(player, platform, FLOODGATE);
    }

    private static BedrockPolicy withMargin(CheckId check, String key, double margin) {
        BedrockPolicy base = BedrockPolicy.configured();
        Map<CheckId, Treatment> treatments = new LinkedHashMap<>();
        base.checks().forEach(known -> treatments.put(known, base.treatmentOf(known).orElseThrow()));
        treatments.put(check, new Treatment.Margin(key, margin));
        return new BedrockPolicy(treatments);
    }

    private List<CheckId> fired(UUID player) {
        return server.violations.stream().filter(v -> v.playerId().equals(player)).map(ViolationEvent::check).toList();
    }

    private static long count(List<CheckId> fired, CheckId check) {
        return fired.stream().filter(check::equals).count();
    }

    private static void move(UUID player, double x, double y, double z, boolean onGround) {
        SentinelHooks.move(player, x, y, z, 0f, 0f, onGround, true, false);
    }

    /** One client tick of real time: the timer reads System.nanoTime, so a test that is not about it waits. */
    private static void tick() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** A burst of movement packets with no time between them: ahead of real time by 50 ms a packet. */
    private void burstOfPackets(UUID player, int packets) {
        server.movement = Optional.empty();
        for (int packet = 0; packet < packets; packet++) {
            move(player, packet * 0.01, 64, 0, true);
        }
    }

    /** Stands still twice, so that the momentum is known, then moves {@code dx} on the ground. */
    private void walk(UUID player, double dx) {
        server.movement = Optional.of(MovementContext.grounded());
        move(player, 0, 64, 0, true);
        tick();
        move(player, 0, 64, 0, true);
        tick();
        move(player, dx, 64, 0, true);
    }

    /** Hangs in the air twice, then rises {@code dy}. */
    private void rise(UUID player, double dy) {
        server.movement = Optional.of(MovementContext.airborne());
        move(player, 0, 70, 0, false);
        tick();
        move(player, 0, 70, 0, false);
        tick();
        move(player, 0, 70 + dy, 0, false);
    }

    /** Claims ground over nothing for {@code ticks} packets in a row after the reference one. */
    private void claimGroundOverNothing(UUID player, int ticks) {
        server.movement = Optional.of(MovementContext.airborne());
        move(player, 0, 70, 0, true);
        for (int packet = 0; packet < ticks; packet++) {
            tick();
            move(player, 0, 70, 0, true);
        }
    }

    private static void interact(UUID player, int times) {
        for (int i = 0; i < times; i++) {
            SentinelHooks.interactEntity(player, 17, 0.1, 0.2, 0.3, false);
        }
    }

    private void arriveAt(UUID player, double x) {
        SentinelHooks.teleportExpected(player, 10, 65, 10);
        SentinelHooks.teleportAcknowledged(player);
        move(player, x, 65, 10, false);
    }

    private void attackFrom(UUID player, double distance) {
        server.reach = Optional.of(new ReachContext(0, 0, 0, List.of(new Box(distance, -0.5, -0.5, distance + 1, 0.5, 0.5)),
            3.3, false, ClientPlatform.UNKNOWN, -1));
        SentinelHooks.attack(player, 17);
    }

    // ------------------------------------------------------------------ a Bedrock session gets its margin

    @Test
    void aBedrockSessionIsAllowedTheTimerMarginAndAJavaSessionIsNot() {
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        // Nine packets at once are ahead of real time by about 400 ms: over 300, under 500.
        burstOfPackets(JAVA, 9);
        burstOfPackets(BEDROCK, 9);

        assertEquals(List.of(SentinelEngine.TIMER), fired(JAVA), () -> server.violations.toString());
        assertEquals(List.of(), fired(BEDROCK), () -> server.violations.toString());
    }

    @Test
    void theTimerMarginIsAMarginNotAnExemption() {
        bind(BEDROCK, ClientPlatform.BEDROCK);

        burstOfPackets(BEDROCK, 100);

        assertTrue(count(fired(BEDROCK), SentinelEngine.TIMER) > 0, "a Bedrock client running twice as fast is reported");
    }

    @Test
    void aBedrockSessionIsAllowedTheSpeedMarginAndAJavaSessionIsNot() {
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        // From standing still the bound is 0.1 a tick: 0.15 with the Java slack, 0.25 with the Bedrock one.
        walk(JAVA, 0.2);
        walk(BEDROCK, 0.2);
        assertEquals(List.of(SentinelEngine.SPEED), fired(JAVA), () -> server.violations.toString());
        assertEquals(List.of(), fired(BEDROCK), () -> server.violations.toString());

        UUID farther = UUID.randomUUID();
        bind(farther, ClientPlatform.BEDROCK);
        walk(farther, 0.4);
        assertEquals(List.of(SentinelEngine.SPEED), fired(farther), "beyond the margin it is a line again");
    }

    @Test
    void aBedrockSessionIsAllowedTheFlyMarginAndAJavaSessionIsNot() {
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        // In the air from rest the bound is -0.078: a rise of 0.01 is over it with 0.03 of slack, under it with 0.10.
        rise(JAVA, 0.01);
        rise(BEDROCK, 0.01);
        assertEquals(List.of(SentinelEngine.FLY), fired(JAVA), () -> server.violations.toString());
        assertEquals(List.of(), fired(BEDROCK), () -> server.violations.toString());

        UUID higher = UUID.randomUUID();
        bind(higher, ClientPlatform.BEDROCK);
        rise(higher, 0.05);
        assertEquals(List.of(SentinelEngine.FLY), fired(higher), "beyond the margin it is a line again");
    }

    @Test
    void aBedrockSessionIsJournalledForFallFromTheThirdTickOfDisagreementOnly() {
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        claimGroundOverNothing(JAVA, 3);
        claimGroundOverNothing(BEDROCK, 2);
        assertEquals(3, count(fired(JAVA), SentinelEngine.FALL), "Java: a line every tick it disagrees");
        assertEquals(0, count(fired(BEDROCK), SentinelEngine.FALL), "Bedrock: two ticks are a collision-shape mismatch");

        UUID third = UUID.randomUUID();
        bind(third, ClientPlatform.BEDROCK);
        claimGroundOverNothing(third, 3);
        assertEquals(1, count(fired(third), SentinelEngine.FALL), "the third tick in a row is a line");
    }

    @Test
    void aDisagreementThatStopsStartsTheFallRunOver() {
        bind(BEDROCK, ClientPlatform.BEDROCK);

        claimGroundOverNothing(BEDROCK, 2);
        server.movement = Optional.of(MovementContext.grounded());
        tick();
        move(BEDROCK, 0, 70, 0, true);
        server.movement = Optional.of(MovementContext.airborne());
        tick();
        move(BEDROCK, 0, 70, 0, true);
        tick();
        move(BEDROCK, 0, 70, 0, true);

        assertEquals(0, count(fired(BEDROCK), SentinelEngine.FALL), () -> server.violations.toString());
    }

    @Test
    void phaseDoesNotJudgeBedrockAndStillJudgesJava() {
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        for (UUID player : List.of(JAVA, BEDROCK)) {
            server.movement = Optional.of(MovementContext.grounded());
            move(player, 0, 64, 0, true);
            server.movement = Optional.of(MovementContext.grounded().withInsideSolid(true));
            move(player, 0.1, 64, 0, true);
            // The server accepted the step: the held line is released with the next packet.
            SentinelHooks.move(player, 0.1, 64, 0, 0f, 0f, true, false, true);
        }

        assertEquals(List.of(SentinelEngine.PHASE), fired(JAVA), () -> server.violations.toString());
        assertEquals(List.of(), fired(BEDROCK), () -> server.violations.toString());
    }

    @Test
    void anArrivalMarginWidensTheToleranceForBedrockOnly() throws Exception {
        reinstallWith(withMargin(SentinelEngine.TELEPORT_ARRIVAL, BedrockPolicy.ARRIVAL_KEY, 0.5),
            new InteractBurst.Settings(InteractBurst.Mode.OBSERVE, 60_000, 5), DeterministicChecks.Settings.configured());
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        arriveAt(JAVA, 10.8);
        arriveAt(BEDROCK, 10.8);
        assertEquals(List.of(SentinelEngine.TELEPORT_ARRIVAL), fired(JAVA));
        assertEquals(List.of(), fired(BEDROCK));

        UUID farther = UUID.randomUUID();
        bind(farther, ClientPlatform.BEDROCK);
        arriveAt(farther, 11.2);
        assertEquals(List.of(SentinelEngine.TELEPORT_ARRIVAL), fired(farther), "beyond the margin it is a line again");
    }

    @Test
    void aReachMarginWidensTheBoundForBedrockOnly() throws Exception {
        reinstallWith(withMargin(SentinelEngine.REACH, BedrockPolicy.REACH_KEY, 0.2),
            new InteractBurst.Settings(InteractBurst.Mode.OBSERVE, 60_000, 5), DeterministicChecks.Settings.configured());
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        // Granted 3.3: 3.6 with the Java slack, 3.8 with the Bedrock one.
        attackFrom(JAVA, 3.65);
        attackFrom(BEDROCK, 3.65);
        assertEquals(List.of(SentinelEngine.REACH), fired(JAVA));
        assertEquals(List.of(), fired(BEDROCK));

        attackFrom(BEDROCK, 3.9);
        assertEquals(List.of(SentinelEngine.REACH), fired(BEDROCK), "beyond the margin it is a line again");
    }

    @Test
    void anInteractionMarginRaisesTheBurstThresholdForBedrockOnly() throws Exception {
        reinstallWith(withMargin(InteractBurst.CHECK, BedrockPolicy.INTERACT_BURST_KEY, 3),
            new InteractBurst.Settings(InteractBurst.Mode.OBSERVE, 60_000, 5), DeterministicChecks.Settings.configured());
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        interact(JAVA, 5);
        interact(BEDROCK, 5);
        assertEquals(List.of(InteractBurst.CHECK), fired(JAVA));
        assertEquals(List.of(), fired(BEDROCK));

        interact(BEDROCK, 3);
        assertEquals(List.of(InteractBurst.CHECK), fired(BEDROCK), "the eighth interaction is the burst");
        assertTrue(server.violations.get(1).verboseDetail().contains("threshold=8"), server.violations.get(1).verboseDetail());
    }

    @Test
    void aSessionBoundAsBedrockAfterItsFirstPacketsStillGetsTheMargin() throws Exception {
        reinstallWith(withMargin(InteractBurst.CHECK, BedrockPolicy.INTERACT_BURST_KEY, 3),
            new InteractBurst.Settings(InteractBurst.Mode.OBSERVE, 60_000, 5), DeterministicChecks.Settings.configured());

        interact(BEDROCK, 2);
        bind(BEDROCK, ClientPlatform.BEDROCK);
        interact(BEDROCK, 7);
        assertEquals(List.of(), fired(BEDROCK), "seven since the binding is under the widened threshold of eight");

        interact(BEDROCK, 1);
        assertEquals(List.of(InteractBurst.CHECK), fired(BEDROCK));
    }

    @Test
    void aTargetsMarginAllowsBedrockOneMoreTargetPerClientTick() throws Exception {
        reinstallWith(withMargin(DeterministicChecks.MULTI_TARGET, BedrockPolicy.MULTI_TARGET_KEY, 1),
            new InteractBurst.Settings(InteractBurst.Mode.OBSERVE, 60_000, 5), DeterministicChecks.Settings.configured());
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        for (UUID player : List.of(JAVA, BEDROCK)) {
            move(player, 0, 64, 0, true);
            SentinelEngine.clientTickEnd(player);
            SentinelHooks.attack(player, 17);
            SentinelHooks.attack(player, 18);
        }
        assertEquals(List.of(DeterministicChecks.MULTI_TARGET), fired(JAVA));
        assertEquals(List.of(), fired(BEDROCK));

        SentinelHooks.attack(BEDROCK, 19);
        assertEquals(List.of(DeterministicChecks.MULTI_TARGET), fired(BEDROCK), "a third target is a line again");
    }

    @Test
    void aTickEndMarginRaisesTheBurstForBedrockOnly() throws Exception {
        DeterministicChecks.Settings flood = new DeterministicChecks.Settings(InteractBurst.Mode.OFF, 1,
            InteractBurst.Mode.OFF, InteractBurst.Mode.OFF, InteractBurst.Mode.OFF, InteractBurst.Mode.OFF, 100, 1_000,
            InteractBurst.Mode.OBSERVE, 3);
        reinstallWith(withMargin(DeterministicChecks.TICK_END_FLOOD, BedrockPolicy.TICK_END_FLOOD_KEY, 2),
            new InteractBurst.Settings(InteractBurst.Mode.OFF, 60_000, 5), flood);
        bind(JAVA, ClientPlatform.JAVA);
        bind(BEDROCK, ClientPlatform.BEDROCK);

        for (UUID player : List.of(JAVA, BEDROCK)) {
            move(player, 0, 64, 0, true);
            for (int end = 0; end < 4; end++) {
                SentinelEngine.clientTickEnd(player);
            }
        }
        assertEquals(List.of(DeterministicChecks.TICK_END_FLOOD), fired(JAVA), "the fourth tick end passes a burst of three");
        assertEquals(List.of(), fired(BEDROCK), "a burst of five absorbs four");

        SentinelEngine.clientTickEnd(BEDROCK);
        SentinelEngine.clientTickEnd(BEDROCK);
        assertEquals(List.of(DeterministicChecks.TICK_END_FLOOD), fired(BEDROCK), "the sixth passes it");
    }

    // ------------------------------------------------------------------ the platform is the registry's word

    @Test
    void aJavaClientWithABedrockLookingNameAndUuidIsJudgedAsJava() {
        server.name = ".Steve";
        UUID lookalike = UUID.fromString("00000000-0000-0000-0009-00000000beef");
        UUID unbound = UUID.fromString("00000000-0000-0000-0009-00000000cafe");
        bind(lookalike, ClientPlatform.JAVA);

        for (UUID player : List.of(lookalike, unbound)) {
            burstOfPackets(player, 9);
            walk(player, 0.2);
        }

        for (UUID player : List.of(lookalike, unbound)) {
            assertEquals(List.of(SentinelEngine.TIMER, SentinelEngine.SPEED), fired(player),
                "Java thresholds, whatever its name or UUID looks like: " + server.violations);
        }
        assertTrue(server.journal.stream().noneMatch(line -> line.contains("[origin BEDROCK]")), server.journal.toString());
    }

    @Test
    void aBedrockSessionGetsItsMarginWhateverItsNameLooksLike() {
        server.name = "Steve";
        bind(BEDROCK, ClientPlatform.BEDROCK);

        burstOfPackets(BEDROCK, 9);
        walk(BEDROCK, 0.2);

        assertEquals(List.of(), fired(BEDROCK), () -> server.violations.toString());
    }

    // ------------------------------------------------------------------ no platform is exempted as a whole

    @Test
    void aBedrockSessionIsStillJudgedByEveryCheckThatIsNotDisabledForIt() throws Exception {
        Map<CheckId, Runnable> grossViolations = new LinkedHashMap<>();
        grossViolations.put(SentinelEngine.TIMER, () -> burstOfPackets(BEDROCK, 100));
        grossViolations.put(SentinelEngine.SPEED, () -> walk(BEDROCK, 4));
        grossViolations.put(SentinelEngine.FLY, () -> rise(BEDROCK, 1));
        grossViolations.put(SentinelEngine.FALL, () -> claimGroundOverNothing(BEDROCK, 3));
        grossViolations.put(SentinelEngine.TELEPORT_ARRIVAL, () -> arriveAt(BEDROCK, 40));
        grossViolations.put(SentinelEngine.REACH, () -> attackFrom(BEDROCK, 9));
        grossViolations.put(InteractBurst.CHECK, () -> interact(BEDROCK, 200));
        grossViolations.put(DeterministicChecks.MULTI_TARGET, () -> {
            move(BEDROCK, 0, 64, 0, true);
            SentinelEngine.clientTickEnd(BEDROCK);
            for (int target = 1; target <= 5; target++) {
                SentinelHooks.attack(BEDROCK, target);
            }
        });
        grossViolations.put(DeterministicChecks.TICK_END_FLOOD, () -> {
            move(BEDROCK, 0, 64, 0, true);
            for (int end = 0; end < 100; end++) {
                SentinelEngine.clientTickEnd(BEDROCK);
            }
        });
        bind(BEDROCK, ClientPlatform.BEDROCK);

        BedrockPolicy policy = BedrockPolicy.configured();
        for (Map.Entry<CheckId, Runnable> violation : grossViolations.entrySet()) {
            // A fresh engine per check: one session's earlier packets must not be what makes the next line.
            reinstallWith(policy, new InteractBurst.Settings(InteractBurst.Mode.OBSERVE, 60_000, 5),
                DeterministicChecks.Settings.configured());
            server.violations.clear();
            violation.getValue().run();
            assertTrue(fired(BEDROCK).contains(violation.getKey()),
                violation.getKey() + " is silent for Bedrock: " + server.violations);
        }
    }
}
