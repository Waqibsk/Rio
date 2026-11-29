package com.protocol;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Incremental decoder for frames arriving in arbitrary chunks (socket or file
 * reads).
 */
public final class FrameDecoder {
  private final FrameCodec codec;
  private byte[] pending = new byte[128];
  private int size;

  public FrameDecoder() {
    this(new FrameCodec());
  }

  public FrameDecoder(FrameCodec codec) {
    this.codec = Objects.requireNonNull(codec, "codec");
  }

  /** Appends bytes and returns every frame that became complete. */
  public List<Frame> accept(ByteBuffer in) {
    Objects.requireNonNull(in, "in");
    int incoming = in.remaining();
    ensureCapacity(incoming);
    in.get(pending, size, incoming);
    size += incoming;

    List<Frame> frames = new ArrayList<>();
    while (size >= FrameCodec.HEADER_BYTES) {
      ByteBuffer view = ByteBuffer.wrap(pending, 0, size);
      Frame frame;
      try {
        frame = codec.decode(view);
      } catch (IncompleteFrameException e) {
        break;
      }
      frames.add(frame);
      int consumed = view.position();
      size -= consumed;
      System.arraycopy(pending, consumed, pending, 0, size);
    }
    return frames;
  }

  public List<Frame> accept(byte[] bytes) {
    return accept(ByteBuffer.wrap(bytes));
  }

  /** Number of bytes buffered that do not yet form a complete frame. */
  public int pendingBytes() {
    return size;
  }

  public void reset() {
    size = 0;
  }

  private void ensureCapacity(int extra) {
    int required = size + extra;
    if (required <= pending.length) {
      return;
    }
    int capacity = Math.max(required, pending.length * 2);
    byte[] grown = new byte[capacity];
    System.arraycopy(pending, 0, grown, 0, size);
    pending = grown;
  }
}
