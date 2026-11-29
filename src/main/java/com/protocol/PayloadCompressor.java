package com.protocol;

/**
 * Pluggable payload compression. The frame codec prepends the uncompressed
 * length to the compressed bytes, so implementations only need to turn a byte
 * array into bytes and back given that length.
 */
public interface PayloadCompressor {
  byte[] compress(byte[] input);

  byte[] decompress(byte[] compressed, int originalLength);

  default int maxCompressedLength(int inputLength) {
    return inputLength + (inputLength >> 3) + 64;
  }
}
