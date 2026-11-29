package com.protocol;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/**
 * A committed log record. The frame carries type/compression/CRC32; this body
 * carries the sequence, timestamp, previous hash, opaque payload and the
 * SHA-256 hash of all of those fields.
 */
public record LogEntry(long sequence, byte[] previousHash, long timestamp, MessageType type,
    Compression compression, byte[] payload, byte[] hash) {
  public static final int HASH_BYTES = 32;
  public static final int MIN_BODY_BYTES = 8 + 8 + HASH_BYTES + 4 + HASH_BYTES;
  private static final int BODY_PREFIX_BYTES = MIN_BODY_BYTES - HASH_BYTES;
  private static final byte[] HASH_DOMAIN = "RIO-LOG-ENTRY-v1".getBytes(StandardCharsets.UTF_8);

  public LogEntry {
    Objects.requireNonNull(previousHash, "previousHash");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(compression, "compression");
    Objects.requireNonNull(payload, "payload");
    Objects.requireNonNull(hash, "hash");
    if (previousHash.length != HASH_BYTES) {
      throw new IllegalArgumentException("previousHash must be " + HASH_BYTES + " bytes");
    }
    if (hash.length != HASH_BYTES) {
      throw new IllegalArgumentException("hash must be " + HASH_BYTES + " bytes");
    }
    previousHash = previousHash.clone();
    payload = payload.clone();
    hash = hash.clone();
  }

  @Override
  public byte[] previousHash() {
    return previousHash.clone();
  }

  @Override
  public byte[] payload() {
    return payload.clone();
  }

  @Override
  public byte[] hash() {
    return hash.clone();
  }

  // Package-private views avoid cloning on every internal encoding pass.
  byte[] previousHashBytes() {
    return previousHash;
  }

  byte[] payloadBytes() {
    return payload;
  }

  byte[] hashBytes() {
    return hash;
  }

  public static byte[] genesisHash() {
    return new byte[HASH_BYTES];
  }

  /** SHA-256 over a domain tag, all entry fields and the logical payload. */
  public static byte[] hash(long sequence, long timestamp, byte[] previousHash, MessageType type,
      Compression compression, byte[] payload) {
    Objects.requireNonNull(previousHash, "previousHash");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(compression, "compression");
    Objects.requireNonNull(payload, "payload");
    ByteBuffer input = ByteBuffer.allocate(
        HASH_DOMAIN.length + 8 + 8 + HASH_BYTES + 1 + 1 + 4 + payload.length);
    input.put(HASH_DOMAIN)
        .putLong(sequence)
        .putLong(timestamp)
        .put(previousHash)
        .put((byte) type.id())
        .put((byte) compression.id())
        .putInt(payload.length)
        .put(payload);
    return digest(input.array());
  }

  /**
   * Sequence, timestamp, previous hash and length-prefixed payload, but not the
   * hash itself.
   */
  static byte[] encodeBody(long sequence, long timestamp, byte[] previousHash, byte[] payload) {
    ByteBuffer body = ByteBuffer.allocate(BODY_PREFIX_BYTES + payload.length);
    body.putLong(sequence).putLong(timestamp).put(previousHash).putInt(payload.length).put(payload);
    return body.array();
  }

  /** Parses and verifies the body carried by a decoded frame. */
  static LogEntry fromFrame(Frame frame) {
    byte[] body = frame.payload();
    if (body.length < MIN_BODY_BYTES) {
      throw new ProtocolException("Log entry body too short: " + body.length);
    }
    ByteBuffer in = ByteBuffer.wrap(body).order(ByteOrder.BIG_ENDIAN);
    long sequence = in.getLong();
    long timestamp = in.getLong();
    byte[] previousHash = new byte[HASH_BYTES];
    in.get(previousHash);
    int payloadLength = in.getInt();
    if (payloadLength < 0 || payloadLength > body.length - MIN_BODY_BYTES) {
      throw new ProtocolException("Invalid log payload length: " + payloadLength);
    }
    byte[] payload = new byte[payloadLength];
    in.get(payload);
    byte[] storedHash = new byte[HASH_BYTES];
    in.get(storedHash);
    if (in.hasRemaining()) {
      throw new ProtocolException("Trailing bytes in log entry");
    }

    byte[] computed = hash(sequence, timestamp, previousHash, frame.type(), frame.compression(), payload);
    if (!MessageDigest.isEqual(computed, storedHash)) {
      throw new ProtocolException("Log entry hash mismatch at sequence " + sequence);
    }
    return new LogEntry(sequence, previousHash, timestamp, frame.type(), frame.compression(), payload, storedHash);
  }

  private static byte[] digest(byte[] input) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(input);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available.", e);
    }
  }
}
