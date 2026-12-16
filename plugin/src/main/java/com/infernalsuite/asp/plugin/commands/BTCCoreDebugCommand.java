package com.infernalsuite.asp.plugin.commands;

import dev.btc.core.config.AnticheatConfig;
import dev.btc.core.config.BTCCoreConfig;
import dev.btc.core.performance.PerformanceManager;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

/**
 * BTCCore: Debug command to display feature status.
 * Usage: /btccore
 *
 * <p>Lives in the plugin module (not the server) on purpose: it is registered as a
 * Paper {@link BasicCommand} from {@code SWPlugin}, so the {@link BasicCommand}
 * interface it implements must be resolved by the same classloader that performs the
 * registration. Keeping it here guarantees the plugin classloader owns this class and
 * resolves {@link BasicCommand} from the server via its parent — avoiding the
 * {@code IncompatibleClassChangeError} that occurs when a server-module class is passed
 * across the plugin/server classloader boundary as a {@link BasicCommand}.
 */
public class BTCCoreDebugCommand implements BasicCommand {

    private static final String PERMISSION = "btccore.admin";
    /** On top of {@link #PERMISSION}: stats-sql reads and writes every player's statistics in the database. Declared in the plugin's build file. */
    private static final String STATS_SQL_PERMISSION = "btccore.admin.stats-sql";

    /** How far {@code /btccore redstone probe} looks for the block to start compiling from. */
    private static final int PROBE_RANGE = 12;
    /** The most worlds {@code /btccore worlds} and {@code /btccore leaks} list, whatever count is asked: a chat is not a report. */
    private static final int MAX_WORLDS_LISTED = 50;
    private static final double NANOS_PER_MILLI = 1_000_000.0;
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();

    @Override
    public @NotNull String permission() {
        return PERMISSION;
    }

