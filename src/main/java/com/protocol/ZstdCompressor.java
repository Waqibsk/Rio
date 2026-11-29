package com.protocol;

import com.github.luben.zstd.Zstd;

/** Zstandard compressor with a configurable compression level. */
public final class ZstdCompressor implements PayloadCompressor {
  private final int level;

  public ZstdCompressor() {
    this(3);
  }

  public ZstdCompressor(int level) {
    this.level = level;
  }

  @Override
  public byte[] compress(byte[] input) {
    return Zstd.compress(input, level);
  }

  @Override
  public byte[] decompress(byte[] compressed, int originalLength) {
    byte[] output = new byte[originalLength];
    long size = Zstd.decompressByteArray(output, 0, output.length, compressed, 0, compressed.length);
    if (Zstd.isError(size) || size != originalLength) {
      throw new ProtocolException("Invalid ZSTD payload: decoded " + size + " bytes, expected " + originalLength);
    }
    return output;
  }
}
