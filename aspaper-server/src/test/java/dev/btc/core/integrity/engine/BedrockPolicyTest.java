package dev.btc.core.integrity.engine;

import dev.btc.core.api.integrity.IntegrityAPI.CheckId;
import dev.btc.core.api.integrity.IntegrityAPI.ClientPlatform;
import dev.btc.core.api.integrity.IntegrityAPI.ExemptionScope;
import dev.btc.core.config.AnticheatConfig;
import dev.btc.core.integrity.CheckRegistry;
import dev.btc.core.integrity.ExemptionRegistry;
import dev.btc.core.integrity.engine.BedrockPolicy.Treatment;
import dev.btc.core.integrity.engine.SentinelEngineTest.Recorder;
import dev.btc.core.security.exploit.DeterministicChecks;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Design D5 ter, as a guard: every check the engine registers has a Bedrock margin or a written reason, and
 * no platform is ever exempted as a whole.
 */
class BedrockPolicyTest {

    @TempDir
    Path dir;

    private Path file;

    @BeforeEach
    void loadDefaults() throws IOException {
        file = FreshAnticheatConfig.load(dir);
    }

    @AfterEach
    void restoreDefaults() throws IOException {
        // AnticheatConfig is static: leave it as delivered for the tests that read it after this one.
        FreshAnticheatConfig.load(dir);
    }

    /** The checks registered but missing from {@code policy}, and the ones it names that nothing registered. */
    private static List<CheckId> unaccountedFor(Set<CheckId> registered, BedrockPolicy policy) {
        List<CheckId> gaps = new ArrayList<>();
        registered.stream().filter(check -> policy.treatmentOf(check).isEmpty()).forEach(gaps::add);
        policy.checks().stream().filter(check -> !registered.contains(check)).forEach(gaps::add);
        return gaps;
    }

    private static Set<CheckId> registeredByTheEngine() throws Exception {
        CheckRegistry checks = new CheckRegistry();
        Plugin owner = Mockito.mock(Plugin.class);
        Mockito.when(owner.getName()).thenReturn("test");
        try (AutoCloseable installation = SentinelEngine.install(owner, checks, new ExemptionRegistry(), new Recorder())) {
            return Set.copyOf(checks.registered());
        }
    }

    @Test
    void everyRegisteredCheckHasABedrockMarginOrADisablingWithItsReason() throws Exception {
        Set<CheckId> registered = registeredByTheEngine();
        BedrockPolicy policy = BedrockPolicy.configured();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file.toFile());
        String written = Files.readString(file);