    @Override
    public void execute(@NotNull CommandSourceStack source, @NotNull String[] args) {
        final CommandSender sender = source.getSender();

        if (args.length > 0 && "redstone".equalsIgnoreCase(args[0])) {
            this.redstone(sender, args);
            return;
        }
        if (args.length > 0 && "stats-sql".equalsIgnoreCase(args[0])) {
            this.statsSql(sender, args);
            return;
        }
        if (args.length > 0 && "worlds".equalsIgnoreCase(args[0])) {
            this.worlds(sender, args);
            return;
        }
        if (args.length > 0 && "leaks".equalsIgnoreCase(args[0])) {
            this.leaks(sender, args);
            return;
        }

        sender.sendMessage(Component.text("═══ BTC Core Debug ═══", NamedTextColor.GOLD, TextDecoration.BOLD));

        // Version: read from the running server jar, whose manifest the build writes from gradle.properties
        sender.sendMessage(Component.text("Version: ", NamedTextColor.YELLOW)
            .append(Component.text(serverVersion(), NamedTextColor.WHITE)));

        // Zero Features
        sender.sendMessage(Component.text("\n── Zero Features ──", NamedTextColor.AQUA));
        sendFeatureStatus(sender, "Recipes", BTCCoreConfig.zfRecipesEnabled);
        sendFeatureStatus(sender, "Advancements", BTCCoreConfig.zfAdvancementsEnabled);
        sendFeatureStatus(sender, "Stats", BTCCoreConfig.zfStatsEnabled);
        sendFeatureStatus(sender, "Light Engine", BTCCoreConfig.zfLightEngineEnabled);
        sendFeatureStatus(sender, "Collisions", BTCCoreConfig.zfCollisionsEnabled);
        sendFeatureStatus(sender, "Cramming", BTCCoreConfig.zfCrammingEnabled);
        sendFeatureStatus(sender, "Block Updates", BTCCoreConfig.zfBlockUpdatesEnabled);
        sendFeatureStatus(sender, "Sleep Tick", BTCCoreConfig.zfSleepTickEnabled);
        sendFeatureStatus(sender, "Void Generator", BTCCoreConfig.zfForceVoidGenerator);

        // Vanilla content purge — reports what is actually registered, not what the config claims.
        sender.sendMessage(Component.text("\n── Vanilla Content ──", NamedTextColor.AQUA));
        sendFeatureStatus(sender, "Purge Advancements", BTCCoreConfig.purgeVanillaAdvancements);
        sendFeatureStatus(sender, "Purge Recipes", BTCCoreConfig.purgeVanillaRecipes);
        sendFeatureStatus(sender, "Preserve Special Recipes", BTCCoreConfig.preserveSpecialRecipes);
        sendNamespaceBreakdown(sender, "Advancements loaded", countAdvancementNamespaces());
        sendNamespaceBreakdown(sender, "Recipes loaded", countRecipeNamespaces());

        // World gating
        sender.sendMessage(Component.text("\n── Worlds ──", NamedTextColor.AQUA));
        sendFeatureStatus(sender, "Overworld Only", BTCCoreConfig.overworldOnly);
        sender.sendMessage(Component.text("  Loaded worlds: ", NamedTextColor.GRAY)
            .append(Component.text(org.bukkit.Bukkit.getWorlds().stream()
                .map(w -> w.getName() + "/" + w.getEnvironment())
                .collect(java.util.stream.Collectors.joining(", ")), NamedTextColor.WHITE)));
        // Entities of Slime worlds whose own save failed since the start (6.3): non-zero means mobs at risk, see the WARN lines of the log.
        final long entitiesKept = dev.btc.core.slime.EntitySaveFailures.keptCount();
        final long entitiesLost = dev.btc.core.slime.EntitySaveFailures.lostCount();
        sender.sendMessage(Component.text("  Entities that failed to save: ", NamedTextColor.GRAY)
            .append(Component.text(entitiesLost + " left out, " + entitiesKept + " kept at their last saved state",
                entitiesLost == 0 ? NamedTextColor.GREEN : NamedTextColor.RED)));
        final long blockEntitiesReset = dev.btc.core.slime.EntitySaveFailures.blockEntitiesResetCount();
        sender.sendMessage(Component.text("  Block entities that failed to save: ", NamedTextColor.GRAY)
            .append(Component.text(blockEntitiesReset + " written empty or left out",
                blockEntitiesReset == 0 ? NamedTextColor.GREEN : NamedTextColor.RED)));

        // Performance
        sender.sendMessage(Component.text("\n── Performance ──", NamedTextColor.AQUA));
        sendFeatureStatus(sender, "Async Mob Spawning", BTCCoreConfig.asyncMobSpawningEnabled);
        sendFeatureStatus(sender, "DEAR (DAB)",
            BTCCoreConfig.dearEnabled && dev.btc.core.performance.DABManager.isActive());
        sendFeatureStatus(sender, "Suffocation Opt", BTCCoreConfig.suffocationOptimization);
        sendFeatureStatus(sender, "Inactive Goal Throttle", BTCCoreConfig.inactiveGoalSelectorThrottle);
        sendFeatureStatus(sender, "Hopper Throttle", BTCCoreConfig.hopperThrottlingEnabled);
        sendFeatureStatus(sender, "Collision Throttle", BTCCoreConfig.collisionThrottleEnabled);
        sendFeatureStatus(sender, "Particle Culling", BTCCoreConfig.particleCullingEnabled);
        sendFeatureStatus(sender, "Sound Culling", BTCCoreConfig.soundCullingEnabled);
        sendFeatureStatus(sender, "Light Throttle", BTCCoreConfig.lightThrottleEnabled);
        sendFeatureStatus(sender, "Lazy Chunk Tickets", BTCCoreConfig.lazyChunkTicketsEnabled);
        sendFeatureStatus(sender, "Batched Inventory", BTCCoreConfig.batchedInventoryUpdates);
        sendFeatureStatus(sender, "Chunk Prefetch", BTCCoreConfig.chunkPrefetchEnabled);
        sendFeatureStatus(sender, "Projectile Pooling", BTCCoreConfig.projectilePoolingEnabled);
        sendFeatureStatus(sender, "PreDamage Event", BTCCoreConfig.preDamageEventEnabled);
        sendFeatureStatus(sender, "Per-World Tick Rate", BTCCoreConfig.perWorldTickRateEnabled);
        sendFeatureStatus(sender, "Per-World Distances", BTCCoreConfig.perWorldDistancesEnabled);
        sendFeatureStatus(sender, "Redstone Compiler", BTCCoreConfig.redstoneCompilerEnabled);

        // MSPT
        sender.sendMessage(Component.text("\n── MSPT ──", NamedTextColor.AQUA));
        sender.sendMessage(Component.text("Current MSPT: ", NamedTextColor.YELLOW)
            .append(Component.text(String.format("%.2f", PerformanceManager.getCurrentMspt()), NamedTextColor.WHITE)));
        sender.sendMessage(Component.text("MSPT Threshold: ", NamedTextColor.YELLOW)
            .append(Component.text(BTCCoreConfig.msptThreshold + "ms", NamedTextColor.WHITE)));

        // Vanilla Tick Suppression
        sender.sendMessage(Component.text("\n── Vanilla Tick Suppression ──", NamedTextColor.AQUA));
        sendFeatureStatus(sender, "AI", BTCCoreConfig.vanillaTickSuppressionAi);
        sendFeatureStatus(sender, "Brain", BTCCoreConfig.vanillaTickSuppressionBrain);
        sendFeatureStatus(sender, "Sensors", BTCCoreConfig.vanillaTickSuppressionSensors);

        // Security
        sender.sendMessage(Component.text("\n── Security ──", NamedTextColor.AQUA));
        sendFeatureStatus(sender, "Sentinel Anticheat", AnticheatConfig.sentinelEnabled);
        sendFeatureStatus(sender, "Freedom Chat", BTCCoreConfig.freedomChatEnabled);
        sendFeatureStatus(sender, "Combat Log", BTCCoreConfig.combatLogEnabled);
        sendFeatureStatus(sender, "CPS Limit", BTCCoreConfig.cpsLimitEnabled);
        // Reported from the config the checks actually read (AnticheatConfig), not from a mirror
        // field. There is deliberately no "Flight Detection" line: no flight check exists.
        sendFeatureStatus(sender, "Reach Check", AnticheatConfig.reachCheckEnabled);
        sendFeatureStatus(sender, "Velocity Check", AnticheatConfig.velocityCheckEnabled);
        sendFeatureStatus(sender, "Violation File Log", AnticheatConfig.fileLoggingEnabled);

        // QoL
        sender.sendMessage(Component.text("\n── Quality of Life ──", NamedTextColor.AQUA));
        sendFeatureStatus(sender, "Join Queue", BTCCoreConfig.joinQueueEnabled);
        sendFeatureStatus(sender, "Vanish Levels", BTCCoreConfig.vanishLevelsEnabled);
        sendFeatureStatus(sender, "Maintenance Mode", BTCCoreConfig.maintenanceModeEnabled);
        sendFeatureStatus(sender, "Player Data Backup", BTCCoreConfig.playerDataBackupEnabled);
        sendFeatureStatus(sender, "Async Tab Complete", BTCCoreConfig.asyncTabCompleteEnabled);
        sendFeatureStatus(sender, "Async Chunk Loading", BTCCoreConfig.asyncChunkLoading);

        // Entity settings
        sender.sendMessage(Component.text("\n── Entity Settings ──", NamedTextColor.AQUA));
        sender.sendMessage(Component.text("DEAR Start Distance: ", NamedTextColor.YELLOW)
            .append(Component.text(BTCCoreConfig.dearStartDistance, NamedTextColor.WHITE)));
        sender.sendMessage(Component.text("Collision Throttle Max: ", NamedTextColor.YELLOW)
            .append(Component.text(BTCCoreConfig.collisionThrottleMaxEntities, NamedTextColor.WHITE)));
        sender.sendMessage(Component.text("Hopper Throttle Ticks: ", NamedTextColor.YELLOW)
            .append(Component.text(BTCCoreConfig.hopperThrottlingTicks, NamedTextColor.WHITE)));
        sender.sendMessage(Component.text("Light Throttle Max: ", NamedTextColor.YELLOW)
            .append(Component.text(BTCCoreConfig.lightThrottleMaxPerTick, NamedTextColor.WHITE)));
        sender.sendMessage(Component.text("Redstone Compile Threshold: ", NamedTextColor.YELLOW)
            .append(Component.text(BTCCoreConfig.redstoneCompilerActivityThreshold, NamedTextColor.WHITE)));
        sender.sendMessage(Component.text("Redstone Compile Max Nodes: ", NamedTextColor.YELLOW)
            .append(Component.text(BTCCoreConfig.redstoneCompilerMaxNodes, NamedTextColor.WHITE)));

        // World patterns
        if (!BTCCoreConfig.zfWorldPatterns.isEmpty()) {
            sender.sendMessage(Component.text("\n── Zero Feature World Patterns ──", NamedTextColor.AQUA));
            for (String pattern : BTCCoreConfig.zfWorldPatterns) {
                sender.sendMessage(Component.text("  • ", NamedTextColor.GRAY)
                    .append(Component.text(pattern, NamedTextColor.WHITE)));
            }
        }

        if (!BTCCoreConfig.redstoneCompilerWorlds.isEmpty()) {
            sender.sendMessage(Component.text("\n── Redstone Compiler Worlds ──", NamedTextColor.AQUA));
            for (String world : BTCCoreConfig.redstoneCompilerWorlds) {
                sender.sendMessage(Component.text("  • ", NamedTextColor.GRAY)
                    .append(Component.text(world, NamedTextColor.WHITE)));
            }
        }

        sender.sendMessage(Component.text("\n═══════════════════════", NamedTextColor.GOLD, TextDecoration.BOLD));
    }

