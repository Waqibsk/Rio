package com.protocol;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Codec for the binary frame:
 *
 * <pre>
 * [Magic:4][Version:1][MsgType:1][PayloadLength:4][CRC32:4][Payload:N]
 * </pre>
 *
 * All integers are big-endian. The type byte packs the message type in the low
 * nibble and the compression algorithm in the high nibble. {@code PayloadLength}
 * is the number of stored bytes; when compression is used the stored bytes are
 * {@code [originalLength:4][compressed bytes]}. The CRC32 covers everything
 * after the magic except its own field: Version, MsgType, PayloadLength and
 * Payload.
 */
public final class FrameCodec {
  public static final int MAGIC = 0x52494F46; // "RIOF"
  public static final byte VERSION = 1;
  public static final int HEADER_BYTES = 14;
  public static final int MAX_PAYLOAD_BYTES = 64 * 1024 * 1024;

  private static final int MAGIC_OFFSET = 0;
  private static final int VERSION_OFFSET = 4;
  private static final int TYPE_OFFSET = 5;
  private static final int LENGTH_OFFSET = 6;
  private static final int CRC_OFFSET = 10;
  private static final int CRC_COVERED_HEADER_BYTES = 6; // version + type + length
  private static final PayloadCompressor IDENTITY = new PayloadCompressor() {
    @Override
    public byte[] compress(byte[] input) {
      return input;
    }

    @Override
    public byte[] decompress(byte[] compressed, int originalLength) {
      return compressed;
    }
  };

  private final Map<Compression, PayloadCompressor> compressors;
  private final int maxPayloadBytes;

  public FrameCodec() {
    this(Map.of(
        Compression.NONE, IDENTITY,
        Compression.DEFLATE, new DeflaterCompressor(),
        Compression.LZ4, new Lz4Compressor(),
        Compression.ZSTD, new ZstdCompressor()));
  }

  public FrameCodec(Map<Compression, PayloadCompressor> compressors) {
    this(MAX_PAYLOAD_BYTES, compressors);
  }

  public FrameCodec(int maxPayloadBytes, Map<Compression, PayloadCompressor> compressors) {
    Objects.requireNonNull(compressors, "compressors");
    if (maxPayloadBytes < 0) {
      throw new IllegalArgumentException("maxPayloadBytes must be non-negative");
    }
    this.compressors = Map.copyOf(compressors);
    if (!this.compressors.containsKey(Compression.NONE)) {
      throw new IllegalArgumentException("A compressor for Compression.NONE is required");
    }
    this.maxPayloadBytes = maxPayloadBytes;
  }

  public int maxPayloadBytes() {
    return maxPayloadBytes;
  }

  /** Encodes a frame into exactly {@code HEADER_BYTES + storedPayload} bytes. */
  public byte[] encode(Frame frame) {
    Objects.requireNonNull(frame, "frame");
    byte[] raw = frame.payload();
    if (raw.length > maxPayloadBytes) {
      throw new ProtocolException("Payload too large: " + raw.length + " > " + maxPayloadBytes);
    }

    byte[] stored;
    if (frame.compression() == Compression.NONE) {
      stored = raw;
    } else {
      byte[] compressed = compressor(frame.compression()).compress(raw);
      if (compressed.length > maxPayloadBytes - Integer.BYTES) {
        throw new ProtocolException("Compressed payload too large: " + compressed.length);
      }
      stored = ByteBuffer.allocate(Integer.BYTES + compressed.length)
          .putInt(raw.length)
          .put(compressed)
          .array();
    }

    ByteBuffer out = ByteBuffer.allocate(HEADER_BYTES + stored.length);
    out.putInt(MAGIC)
        .put(VERSION)
        .put(packType(frame.type(), frame.compression()))
        .putInt(stored.length);

    CRC32 crc = new CRC32();
    crc.update(out.array(), VERSION_OFFSET, CRC_COVERED_HEADER_BYTES);
    crc.update(stored);
    out.putInt((int) crc.getValue());
    out.put(stored);
    return out.array();
  }