        assertEquals(14, registered.size(), "the engine registers the 14 checks of the table: " + registered);
        assertEquals(List.of(), unaccountedFor(registered, policy));
        for (CheckId check : registered) {
            Treatment treatment = policy.treatmentOf(check).orElseThrow();
            switch (treatment) {
                case Treatment.Margin margin -> {
                    assertTrue(yaml.isSet(margin.configKey()), check + ": key " + margin.configKey() + " is in anticheat.yml");
                    assertEquals(margin.value(), yaml.getDouble(margin.configKey()), check + " carries the key's value");
                }
                case Treatment.Disabled disabled -> {
                    assertTrue(yaml.getBoolean(disabled.configKey()), check + ": " + disabled.configKey() + " is on");
                    assertTrue(written.contains("# " + BedrockPolicy.PHASE_REASON.get(0)),
                        check + ": the reason is the comment of its key");
                }
                case Treatment.Unchanged unchanged ->
                    assertTrue(written.contains(check + ": " + unchanged.reason()),
                        check + ": the reason is written in the bedrock section");
            }
        }
    }

    @Test
    void aCheckWithNeitherAMarginNorAReasonIsFound() throws Exception {
        Set<CheckId> registered = registeredByTheEngine();
        BedrockPolicy complete = BedrockPolicy.configured();
        Map<CheckId, Treatment> withoutSlotSwap = new LinkedHashMap<>();
        complete.checks().stream().filter(check -> !check.equals(DeterministicChecks.SLOT_SWAP))
            .forEach(check -> withoutSlotSwap.put(check, complete.treatmentOf(check).orElseThrow()));

        assertEquals(List.of(DeterministicChecks.SLOT_SWAP), unaccountedFor(registered, new BedrockPolicy(withoutSlotSwap)));
    }

    @Test
    void theDeliveredBedrockValuesAreTheStartingPointsOfTheTable() {
        BedrockPolicy policy = BedrockPolicy.configured();

        assertEquals(200.0, policy.margin(SentinelEngine.TIMER, ClientPlatform.BEDROCK));
        assertEquals(0.10, policy.margin(SentinelEngine.SPEED, ClientPlatform.BEDROCK), 1e-12);
        assertEquals(0.07, policy.margin(SentinelEngine.FLY, ClientPlatform.BEDROCK), 1e-12);
        assertEquals(2.0, policy.margin(SentinelEngine.FALL, ClientPlatform.BEDROCK));
        for (CheckId unchanged : List.of(SentinelEngine.TELEPORT_ARRIVAL, SentinelEngine.REACH,
            dev.btc.core.security.exploit.InteractBurst.CHECK, DeterministicChecks.MULTI_TARGET,
            DeterministicChecks.TICK_END_FLOOD)) {
            assertEquals(0.0, policy.margin(unchanged, ClientPlatform.BEDROCK), unchanged + " keeps its threshold");
        }
        assertTrue(policy.disabled(SentinelEngine.PHASE, ClientPlatform.BEDROCK));
    }

    @Test
    void aMarginOrADisablingIsForBedrockAndForNobodyElse() {
        BedrockPolicy policy = BedrockPolicy.configured();

        for (ClientPlatform other : List.of(ClientPlatform.JAVA, ClientPlatform.UNKNOWN)) {
            for (CheckId check : policy.checks()) {
                assertEquals(0.0, policy.margin(check, other), check + " for " + other);
                assertFalse(policy.disabled(check, other), check + " for " + other);
            }
        }
    }

    @Test
    void onlyPhaseIsDisabledAndABedrockSessionIsStillJudgedByTheOthers() {
        BedrockPolicy policy = BedrockPolicy.configured();

        List<CheckId> disabled = policy.checks().stream()
            .filter(check -> policy.disabled(check, ClientPlatform.BEDROCK)).toList();
        assertEquals(List.of(SentinelEngine.PHASE), disabled);
        assertTrue(disabled.size() < policy.checks().size(), "no policy disables every check for a platform");
    }

    @Test
    void phaseIsJudgedAgainForBedrockWhenTheOperatorReEnablesIt() throws IOException {
        FreshAnticheatConfig.load(dir, "bedrock:\n  phase:\n    disabled: false\n");

        BedrockPolicy policy = BedrockPolicy.configured();

        assertFalse(policy.disabled(SentinelEngine.PHASE, ClientPlatform.BEDROCK));
        assertTrue(policy.treatmentOf(SentinelEngine.PHASE).orElseThrow() instanceof Treatment.Unchanged);
    }

    @Test
    void aMarginCannotWidenSpeedOrReachBeyondMojangsHalfBlock() throws IOException {
        FreshAnticheatConfig.load(dir, """
            bedrock:
              speed:
                margin: 5
              reach:
                margin: 5
              timer:
                margin-millis: -10
            """);

        assertEquals(0.45, AnticheatConfig.bedrockSpeedMargin, 1e-12, "0.05 of the Java value + 0.45 = 0.5 in all");
        assertEquals(0.2, AnticheatConfig.bedrockReachMargin, 1e-12, "0.3 + 0.2 = 0.5 in all");
        assertEquals(0.0, AnticheatConfig.bedrockTimerMarginMillis, "a negative margin is no margin, not a tighter Bedrock");
    }

    @Test
    void noExemptionApiKnowsAPlatform() {
        // Exemptions are by group and reason (cinematic, scripted teleport...), never by platform.
        List<Class<?>> types = new ArrayList<>();
        for (RecordComponent component : ExemptionScope.class.getRecordComponents()) {
            types.add(component.getType());
        }
        for (Method method : ExemptionRegistry.class.getDeclaredMethods()) {
            if (Modifier.isPublic(method.getModifiers())) {
                types.addAll(Arrays.asList(method.getParameterTypes()));
                types.add(method.getReturnType());
            }
        }
        assertFalse(types.contains(ClientPlatform.class), "an exemption is never scoped to a platform");
    }
}