    /** Counts the advancements actually registered on the server, grouped by namespace. */
    private java.util.Map<String, Integer> countAdvancementNamespaces() {
        java.util.Map<String, Integer> counts = new java.util.TreeMap<>();
        java.util.Iterator<org.bukkit.advancement.Advancement> it = org.bukkit.Bukkit.advancementIterator();
        while (it.hasNext()) {
            counts.merge(it.next().getKey().getNamespace(), 1, Integer::sum);
        }
        return counts;
    }

    /** Counts the recipes actually registered on the server, grouped by namespace. */
    private java.util.Map<String, Integer> countRecipeNamespaces() {
        java.util.Map<String, Integer> counts = new java.util.TreeMap<>();
        java.util.Iterator<org.bukkit.inventory.Recipe> it = org.bukkit.Bukkit.recipeIterator();
        while (it.hasNext()) {
            org.bukkit.inventory.Recipe recipe = it.next();
            String namespace = recipe instanceof org.bukkit.Keyed keyed ? keyed.getKey().getNamespace() : "unkeyed";
            counts.merge(namespace, 1, Integer::sum);
        }
        return counts;
    }

    private void sendNamespaceBreakdown(CommandSender sender, String label, java.util.Map<String, Integer> counts) {
        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        String detail = counts.isEmpty()
            ? "none"
            : counts.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(java.util.stream.Collectors.joining(", "));
        int vanilla = counts.getOrDefault("minecraft", 0);
        sender.sendMessage(Component.text("  " + label + ": ", NamedTextColor.YELLOW)
            .append(Component.text(String.valueOf(total), NamedTextColor.WHITE))
            .append(Component.text("  [" + detail + "]", vanilla == 0 ? NamedTextColor.GREEN : NamedTextColor.GRAY)));
    }

