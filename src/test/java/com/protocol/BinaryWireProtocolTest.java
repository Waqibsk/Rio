package com.protocol;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class BinaryWireProtocolTest {
  @Test
  void frameRoundTripsWithExpectedHeaderLayout() {
    byte[] payload = "hello delta".getBytes(StandardCharsets.UTF_8);
    byte[] encoded = BinaryWireProtocol.encode(new Frame(MessageType.DELTA, Compression.NONE, payload));

    assertEquals(FrameCodec.HEADER_BYTES + payload.length, encoded.length);
    ByteBuffer header = ByteBuffer.wrap(encoded, 0, FrameCodec.HEADER_BYTES);
    assertEquals(FrameCodec.MAGIC, header.getInt(0));
    assertEquals(FrameCodec.VERSION, header.get(4));
    assertEquals((byte) MessageType.DELTA.id(), header.get(5));
    assertEquals(payload.length, header.getInt(6));

    Frame decoded = BinaryWireProtocol.decode(encoded);
    assertEquals(MessageType.DELTA, decoded.type());
    assertEquals(Compression.NONE, decoded.compression());
    assertArrayEquals(payload, decoded.payload());
  }

  @Test
  void payloadCorruptionFailsCrc() {
    byte[] encoded = BinaryWireProtocol.encode(Frame.delta("payload".getBytes(StandardCharsets.UTF_8)));
    encoded[FrameCodec.HEADER_BYTES] ^= 0x01;

    assertThrows(ProtocolException.class, () -> BinaryWireProtocol.decode(encoded));
  }

  @Test
  void headerCorruptionFailsCrc() {
    byte[] encoded = BinaryWireProtocol.encode(Frame.delta("payload".getBytes(StandardCharsets.UTF_8)));
    encoded[5] = (byte) ((Compression.NONE.id() << 4) | MessageType.ACK.id());

    assertThrows(ProtocolException.class, () -> BinaryWireProtocol.decode(encoded));
  }

  @Test
  void badMagicAndUnknownTypesAreRejected() {
    byte[] badMagic = BinaryWireProtocol.encode(Frame.ack(new byte[] { 1 }));
    badMagic[0] ^= 0x01;
    assertThrows(ProtocolException.class, () -> BinaryWireProtocol.decode(badMagic));

    byte[] badType = BinaryWireProtocol.encode(Frame.ack(new byte[] { 1 }));
    badType[5] = (byte) ((Compression.NONE.id() << 4) | 0x0F);
    assertThrows(ProtocolException.class, () -> BinaryWireProtocol.decode(badType));
  }

  @Test
  void incompleteFrameDoesNotConsumeTheBuffer() {
    byte[] encoded = BinaryWireProtocol.encode(Frame.delta(new byte[] { 1, 2, 3 }));
    ByteBuffer partial = ByteBuffer.wrap(Arrays.copyOf(encoded, 5));

    assertThrows(IncompleteFrameException.class, () -> BinaryWireProtocol.decode(partial));
    assertEquals(0, partial.position());
  }

  @Test
  void streamingDecoderHandlesArbitrarilySplitFrames() {
    byte[] first = BinaryWireProtocol.encode(Frame.delta("first".getBytes(StandardCharsets.UTF_8)));
    byte[] second = BinaryWireProtocol.encode(Frame.ack("ack".getBytes(StandardCharsets.UTF_8)));
    ByteArrayOutputStream merged = new ByteArrayOutputStream();
    merged.writeBytes(first);
    merged.writeBytes(second);
    byte[] all = merged.toByteArray();

    FrameDecoder decoder = new FrameDecoder();
    List<Frame> frames = new ArrayList<>();
    for (int offset = 0; offset < all.length; offset += 3) {
      frames.addAll(decoder.accept(Arrays.copyOfRange(all, offset, Math.min(offset + 3, all.length))));
    }

    assertEquals(2, frames.size());
    assertEquals(0, decoder.pendingBytes());
    assertArrayEquals("first".getBytes(StandardCharsets.UTF_8), frames.get(0).payload());
    assertEquals(MessageType.ACK, frames.get(1).type());
    assertArrayEquals("ack".getBytes(StandardCharsets.UTF_8), frames.get(1).payload());
  }

  @Test
  void allCompressionModesRoundTrip() {
    byte[] payload = "delta-delta-delta-".repeat(40).getBytes(StandardCharsets.UTF_8);
    for (Compression compression : Compression.values()) {
      byte[] encoded = BinaryWireProtocol.encode(new Frame(MessageType.SNAPSHOT, compression, payload));
      Frame decoded = BinaryWireProtocol.decode(encoded);

      assertEquals(compression, decoded.compression());
      assertArrayEquals(payload, decoded.payload());
      if (compression != Compression.NONE) {
        assertTrue(encoded.length < FrameCodec.HEADER_BYTES + payload.length,
            compression + " should shrink repetitive payloads");
      }
    }
  }
}
