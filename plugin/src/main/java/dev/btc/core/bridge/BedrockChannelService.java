/*
 * Copyright (C) 2026 BTC Studio. All rights reserved.
 * Licensed under GPLv3.
 */

package dev.btc.core.bridge;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.security.SecureRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Server glue of {@link BedrockChannel}: reads the key, registers {@code btc:bedrock} OUTGOING only,
 * and offers the first end-to-end use, {@code /btcbedrocktoast <player> <title> <content>}.
 *
 * <p>Bukkit unregisters the channel when the plugin is disabled, so there is no stop.
 */
public final class BedrockChannelService {

  /** Who may push a toast to a player. Not a gameplay permission: operators only by default. */
  private static final String PERMISSION = "btc.bedrock.toast";

  private BedrockChannelService() {
  }

  /** Opens the channel (closed, and said once, without a valid key) and registers the command. */
  public static void start(final JavaPlugin host, final PlatformSource platforms) {
    final BedrockFrame frame = BedrockChannel.readKey(host.getDataFolder().toPath(), host.getLogger());
    if (frame != null) {
      host.getServer().getMessenger().registerOutgoingPluginChannel(host, BedrockChannel.CHANNEL);
      host.getLogger().info("btc:bedrock open, Bedrock players resolved via " + platforms.describe());
    }
    final SecureRandom random = new SecureRandom();
    final BedrockChannel channel = new BedrockChannel(frame, platforms, (uuid, bytes) -> {
      final Player player = host.getServer().getPlayer(uuid);
      // Paper silently drops a message on a channel the client did not register: report it instead.
      if (player == null || !player.getListeningPluginChannels().contains(BedrockChannel.CHANNEL)) {
        return false;
      }
      player.sendPluginMessage(host, BedrockChannel.CHANNEL, bytes);
      return true;
    }, System::currentTimeMillis, random::nextLong);
    registerCommand(host, channel);
  }

  private static void registerCommand(final JavaPlugin host, final BedrockChannel channel) {
    host.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
        event.registrar().register(
            Commands.literal("btcbedrocktoast")
                .requires(source -> source.getSender().hasPermission(PERMISSION))
                .then(Commands.argument("player", StringArgumentType.word())
                    .then(Commands.argument("title", StringArgumentType.string())
                        .then(Commands.argument("content", StringArgumentType.greedyString())
                            .executes(context -> {
                              final String name = StringArgumentType.getString(context, "player");
                              final Player target = host.getServer().getPlayerExact(name);
                              if (target == null) {
                                context.getSource().getSender().sendMessage(
                                    Component.text("Unknown player: " + name, NamedTextColor.RED));
                                return 0;
                              }
                              final BedrockChannel.Outcome outcome = channel.toast(target.getUniqueId(),
                                  StringArgumentType.getString(context, "title"),
                                  StringArgumentType.getString(context, "content"));
                              context.getSource().getSender().sendMessage(Component.text(
                                  "btc:bedrock toast to " + name + ": " + outcome,
                                  outcome == BedrockChannel.Outcome.SENT ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
                              return outcome == BedrockChannel.Outcome.SENT ? 1 : 0;
                            }))))
                .build(),
            "Asks the Geyser extension to show a native toast to a Bedrock player"));
  }
}