    /**
     * {@code /btccore worlds [count]}: what each world costs ({@code world.metrics}), the costliest first.
     * The replies are the MiniMessage templates of {@code world.metrics.messages}.
     */
    private void worlds(CommandSender sender, String[] args) {
        if (!BTCCoreConfig.worldMetricsEnabled) {
            sender.sendMessage(MINI_MESSAGE.deserialize(BTCCoreConfig.worldMetricsDisabledMessage));
            return;
        }
        final java.util.List<dev.btc.core.world.WorldTickMetrics.Row> rows = dev.btc.core.world.WorldDiagnostics.costliest(
            net.minecraft.server.MinecraftServer.getServer(), listed(args, BTCCoreConfig.worldMetricsTop));
        sender.sendMessage(MINI_MESSAGE.deserialize(BTCCoreConfig.worldMetricsHeaderMessage,
            Placeholder.unparsed("window", String.valueOf(dev.btc.core.world.WorldTickMetrics.WINDOW_TICKS))));
        for (dev.btc.core.world.WorldTickMetrics.Row row : rows) {
            sender.sendMessage(MINI_MESSAGE.deserialize(BTCCoreConfig.worldMetricsLineMessage,
                Placeholder.unparsed("world", row.world()),
                Placeholder.unparsed("average", millis(row.averageNanos())),
                Placeholder.unparsed("worst", millis(row.worstNanos())),
                Placeholder.unparsed("chunks", String.valueOf(row.chunks())),
                Placeholder.unparsed("entities", String.valueOf(row.entities())),
                Placeholder.unparsed("players", String.valueOf(row.players()))));
        }
    }

