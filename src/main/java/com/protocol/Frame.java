package com.protocol;

import java.util.Objects;

/**
 * One wire message: a type, a compression algorithm, and the logical payload.
 * Payloads are defensively copied on construction and on read.
 */
public record Frame(MessageType type, Compression compression, byte[] payload) {
  public Frame {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(compression, "compression");
    Objects.requireNonNull(payload, "payload");
    payload = payload.clone();
  }

  @Override
  public byte[] payload() {
    return payload.clone();
  }

  public static Frame delta(byte[] payload) {
    return new Frame(MessageType.DELTA, Compression.NONE, payload);
  }

  public static Frame snapshot(byte[] payload) {
    return new Frame(MessageType.SNAPSHOT, Compression.NONE, payload);
  }

  public static Frame ack(byte[] payload) {
    return new Frame(MessageType.ACK, Compression.NONE, payload);
  }
}
