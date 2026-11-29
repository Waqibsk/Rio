package com.sync;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.protocol.ProtocolException;

/**
 * Application envelope carried inside the existing {@code Frame} payloads.
 *
 * <p>The wire framing and CRC stay untouched. A client opens a connection with
 * a PING frame carrying an 8-byte client id (0 = server assigned), then sends
 * DELTA/SNAPSHOT frames with opaque payloads. The server relays fragmented
 * copies to every other session as DELTA/SNAPSHOT frames with the envelope
 * below, and returns an ACK with delivery counts to the source.
 *
 * <p>Envelope: [sessionId:8][sequence:8][chunkIndex:4][chunkCount:4].
 * ACK: [sessionId:8][sequence:8][chunks:4][delivered:4].
 */
public final class SyncProtocol {
  public static final int ENVELOPE_BYTES = Long.BYTES * 2 + Integer.BYTES * 2;
  public static final int ACK_BYTES = Long.BYTES * 2 + Integer.BYTES * 2;

  private SyncProtocol() {
  }

  public record Envelope(long sessionId, long sequence, int chunkIndex, int chunkCount, byte[] chunk) {
    public Envelope {
      if (chunkCount <= 0 || chunkIndex < 0 || chunkIndex >= chunkCount) {
        throw new ProtocolException("Invalid chunk range: " + chunkIndex + "/" + chunkCount);
      }
      chunk = Objects.requireNonNull(chunk, "chunk").clone();
    }

    @Override
    public byte[] chunk() {
      return chunk.clone();
    }
  }

  public record Ack(long sessionId, long sequence, int chunks, int delivered) {
    public Ack {
      if (chunks < 0 || delivered < 0) {
        throw new ProtocolException("ACK counts must be non-negative");
      }
    }
  }

  public static byte[] handshake(long clientId) {
    return ByteBuffer.allocate(Long.BYTES).putLong(clientId).array();
  }

  public static long clientId(byte[] payload) {
    if (payload == null || payload.length != Long.BYTES) {
      throw new ProtocolException("Handshake must carry an 8-byte client id");
    }
    return ByteBuffer.wrap(payload).getLong();
  }

  public static byte[] sessionId(long sessionId) {
    return handshake(sessionId);
  }

  public static byte[] encodeEnvelope(
      long sessionId, long sequence, int chunkIndex, int chunkCount, byte[] chunk) {
    Objects.requireNonNull(chunk, "chunk");
    return ByteBuffer.allocate(ENVELOPE_BYTES + chunk.length)
        .putLong(sessionId)
        .putLong(sequence)
        .putInt(chunkIndex)
        .putInt(chunkCount)
        .put(chunk)
        .array();
  }

  public static Envelope decodeEnvelope(byte[] encoded) {
    if (encoded == null || encoded.length < ENVELOPE_BYTES) {
      throw new ProtocolException("Frame is too short to contain a sync envelope");
    }
    ByteBuffer in = ByteBuffer.wrap(encoded);
    long sessionId = in.getLong();
    long sequence = in.getLong();
    int chunkIndex = in.getInt();
    int chunkCount = in.getInt();
    byte[] chunk = new byte[encoded.length - ENVELOPE_BYTES];
    in.get(chunk);
    return new Envelope(sessionId, sequence, chunkIndex, chunkCount, chunk);
  }

  public static byte[] encodeAck(Ack ack) {
    Objects.requireNonNull(ack, "ack");
    return ByteBuffer.allocate(ACK_BYTES)
        .putLong(ack.sessionId())
        .putLong(ack.sequence())
        .putInt(ack.chunks())
        .putInt(ack.delivered())
        .array();
  }

  public static Ack decodeAck(byte[] encoded) {
    if (encoded == null || encoded.length != ACK_BYTES) {
      throw new ProtocolException("ACK must be exactly " + ACK_BYTES + " bytes");
    }
    ByteBuffer in = ByteBuffer.wrap(encoded);
    return new Ack(in.getLong(), in.getLong(), in.getInt(), in.getInt());
  }

  /** Splits a payload into at least one chunk, preserving byte order. */
  public static List<byte[]> chunks(byte[] payload, int chunkSize) {
    Objects.requireNonNull(payload, "payload");
    if (chunkSize <= 0) {
      throw new IllegalArgumentException("chunkSize must be positive");
    }
    int count = Math.max(1, (payload.length + chunkSize - 1) / chunkSize);
    List<byte[]> result = new ArrayList<>(count);
    for (int index = 0; index < count; index++) {
      int from = index * chunkSize;
      int to = Math.min(payload.length, from + chunkSize);
      result.add(java.util.Arrays.copyOfRange(payload, from, to));
    }
    return result;
  }
}
