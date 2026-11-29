package com.sync;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.protocol.ProtocolException;

class SyncProtocolTest {
  @Test
  void handshakeCarriesClientId() {
    byte[] handshake = SyncProtocol.handshake(42L);
    assertEquals(42L, SyncProtocol.clientId(handshake));
    assertEquals(7L, SyncProtocol.clientId(SyncProtocol.sessionId(7L)));
    assertThrows(ProtocolException.class, () -> SyncProtocol.clientId(new byte[4]));
  }

  /** Mutates the encoded buffer to verify the decoded record holds a copy. */
  @Test
  void envelopeRoundTripsWithDefensiveCopy() {
    byte[] chunk = "payload".getBytes(StandardCharsets.UTF_8);
    byte[] encoded = SyncProtocol.encodeEnvelope(9L, 3L, 1, 2, chunk);
    SyncProtocol.Envelope envelope = SyncProtocol.decodeEnvelope(encoded);
    encoded[SyncProtocol.ENVELOPE_BYTES] ^= 0x01;

    assertEquals(9L, envelope.sessionId());
    assertEquals(3L, envelope.sequence());
    assertEquals(1, envelope.chunkIndex());
    assertEquals(2, envelope.chunkCount());
    assertArrayEquals(chunk, envelope.chunk());
  }

  @Test
  void malformedEnvelopesAreRejected() {
    assertThrows(ProtocolException.class,
        () -> SyncProtocol.decodeEnvelope(new byte[SyncProtocol.ENVELOPE_BYTES - 1]));
    assertThrows(ProtocolException.class,
        () -> SyncProtocol.decodeEnvelope(SyncProtocol.encodeEnvelope(1, 1, 2, 2, new byte[0])));
    assertThrows(ProtocolException.class,
        () -> SyncProtocol.decodeEnvelope(SyncProtocol.encodeEnvelope(1, 1, 0, 0, new byte[0])));
  }

  @Test
  void chunksPreservePayloadInOrder() {
    byte[] payload = "0123456789".getBytes(StandardCharsets.UTF_8);
    List<byte[]> chunks = SyncProtocol.chunks(payload, 4);
    assertEquals(3, chunks.size());

    byte[] rebuilt = new byte[payload.length];
    int offset = 0;
    for (int index = 0; index < chunks.size(); index++) {
      System.arraycopy(chunks.get(index), 0, rebuilt, offset, chunks.get(index).length);
      offset += chunks.get(index).length;
    }
    assertArrayEquals(payload, rebuilt);
    assertEquals(1, SyncProtocol.chunks(new byte[0], 4).size());
  }

  @Test
  void ackRoundTrips() {
    SyncProtocol.Ack ack = new SyncProtocol.Ack(5L, 7L, 3, 2);
    SyncProtocol.Ack decoded = SyncProtocol.decodeAck(SyncProtocol.encodeAck(ack));
    assertEquals(ack, decoded);
    assertThrows(ProtocolException.class, () -> SyncProtocol.decodeAck(new byte[4]));
  }
}