    /** The count asked as second argument, or {@code byDefault} without one or with a typo; {@link #MAX_WORLDS_LISTED} at most. */
    private static int listed(String[] args, int byDefault) {
        int asked = byDefault;
        if (args.length >= 2) {
            try {
                asked = Integer.parseInt(args[1]);
            } catch (NumberFormatException notACount) {
                // the default count is used: there is no reply to configure for a typo
            }
        }
        return Math.clamp(asked, 1, MAX_WORLDS_LISTED);
    }

    /**
     * {@code /btccore leaks [count]}: the worlds that left the server and are still in memory
     * ({@code world.leak-diagnostic}), the oldest unload first. The replies are the templates of
     * {@code world.leak-diagnostic.messages}.
     */
    private void leaks(CommandSender sender, String[] args) {
        if (!BTCCoreConfig.worldLeakDiagnosticEnabled) {
            sender.sendMessage(MINI_MESSAGE.deserialize(BTCCoreConfig.worldLeakDiagnosticDisabledMessage));
            return;
        }
        final java.util.List<dev.btc.core.world.WorldLeakTracker.Retained> retained = dev.btc.core.world.WorldDiagnostics.retained();
        if (retained.isEmpty()) {
            sender.sendMessage(MINI_MESSAGE.deserialize(BTCCoreConfig.worldLeakDiagnosticNoneMessage));
            return;
        }
        final int listed = Math.min(listed(args, MAX_WORLDS_LISTED), retained.size());
        for (dev.btc.core.world.WorldLeakTracker.Retained world : retained.subList(0, listed)) {
            sender.sendMessage(MINI_MESSAGE.deserialize(BTCCoreConfig.worldLeakDiagnosticLineMessage,
                Placeholder.unparsed("world", world.world()),
                Placeholder.unparsed("age", String.valueOf(java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(world.ageNanos()))),
                Placeholder.unparsed("collections", String.valueOf(world.collections()))));
        }
        if (listed < retained.size()) {
            sender.sendMessage(MINI_MESSAGE.deserialize(BTCCoreConfig.worldLeakDiagnosticMoreMessage,
                Placeholder.unparsed("more", String.valueOf(retained.size() - listed))));
        }
    }

    private static String millis(long nanos) {
        return String.format(java.util.Locale.ROOT, "%.2f", nanos / NANOS_PER_MILLI);
    }

    /**
     * {@code /btccore stats-sql status | migrate [--merge]}: the state of the SQL statistics layer, never its credentials.
     * Needs {@code btccore.admin.stats-sql}; one migration runs at a time.
     */
    private void statsSql(CommandSender sender, String[] args) {
        if (!sender.hasPermission(STATS_SQL_PERMISSION)) {
            sender.sendMessage(Component.text("[stats-sql] You need the permission " + STATS_SQL_PERMISSION + ".", NamedTextColor.RED));
            return;
        }
        final dev.btc.core.stats.sql.StatsSqlService service = dev.btc.core.stats.sql.StatsSql.service();
        final java.nio.file.Path folder = dev.btc.core.stats.sql.StatsSql.folder();
        if (service == null || folder == null) {
            sender.sendMessage(Component.text("[stats-sql] The layer is closed: stats-sql.enabled is false, zero-features.stats is on,"
                + " or its configuration was refused at startup (see the log).", NamedTextColor.YELLOW));
            return;
        }
        if (args.length >= 2 && "status".equalsIgnoreCase(args[1])) {
            // Counting the pending markers lists a folder: not on the thread that ran the command.
            java.util.concurrent.CompletableFuture.supplyAsync(service::status).thenAccept(lines ->
                lines.forEach(line -> sender.sendMessage(Component.text("[stats-sql] " + line, NamedTextColor.WHITE))));
            return;
        }
        if (args.length >= 2 && "migrate".equalsIgnoreCase(args[1])) {
            final boolean merge = args.length >= 3 && "--merge".equalsIgnoreCase(args[2]);
            final java.util.concurrent.CompletableFuture<dev.btc.core.stats.sql.StatsSqlService.Migration> migration = service.migrate(folder, merge);
            if (!migration.isCompletedExceptionally()) { // refused at once (one is already running): only the reason below is said
                sender.sendMessage(Component.text("[stats-sql] Migration started" + (merge ? ", merging the files of players already stored" : "")
                    + ". The files are only read.", NamedTextColor.YELLOW));
            }
            migration.whenComplete((done, failure) -> {
                if (failure != null) {
                    final Throwable cause = failure.getCause() != null ? failure.getCause() : failure;
                    sender.sendMessage(Component.text("[stats-sql] No migration done: " + cause.getMessage(), NamedTextColor.RED));
                    return;
                }
                sender.sendMessage(Component.text("[stats-sql] " + done.imported() + " imported, " + done.present()
                    + " already present, " + done.unreadable() + " unreadable, " + done.pending()
                    + " left to their player's next login.", NamedTextColor.GREEN));
            });
            return;
        }
        sender.sendMessage(Component.text("Usage: /btccore stats-sql <status|migrate [--merge]>", NamedTextColor.YELLOW));
    }

