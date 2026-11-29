package com.protocol;

import java.util.Arrays;

import net.jpountz.lz4.LZ4Compressor;
import net.jpountz.lz4.LZ4Factory;
import net.jpountz.lz4.LZ4SafeDecompressor;

/** LZ4 compressor. */
public final class Lz4Compressor implements PayloadCompressor {
  private final LZ4Compressor compressor;
  private final LZ4SafeDecompressor decompressor;

  public Lz4Compressor() {
    LZ4Factory factory = LZ4Factory.fastestInstance();
    this.compressor = factory.fastCompressor();
    this.decompressor = factory.safeDecompressor();
  }

  @Override
  public byte[] compress(byte[] input) {
    byte[] output = new byte[compressor.maxCompressedLength(input.length)];
    int length = compressor.compress(input, output);
    return Arrays.copyOf(output, length);
  }

  @Override
  public byte[] decompress(byte[] compressed, int originalLength) {
    byte[] output = new byte[originalLength];
    int written = decompressor.decompress(compressed, output);
    if (written != originalLength) {
      throw new ProtocolException("LZ4 payload decoded to " + written + " bytes, expected " + originalLength);
    }
    return output;
  }

  @Override
  public int maxCompressedLength(int inputLength) {
    return compressor.maxCompressedLength(inputLength);
  }
}