  /**
   * Decodes one frame from {@code in}, advancing its position by exactly the
   * frame length. A short buffer is left untouched and raises
   * {@link IncompleteFrameException} so callers can wait for more bytes.
   */
  public Frame decode(ByteBuffer in) {
    Objects.requireNonNull(in, "in");
    ByteBuffer view = in.slice().order(ByteOrder.BIG_ENDIAN);
    if (view.remaining() < HEADER_BYTES) {
      throw new IncompleteFrameException(HEADER_BYTES, view.remaining());
    }

    int magic = view.getInt(MAGIC_OFFSET);
    if (magic != MAGIC) {
      throw new ProtocolException(String.format("Bad frame magic: 0x%08X", magic));
    }
    int version = Byte.toUnsignedInt(view.get(VERSION_OFFSET));
    if (version != VERSION) {
      throw new ProtocolException("Unsupported frame version: " + version);
    }
    int packed = Byte.toUnsignedInt(view.get(TYPE_OFFSET));
    MessageType type = MessageType.fromId(packed & 0x0F);
    Compression compression = Compression.fromId((packed >>> 4) & 0x0F);
    int storedLength = checkedLength(view.getInt(LENGTH_OFFSET));

    int frameLength = HEADER_BYTES + storedLength;
    if (view.remaining() < frameLength) {
      throw new IncompleteFrameException(frameLength, view.remaining());
    }

    int storedCrc = view.getInt(CRC_OFFSET);
    byte[] stored = new byte[storedLength];
    view.position(HEADER_BYTES);
    view.get(stored);

    ByteBuffer crcBytes = in.duplicate();
    crcBytes.position(in.position() + VERSION_OFFSET);
    byte[] covered = new byte[CRC_COVERED_HEADER_BYTES];
    crcBytes.get(covered);
    CRC32 crc = new CRC32();
    crc.update(covered);
    crc.update(stored);
    if ((int) crc.getValue() != storedCrc) {
      throw new ProtocolException("CRC32 mismatch");
    }

    byte[] payload;
    if (compression == Compression.NONE) {
      payload = stored;
    } else {
      if (storedLength < Integer.BYTES) {
        throw new ProtocolException("Compressed payload is missing its length prefix");
      }
      ByteBuffer prefix = ByteBuffer.wrap(stored).order(ByteOrder.BIG_ENDIAN);
      int originalLength = checkedLength(prefix.getInt());
      byte[] compressed = new byte[storedLength - Integer.BYTES];
      prefix.get(compressed);
      payload = compressor(compression).decompress(compressed, originalLength);
    }

    in.position(in.position() + frameLength);
    return new Frame(type, compression, payload);
  }

  public Frame decode(byte[] encoded) {
    return decode(ByteBuffer.wrap(encoded));
  }

  /** Validates a header and returns its stored payload length without consuming {@code in}. */
  public int storedLength(ByteBuffer in) {
    ByteBuffer view = in.slice().order(ByteOrder.BIG_ENDIAN);
    if (view.remaining() < HEADER_BYTES) {
      throw new IncompleteFrameException(HEADER_BYTES, view.remaining());
    }
    if (view.getInt(MAGIC_OFFSET) != MAGIC) {
      throw new ProtocolException("Bad frame magic");
    }
    int version = Byte.toUnsignedInt(view.get(VERSION_OFFSET));
    if (version != VERSION) {
      throw new ProtocolException("Unsupported frame version: " + version);
    }
    int packed = Byte.toUnsignedInt(view.get(TYPE_OFFSET));
    MessageType.fromId(packed & 0x0F);
    Compression.fromId((packed >>> 4) & 0x0F);
    return checkedLength(view.getInt(LENGTH_OFFSET));
  }

  private int checkedLength(int length) {
    if (length < 0 || length > maxPayloadBytes) {
      throw new ProtocolException("Invalid payload length: " + length);
    }
    return length;
  }

  private byte packType(MessageType type, Compression compression) {
    return (byte) ((compression.id() << 4) | (type.id() & 0x0F));
  }

  private PayloadCompressor compressor(Compression compression) {
    PayloadCompressor compressor = compressors.get(compression);
    if (compressor == null) {
      throw new ProtocolException("No compressor registered for " + compression);
    }
    return compressor;
  }
}