    private void redstone(CommandSender sender, String[] args) {
        if (args.length >= 2 && "bench".equalsIgnoreCase(args[1])) {
            this.redstoneBench(sender, args);
            return;
        }
        if (args.length >= 2 && "probe".equalsIgnoreCase(args[1])) {
            this.redstoneProbe(sender);
            return;
        }
        if (args.length >= 2 && "verify".equalsIgnoreCase(args[1])) {
            this.redstoneVerify(sender, args);
            return;
        }
        if (args.length >= 2 && "compiler".equalsIgnoreCase(args[1])) {
            this.redstoneCompilerSwitch(sender, args);
            return;
        }
        sender.sendMessage(Component.text(
            "Usage: /btccore redstone bench [ticks] [world] | probe "
                + "| verify [ticks] [world] [x] [y] [z] | compiler <on|off>",
            NamedTextColor.YELLOW));
    }

    /**
     * {@code /btccore redstone compiler <on|off>} — flips the compiler master switch at runtime.
     *
     * <p>Exists because {@code verify} refuses to start in a world that still holds compiled zones,
     * and a zone is <em>not</em> released by the circuit going quiet — it survives minutes of
     * inactivity. The only documented way out was "disable the compiler and restart", which costs a
     * full server cycle in the middle of a measurement. The manager already releases every zone on
     * its next tick when the switch goes off (that is exactly what {@code bench} does between its
     * compiled and vanilla phases), so exposing the switch is enough.
     *
     * <p>Runtime only: nothing is written to {@code btccore.yml}, so a restart restores the
     * configured value.
     */
    private void redstoneCompilerSwitch(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(Component.text("[redstone] Compiler is currently "
                + (BTCCoreConfig.redstoneCompilerEnabled ? "ON" : "OFF")
                + ". Usage: /btccore redstone compiler <on|off>", NamedTextColor.YELLOW));
            return;
        }
        String value = args[2].toLowerCase(java.util.Locale.ROOT);
        boolean enable;
        if ("on".equals(value) || "true".equals(value)) {
            enable = true;
        } else if ("off".equals(value) || "false".equals(value)) {
            enable = false;
        } else {
            sender.sendMessage(Component.text("[redstone] Expected 'on' or 'off', got '" + args[2] + "'.",
                NamedTextColor.RED));
            return;
        }

        BTCCoreConfig.redstoneCompilerEnabled = enable;
        sender.sendMessage(Component.text("[redstone] Compiler master switch -> "
            + (enable ? "ON" : "OFF")
            + (enable ? "" : "; every zone is released on the next tick of its world.")
            + " (runtime only, btccore.yml is untouched)",
            enable ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
    }

    /**
     * {@code /btccore redstone verify [ticks]} — runs the compiled graph beside the untouched world
     * and reports every tick on which the two disagree.
     *
     * <p>This is the only check that the graph is the <em>same circuit</em> as the blocks: compiling
     * successfully proves nothing about whether the topology was read correctly.
     */
    /**
     * {@code /btccore redstone verify [ticks] [world] [x] [y] [z]}.
     *
     * <p>The starting block may be named by coordinates instead of being looked at, so that a
     * correctness run can be issued from the console. Verification is the check that must be
     * repeated after every change to the runtime or to the write-back, and tying it to a bot's
     * aim made it expensive enough to skip.
     */
    private void redstoneVerify(CommandSender sender, String[] args) {
        final org.bukkit.World world;
        final int originX;
        final int originY;
        final int originZ;

        if (args.length >= 7) {
            world = org.bukkit.Bukkit.getWorld(args[3]);
            if (world == null) {
                sender.sendMessage(Component.text("No world named '" + args[3] + "' is loaded.", NamedTextColor.RED));
                return;
            }
            try {
                originX = Integer.parseInt(args[4]);
                originY = Integer.parseInt(args[5]);
                originZ = Integer.parseInt(args[6]);
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("Expected integer coordinates: verify <ticks> <world> <x> <y> <z>",
                    NamedTextColor.RED));
                return;
            }
        } else if (sender instanceof org.bukkit.entity.Player player) {
            final org.bukkit.block.Block target = player.getTargetBlockExact(PROBE_RANGE);
            if (target == null) {
                sender.sendMessage(Component.text("Look at a block of the circuit (within " + PROBE_RANGE + " blocks).",
                    NamedTextColor.RED));
                return;
            }
            world = player.getWorld();
            originX = target.getX();
            originY = target.getY();
            originZ = target.getZ();
        } else {
            sender.sendMessage(Component.text("Name the circuit to verify: /btccore redstone verify "
                + "<ticks> <world> <x> <y> <z>", NamedTextColor.RED));
            return;
        }

        int ticks = 100;
        if (args.length >= 3) {
            try {
                ticks = Integer.parseInt(args[2]);
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("'" + args[2] + "' is not a number of ticks.", NamedTextColor.RED));
                return;
            }
            if (ticks < 20 || ticks > 12000) {
                sender.sendMessage(Component.text("Verification length must be within 20..12000 ticks.", NamedTextColor.RED));
                return;
            }
        }

