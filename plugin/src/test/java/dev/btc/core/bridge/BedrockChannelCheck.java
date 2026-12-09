/*
 * Copyright (C) 2026 BTC Studio. All rights reserved.
 * Licensed under GPLv3.
 */

package dev.btc.core.bridge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Dependency-free checks for the {@code btc:bedrock} sender (task 4.1), in this module's idiom
 * ({@code main} + assertions).
 *
 * <p>The frame vector is the one pinned in the Geyser extension's {@code BedrockFrameTest}, computed
 * with an independent HMAC implementation (.NET HMACSHA256): the sender here and the receiver there
 * cannot drift apart without failing a build.
 */
public final class BedrockChannelCheck {

  private static final byte[] SECRET = new byte[32];
  private static final UUID TARGET = UUID.fromString("00000000-0000-0000-0009-01f2e3d4c5b6");
  private static final byte[] VECTOR = HexFormat.of().parseHex(
      "b8014db6ec24cb2dcdb0aa865f60a0755e0e268dad5a0cdd6387a16492d03f77ef3f0000019af232b200"
          + "0123456789abcdef0000000000000000000901f2e3d4c5b60100094269656e76656e7565000c546f6173"
          + "742042544320c3a9");

  static {
    for (int i = 0; i < SECRET.length; i++) {
      SECRET[i] = (byte) i;
    }
  }

  private BedrockChannelCheck() {
  }

  private record Sent(UUID player, byte[] frame) {
  }

  private static PlatformSource source(final BridgeMessage.Platform answer) {
    return new PlatformSource() {
      @Override
      public boolean canResolve() {
        return answer != null;
      }

      @Override
      public Optional<BridgeMessage.Platform> platformOf(final UUID player) {
        return Optional.ofNullable(answer);
      }

      @Override
      public String describe() {
        return "test-source";
      }
    };
  }

  private static BedrockChannel channel(final BedrockFrame frame, final BridgeMessage.Platform platform,
      final boolean listening, final List<Sent> wire) {
    return new BedrockChannel(frame, source(platform), (player, bytes) -> {
      if (listening) {
        wire.add(new Sent(player, bytes));
      }
      return listening;
    }, () -> 1_765_000_000_000L, () -> 0x0123456789ABCDEFL);
  }

  public static void main(final String[] args) throws IOException {
    final BedrockFrame frame = BedrockFrame.fromSecret(SECRET);
    check(Arrays.equals(VECTOR, frame.sealToast(TARGET, 1_765_000_000_000L, 0x0123456789ABCDEFL,
        "Bienvenue", "Toast BTC é")), "the sealed toast matches the vector pinned in the extension");

    final List<Sent> wire = new ArrayList<>();
    check(channel(frame, BridgeMessage.Platform.BEDROCK, true, wire)
            .toast(TARGET, "Bienvenue", "Toast BTC é") == BedrockChannel.Outcome.SENT,
        "a Bedrock player whose Geyser listens gets the toast");
    check(wire.size() == 1 && wire.get(0).player().equals(TARGET) && Arrays.equals(VECTOR, wire.get(0).frame()),
        "exactly one signed frame, addressed to that player");

    wire.clear();
    check(channel(frame, BridgeMessage.Platform.JAVA, true, wire)
            .toast(TARGET, "t", "c") == BedrockChannel.Outcome.NOT_BEDROCK && wire.isEmpty(),
        "a Java player is sent nothing");
    check(channel(frame, null, true, wire)
            .toast(TARGET, "t", "c") == BedrockChannel.Outcome.NOT_BEDROCK && wire.isEmpty(),
        "an unknown platform is never guessed Bedrock");
    check(channel(null, BridgeMessage.Platform.BEDROCK, true, wire)
            .toast(TARGET, "t", "c") == BedrockChannel.Outcome.CLOSED && wire.isEmpty(),
        "without a key the channel is closed: nothing unsigned ever leaves");
    check(channel(frame, BridgeMessage.Platform.BEDROCK, true, wire)
            .toast(TARGET, "x".repeat(BedrockFrame.MAX_TITLE_BYTES + 1), "c") == BedrockChannel.Outcome.TOO_LONG
            && wire.isEmpty(),
        "an oversized title is refused before sealing");
    check(channel(frame, BridgeMessage.Platform.BEDROCK, false, wire)
            .toast(TARGET, "t", "c") == BedrockChannel.Outcome.NOT_LISTENING,
        "a Geyser that did not register the channel is reported, not assumed");

    checkKeyFile();
    System.out.println("BedrockChannelCheck: all checks passed");
  }

  private static void checkKeyFile() throws IOException {
    final Logger logger = Logger.getAnonymousLogger();
    logger.setUseParentHandlers(false);
    final Path folder = Files.createTempDirectory("btc-bedrock-key");
    try {
      check(BedrockChannel.readKey(folder, logger) == null, "a missing key file closes the channel");
      writeKey(folder, Base64.getEncoder().encodeToString(new byte[16]));
      check(BedrockChannel.readKey(folder, logger) == null, "a key shorter than 32 bytes closes the channel");
      writeKey(folder, Base64.getEncoder().encodeToString(SECRET) + "\n");
      final BedrockFrame read = BedrockChannel.readKey(folder, logger);
      check(read != null && Arrays.equals(VECTOR, read.sealToast(TARGET, 1_765_000_000_000L,
          0x0123456789ABCDEFL, "Bienvenue", "Toast BTC é")), "a valid key file seals the pinned vector");

      // POSIX modes are injected so the check also runs on Windows (where the real check is skipped).
      for (final String loose : List.of("rw-r-----", "rw-rw----", "rw----r--", "rwxr-xr-x")) {
        check(BedrockChannel.readKey(folder, logger, file -> PosixFilePermissions.fromString(loose)) == null,
            "a key readable by group or others (" + loose + ") closes the channel");
      }
      check(BedrockChannel.readKey(folder, logger, file -> PosixFilePermissions.fromString("rw-------")) != null,
          "a key with mode 600 opens the channel");
      check(BedrockChannel.readKey(folder, logger, file -> null) != null,
          "no POSIX view (Windows): the mode is not checked");
    } finally {
      try (var files = Files.list(folder)) {
        for (final Path file : files.toList()) {
          Files.delete(file);
        }
      }
      Files.delete(folder);
    }
  }

  /** Writes the key as an operator should: mode 600 where the file system has POSIX modes. */
  private static void writeKey(final Path folder, final String content) throws IOException {
    final Path file = folder.resolve(BedrockChannel.KEY_FILE);
    Files.writeString(file, content);
    if (Files.getFileAttributeView(file, java.nio.file.attribute.PosixFileAttributeView.class) != null) {
      Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
    }
  }

  private static void check(final boolean condition, final String what) {
    if (!condition) {
      throw new AssertionError("FAILED: " + what);
    }
    System.out.println("ok - " + what);
  }
}
