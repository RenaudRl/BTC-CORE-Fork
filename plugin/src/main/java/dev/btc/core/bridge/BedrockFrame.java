/*
 * Copyright (C) 2026 BTC Studio. All rights reserved.
 * Licensed under GPLv3.
 */

package dev.btc.core.bridge;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Seals {@code btc:bedrock} requests (task 4.1): what this server asks the Geyser extension
 * {@code btc-bedrock} to render natively for one Bedrock player.
 *
 * <p>Wire v1: {@code MAGIC 0xB8 (1) | VERSION 1 (1) | MAC (32) | body}; the HMAC-SHA256 covers magic,
 * version and body. Body: {@code issuedAt (int64 ms) | nonce (int64) | target player (UUID, 16) |
 * action (1) | payload}. Toast payload: {@code u16 length | title UTF-8 | u16 length | content UTF-8},
 * nothing after. Action codes: 1 toast; 2 form, 3 camera, 4 HUD element hiding are reserved and not
 * defined yet, so the extension refuses them as unknown.
 *
 * <p>The key is derived from the shared secret ({@code HMAC(secret, "btc:bedrock/v1/frame-mac")}), as
 * for {@code btc:bridge}. Sealing only: this side never opens a frame, because nothing may ever reach
 * this server on {@code btc:bedrock} (the channel is registered outgoing only). The opening copy is the
 * extension's {@code net.borntocraft.bedrock.channel.BedrockFrame}; both are pinned to one test vector
 * computed with an independent HMAC implementation.
 */
public final class BedrockFrame {

  static final int MAX_TITLE_BYTES = 256;
  static final int MAX_CONTENT_BYTES = 1024;
  /** A secret shorter than an HMAC-SHA256 key is refused. */
  static final int MIN_SECRET_BYTES = 32;

  private static final byte MAGIC = (byte) 0xB8;
  private static final byte VERSION = 1;
  private static final byte ACTION_TOAST = 1;
  private static final int MAC_LENGTH = 32;
  private static final int HEADER_LENGTH = 2 + MAC_LENGTH;
  /** issuedAt, nonce, target UUID, action. */
  private static final int REQUEST_HEADER_BYTES = Long.BYTES * 4 + 1;
  private static final String ALGORITHM = "HmacSHA256";
  private static final byte[] KEY_LABEL = "btc:bedrock/v1/frame-mac".getBytes(StandardCharsets.US_ASCII);

  private final SecretKeySpec key;

  private BedrockFrame(final byte[] derivedKey) {
    this.key = new SecretKeySpec(derivedKey, ALGORITHM);
  }

  /** @throws IllegalArgumentException when the secret is shorter than {@value #MIN_SECRET_BYTES} bytes */
  static BedrockFrame fromSecret(final byte[] secret) {
    Objects.requireNonNull(secret, "secret");
    if (secret.length < MIN_SECRET_BYTES) {
      throw new IllegalArgumentException("btc:bedrock secret too short: " + secret.length
          + " bytes, at least " + MIN_SECRET_BYTES);
    }
    return new BedrockFrame(hmac(new SecretKeySpec(secret, ALGORITHM), KEY_LABEL));
  }

  /** @throws IllegalArgumentException when a text exceeds its bound */
  byte[] sealToast(final UUID target, final long issuedAt, final long nonce, final String title, final String content) {
    final byte[] t = bounded(title, MAX_TITLE_BYTES, "title");
    final byte[] c = bounded(content, MAX_CONTENT_BYTES, "content");
    final ByteBuffer frame = ByteBuffer.allocate(HEADER_LENGTH + REQUEST_HEADER_BYTES
            + Short.BYTES + t.length + Short.BYTES + c.length)
        .put(MAGIC).put(VERSION).position(HEADER_LENGTH)
        .putLong(issuedAt).putLong(nonce)
        .putLong(target.getMostSignificantBits()).putLong(target.getLeastSignificantBits())
        .put(ACTION_TOAST)
        .putShort((short) t.length).put(t)
        .putShort((short) c.length).put(c);
    final byte[] bytes = frame.array();
    System.arraycopy(hmac(key, signedPart(bytes)), 0, bytes, 2, MAC_LENGTH);
    return bytes;
  }

  private static byte[] bounded(final String text, final int max, final String what) {
    final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    if (bytes.length > max) {
      throw new IllegalArgumentException(what + " too long: " + bytes.length + " bytes, at most " + max);
    }
    return bytes;
  }

  private static byte[] signedPart(final byte[] frame) {
    final byte[] signed = new byte[frame.length - MAC_LENGTH];
    signed[0] = frame[0];
    signed[1] = frame[1];
    System.arraycopy(frame, HEADER_LENGTH, signed, 2, frame.length - HEADER_LENGTH);
    return signed;
  }

  private static byte[] hmac(final SecretKeySpec key, final byte[] data) {
    try {
      // A fresh instance per call: Mac is not thread-safe, and toasts are asked from any thread.
      final Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(key);
      return mac.doFinal(data);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e);
    }
  }
}