        final java.util.UUID id = sender instanceof org.bukkit.entity.Player player ? player.getUniqueId() : null;
        dev.btc.core.redstone.RedstoneVerifier.start(
            ((org.bukkit.craftbukkit.CraftWorld) world).getHandle(),
            new net.minecraft.core.BlockPos(originX, originY, originZ),
            ticks,
            line -> {
                // Also to the log: the verdict lands long after the calling connection has gone.
                org.bukkit.Bukkit.getLogger().info("[redstone] " + line);
                if (id != null) {
                    final org.bukkit.entity.Player back = org.bukkit.Bukkit.getPlayer(id);
                    if (back != null) {
                        back.sendMessage(Component.text("[redstone] " + line, NamedTextColor.AQUA));
                    }
                }
            });
    }

    /**
     * {@code /btccore redstone probe} — compiles the circuit containing the block the player is
     * looking at, right now, and reports either its size or the exact reason the compiler walked
     * away.
     *
     * <p>A dry run: the resulting graph is discarded rather than installed as a zone. It exists
     * because a benchmark can only report a refusal that the activity threshold happened to trigger,
     * which makes "is this circuit compilable?" an unanswerable question on a quiet circuit.
     */
    private void redstoneProbe(CommandSender sender) {
        if (!(sender instanceof org.bukkit.entity.Player player)) {
            sender.sendMessage(Component.text("This must be run by a player: the probe starts from the block you look at.",
                NamedTextColor.RED));
            return;
        }
        final org.bukkit.block.Block target = player.getTargetBlockExact(PROBE_RANGE);
        if (target == null) {
            sender.sendMessage(Component.text("Look at a block of the circuit (within " + PROBE_RANGE + " blocks).",
                NamedTextColor.RED));
            return;
        }

        final net.minecraft.server.level.ServerLevel level =
            ((org.bukkit.craftbukkit.CraftWorld) player.getWorld()).getHandle();
        final net.minecraft.core.BlockPos pos =
            new net.minecraft.core.BlockPos(target.getX(), target.getY(), target.getZ());

        sender.sendMessage(Component.text("[redstone] Probing " + target.getType() + " at "
            + target.getX() + "," + target.getY() + "," + target.getZ()
            + " in '" + player.getWorld().getName() + "' (whitelisted: "
            + (BTCCoreConfig.isRedstoneCompilerEnabledFor(player.getWorld().getName()) ? "yes" : "NO") + ")",
            NamedTextColor.AQUA));

        final dev.btc.core.redstone.compile.CompileResult result =
            dev.btc.core.redstone.compile.GraphCompiler.compile(level, pos,
                BTCCoreConfig.redstoneCompilerMaxNodes, BTCCoreConfig.redstoneCompilerMaxExtent);

        if (!result.succeeded()) {
            sender.sendMessage(Component.text("[redstone] REFUSED: " + result.refusal(), NamedTextColor.RED));
            return;
        }

        final dev.btc.core.redstone.graph.CompiledGraph graph = result.compilation().graph();
        sender.sendMessage(Component.text("[redstone] COMPILABLE: " + graph.size() + " node(s), box "
            + graph.minX() + "," + graph.minY() + "," + graph.minZ() + " to "
            + graph.maxX() + "," + graph.maxY() + "," + graph.maxZ(), NamedTextColor.GREEN));
        sender.sendMessage(Component.text("[redstone] Dry run: this graph was discarded. The manager "
            + "installs one only once the circuit is active.", NamedTextColor.GRAY));
    }

    /**
     * {@code /btccore redstone bench [ticks]} — measures the same circuit twice, once compiled and
     * once handed back to vanilla redstone, and reports both as an MSPT contribution.
     *
     * <p>Must be run by a player: the world being measured is the one the player stands in, since
     * the compiler only ever touches whitelisted worlds.
     */
    /**
     * {@code /btccore redstone bench [ticks] [world]}.
     *
     * <p>The world may be named explicitly, which is what lets the benchmark run from the console or
     * over RCON. Only the world was ever needed from the player: the circuit is driven by whatever is
     * flipping its inputs, not by anyone standing next to it. Requiring a player meant every run had
     * to be issued by a bot, and the report then had to be fished out of that bot's chat window,
     * which is a window that drops messages once a run gets long.
     *
     * <p>For the same reason every report line also goes to the server log. A benchmark reports
     * several minutes after it is started, long after the RCON connection that asked for it has
     * closed, so the log is the only place a result is certain to survive.
     */
    private void redstoneBench(CommandSender sender, String[] args) {
        int ticks = 200;
        if (args.length >= 3) {
            try {
                ticks = Integer.parseInt(args[2]);
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("'" + args[2] + "' is not a number of ticks.", NamedTextColor.RED));
                return;
            }
            if (ticks < 20 || ticks > 12000) {
                sender.sendMessage(Component.text("Sample length must be within 20..12000 ticks.", NamedTextColor.RED));
                return;
            }
        }

        final org.bukkit.World world;
        if (args.length >= 4) {
            world = org.bukkit.Bukkit.getWorld(args[3]);
            if (world == null) {
                sender.sendMessage(Component.text("No world named '" + args[3] + "' is loaded.", NamedTextColor.RED));
                return;
            }
        } else if (sender instanceof org.bukkit.entity.Player player) {
            world = player.getWorld();
        } else {
            sender.sendMessage(Component.text("Name the world to measure: /btccore redstone bench "
                + "<ticks> <world>", NamedTextColor.RED));
            return;
        }

        final net.minecraft.server.level.ServerLevel level =
            ((org.bukkit.craftbukkit.CraftWorld) world).getHandle();

        final java.util.UUID id = sender instanceof org.bukkit.entity.Player player ? player.getUniqueId() : null;
        final boolean started = dev.btc.core.redstone.RedstoneProfiler.start(level, ticks, line -> {
            org.bukkit.Bukkit.getLogger().info("[redstone] " + line);
            if (id != null) {
                final org.bukkit.entity.Player target = org.bukkit.Bukkit.getPlayer(id);
                if (target != null) {
                    target.sendMessage(Component.text("[redstone] " + line, NamedTextColor.AQUA));
                }
            }
        });

        if (!started) {
            sender.sendMessage(Component.text("Could not start: a benchmark is already running, "
                + "or this world is not eligible.", NamedTextColor.RED));
        }
    }

    /**
     * The fork version ({@code version} in gradle.properties, written as {@code Specification-Version})
     * and the build ({@code Implementation-Version}: Minecraft version, build number, commit) of the
     * server jar that runs, so a jar can no longer report the version of another one.
     */
    private static String serverVersion() {
        final Package server = dev.btc.core.BTCCoreBuild.class.getPackage();
        final String fork = server.getSpecificationVersion();
        final String build = server.getImplementationVersion();
        if (fork == null || build == null) return io.papermc.paper.ServerBuildInfo.buildInfo() // a server run from classes, not from the jar
            .asString(io.papermc.paper.ServerBuildInfo.StringRepresentation.VERSION_FULL);
        return fork + " (" + build + ")";
    }

    private void sendFeatureStatus(CommandSender sender, String name, boolean enabled) {
        sender.sendMessage(Component.text("  " + name + ": ", NamedTextColor.YELLOW)
            .append(Component.text(enabled ? "ON" : "OFF",
                enabled ? NamedTextColor.GREEN : NamedTextColor.RED)));
    }
}
