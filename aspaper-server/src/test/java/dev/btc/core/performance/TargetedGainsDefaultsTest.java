package dev.btc.core.performance;

import dev.btc.core.config.BTCCoreConfig;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The targeted gains (tracking range, AI, crops, hoppers, pistons, network, culling, census) are opt-in until their
 * bench is green: off in the code, off in the shipped file, and written there.
 */
class TargetedGainsDefaultsTest {

    /** Each option, with the field the hooks read. */
    private static final Map<String, BooleanSupplier> OPT_IN = Map.ofEntries(
        Map.entry("performance.per-entity-tracking-range.enabled", () -> BTCCoreConfig.perEntityTrackingRangeEnabled),
        Map.entry("performance.ai-sensor-loops.enabled", () -> BTCCoreConfig.aiSensorLoopsEnabled),
        Map.entry("performance.simple-farm-checks.enabled", () -> BTCCoreConfig.simpleFarmChecksEnabled),
        Map.entry("performance.piston-shape-cache.enabled", () -> BTCCoreConfig.pistonShapeCacheEnabled),
        Map.entry("performance.network.lazy-non-flush-packets", () -> BTCCoreConfig.networkLazyNonFlushPackets),
        Map.entry("performance.network.fast-varint", () -> BTCCoreConfig.networkFastVarInt),
        Map.entry("performance.network.skip-unchanged-motion", () -> BTCCoreConfig.networkSkipUnchangedMotion),
        Map.entry("performance.network.skip-empty-entity-moves", () -> BTCCoreConfig.networkSkipEmptyEntityMoves),
        Map.entry("performance.network.spread-latency-updates", () -> BTCCoreConfig.networkSpreadLatencyUpdates),
        Map.entry("performance.network.filter-entity-motion.enabled", () -> BTCCoreConfig.networkFilterEntityMotion),
        Map.entry("performance.join-chunk-ticket.enabled", () -> BTCCoreConfig.joinChunkTicketEnabled),
        Map.entry("performance.chunk-load-guards.zombie-reinforcements", () -> BTCCoreConfig.chunkLoadGuardZombieReinforcements),
        Map.entry("performance.chunk-load-guards.phantom-spawns", () -> BTCCoreConfig.chunkLoadGuardPhantomSpawns),
        Map.entry("performance.chunk-load-guards.projectiles.enabled", () -> BTCCoreConfig.chunkLoadGuardProjectiles),
        Map.entry("performance.raytrace-culling.enabled", () -> BTCCoreConfig.raytraceCullingEnabled),
        Map.entry("world.entity-census.enabled", () -> BTCCoreConfig.worldEntityCensusEnabled),
        Map.entry("performance.sleeping-block-entities.enabled", () -> BTCCoreConfig.sleepingBlockEntitiesEnabled),
        Map.entry("world.freeze-at-rest.warm.enabled", () -> BTCCoreConfig.worldWarmEnabled),
        Map.entry("slime-world.clone.share-sections", () -> com.infernalsuite.asp.skeleton.SkeletonCloning.shareSections),
        Map.entry("world.stable-uuid", () -> BTCCoreConfig.worldStableUuid),
        Map.entry("world.autosave-spread", () -> BTCCoreConfig.worldAutosaveSpread));

    /** The pace of a warm world: once a second, no catch-up. */
    private static final int WARM_TICK_INTERVAL = 20;
    private static final int WARM_MAX_CATCH_UP = 0;
    /** The safety net of the sleeping hoppers: every 10 seconds. */
    private static final int WAKE_INTERVAL = 200;

    @Test
    @DisplayName("the shipped btccore.yml spells each option out, set to false")
    void theShippedTemplateCarriesThemOff() throws IOException, InvalidConfigurationException {
        YamlConfiguration template = new YamlConfiguration();
        try (InputStream in = BTCCoreConfig.class.getClassLoader().getResourceAsStream("btccore.yml")) {
            assertNotNull(in, "btccore.yml must be on the classpath");
            template.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }

        for (String option : OPT_IN.keySet()) {
            assertTrue(template.isBoolean(option), option + " is missing from the template");
            assertFalse(template.getBoolean(option), option);
        }
        assertEquals(WARM_TICK_INTERVAL, template.getInt("world.freeze-at-rest.warm.tick-interval"));
        assertEquals(WARM_MAX_CATCH_UP, template.getInt("world.freeze-at-rest.warm.max-catch-up-ticks"));
        assertEquals(WAKE_INTERVAL, template.getInt("performance.sleeping-block-entities.wake-interval-ticks"));
    }

    @Test
    @DisplayName("a file that says nothing about them loads with every option off, and gets them written as false")
    void anOlderFileLoadsWithThemOff(@TempDir Path dir) throws IOException {
        File file = dir.resolve("btccore.yml").toFile();
        Files.writeString(file.toPath(), "config-version: 1\n");

        BTCCoreConfig.load(file);

        OPT_IN.forEach((option, field) -> assertFalse(field.getAsBoolean(), option));
        assertEquals(WARM_TICK_INTERVAL, BTCCoreConfig.worldWarmTickInterval);
        assertEquals(WARM_MAX_CATCH_UP, BTCCoreConfig.worldWarmMaxCatchUpTicks);
        assertEquals(WAKE_INTERVAL, BTCCoreConfig.sleepingBlockEntitiesWakeIntervalTicks);
        YamlConfiguration saved = YamlConfiguration.loadConfiguration(file);
        for (String option : OPT_IN.keySet()) {
            assertTrue(saved.isBoolean(option), option + " was not written back");
            assertFalse(saved.getBoolean(option), option);
        }
    }
}
