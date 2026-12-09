/*
 * Copyright (C) 2026 BTC Studio. All rights reserved.
 * Licensed under GPLv3.
 */

package dev.btc.core.bridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import org.jetbrains.annotations.Nullable;

/**
 * The server side of {@code btc:bedrock} (task 4.1): the one channel through which this server asks
 * the Geyser extension {@code btc-bedrock} for a native Bedrock action (toast first; form, camera and
 * HUD element hiding are reserved codes of the same contract).
 *
 * <p>Sent only to a player the platform source states BEDROCK (Floodgate, read locally: task 1.6). A
 * Java player, or one whose platform nothing can tell, is sent nothing: a toast is never guessed onto
 * a Java client. Every frame is signed ({@link BedrockFrame}), bound to its player, timestamped and
 * carries a fresh random nonce, so the extension can refuse forgeries, misdirected and replayed
 * requests.
 *
 * <p>Outgoing only. The channel is never registered incoming, so a {@code btc:bedrock} message a
 * client sends to this server is handed to no listener at all.
 *
 * <p>Thread-safety: {@link #toast} may be called from any thread (Folia/PWT): it reads the platform
 * source (concurrent) and writes one plugin message to the player's connection.
 *
 * <p>Free of Bukkit types so that its checks run on a bare JVM; the server glue is
 * {@link BedrockChannelService}.
 */
public final class BedrockChannel {

  static final String CHANNEL = "btc:bedrock";
  /** Shared with the extension: at least 32 random bytes in base64, outside git, mode 600. */
  static final String KEY_FILE = "bedrock-channel.key";

  /** What became of one request. */
  public enum Outcome {
    /** Signed and handed to the player's connection. */
    SENT,
    /** No key on this server: nothing unsigned ever leaves. */
    CLOSED,
    /** A Java player, or a platform nothing can state. */
    NOT_BEDROCK,
    /** The player left, or their Geyser did not register {@code btc:bedrock} (extension absent or closed). */
    NOT_LISTENING,
    /** A text over its bound; refused before sealing. */
    TOO_LONG
  }

  /** Delivery to one connected player; {@code false} when nothing could be handed over. */
  @FunctionalInterface
  interface Wire {
    boolean send(UUID player, byte[] frame);
  }

  private final @Nullable BedrockFrame frame;
  private final PlatformSource platforms;
  private final Wire wire;
  private final LongSupplier clock;
  private final LongSupplier nonces;

  BedrockChannel(final @Nullable BedrockFrame frame, final PlatformSource platforms, final Wire wire,
      final LongSupplier clock, final LongSupplier nonces) {
    this.frame = frame;
    this.platforms = platforms;
    this.wire = wire;
    this.clock = clock;
    this.nonces = nonces;
  }

  /**
   * Reads the shared secret. Never logs its content.
   *
   * @return the sealing codec, or {@code null} (channel closed, reason logged) when absent or invalid
   */
  static @Nullable BedrockFrame readKey(final Path folder, final Logger logger) {
    return readKey(folder, logger, BedrockChannel::posixMode);
  }

  /** Reads the POSIX mode of a file; {@code null} where the file system has none (Windows). */
  @FunctionalInterface
  interface ModeReader {
    Set<PosixFilePermission> of(Path file) throws IOException;
  }

  private static @Nullable Set<PosixFilePermission> posixMode(final Path file) throws IOException {
    final PosixFileAttributeView view = Files.getFileAttributeView(file, PosixFileAttributeView.class);
    return view == null ? null : view.readAttributes().permissions();
  }

  static @Nullable BedrockFrame readKey(final Path folder, final Logger logger, final ModeReader modes) {
    final Path file = folder.resolve(KEY_FILE);
    if (!Files.isRegularFile(file)) {
      logger.info("btc:bedrock closed: no " + file + " (32 random bytes in base64, outside git)");
      return null;
    }
    try {
      // Same trap as Floodgate's key.pem: a permissive umask leaves the key readable by local accounts.
      final Set<PosixFilePermission> mode = modes.of(file);
      if (mode != null && mode.stream().anyMatch(BedrockChannel::groupOrOthers)) {
        logger.severe("btc:bedrock closed: " + file + " is accessible by group or others ("
            + PosixFilePermissions.toString(mode) + "); chmod 600 it and restart");
        return null;
      }
      return BedrockFrame.fromSecret(Base64.getDecoder().decode(Files.readString(file, StandardCharsets.US_ASCII).trim()));
    } catch (IOException | IllegalArgumentException invalid) {
      logger.warning("btc:bedrock closed: " + file + " unreadable (" + invalid.getMessage() + ")");
      return null;
    }
  }

  private static boolean groupOrOthers(final PosixFilePermission permission) {
    return permission.name().startsWith("GROUP_") || permission.name().startsWith("OTHERS_");
  }

  /** Asks the extension to show a native toast to one Bedrock player. */
  public Outcome toast(final UUID player, final String title, final String content) {
    if (frame == null) {
      return Outcome.CLOSED;
    }
    if (platforms.platformOf(player).orElse(null) != BridgeMessage.Platform.BEDROCK) {
      return Outcome.NOT_BEDROCK;
    }
    final byte[] sealed;
    try {
      sealed = frame.sealToast(player, clock.getAsLong(), nonces.getAsLong(), title, content);
    } catch (IllegalArgumentException tooLong) {
      return Outcome.TOO_LONG;
    }
    return wire.send(player, sealed) ? Outcome.SENT : Outcome.NOT_LISTENING;
  }
}
