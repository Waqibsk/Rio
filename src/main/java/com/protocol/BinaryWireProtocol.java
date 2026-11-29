package com.protocol;

import java.nio.ByteBuffer;

/**
 * Entry point for the binary wire protocol. Provides a shared codec so callers
 * can encode/decode frames without managing codec instances, while
 * {@link FrameCodec} remains available for custom compression registries.
 */
public final class BinaryWireProtocol {
  public static final int MAGIC = FrameCodec.MAGIC;
  public static final byte VERSION = FrameCodec.VERSION;
  public static final int HEADER_BYTES = FrameCodec.HEADER_BYTES;
  public static final int MAX_PAYLOAD_BYTES = FrameCodec.MAX_PAYLOAD_BYTES;

  private static final FrameCodec DEFAULT_CODEC = new FrameCodec();

  private BinaryWireProtocol() {
  }

  public static FrameCodec codec() {
    return DEFAULT_CODEC;
  }

  public static byte[] encode(Frame frame) {
    return DEFAULT_CODEC.encode(frame);
  }

  public static Frame decode(byte[] encoded) {
    return DEFAULT_CODEC.decode(ByteBuffer.wrap(encoded));
  }

  public static Frame decode(ByteBuffer buffer) {
    return DEFAULT_CODEC.decode(buffer);
  }
}
