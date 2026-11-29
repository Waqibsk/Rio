package com.protocol;

import java.io.ByteArrayOutputStream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/** JDK-only compressor built on {@link Deflater}/{@link Inflater}. */
public final class DeflaterCompressor implements PayloadCompressor {
  private final int level;

  public DeflaterCompressor() {
    this(Deflater.DEFAULT_COMPRESSION);
  }

  public DeflaterCompressor(int level) {
    if (level != Deflater.DEFAULT_COMPRESSION && (level < 0 || level > 9)) {
      throw new IllegalArgumentException("Invalid deflate level: " + level);
    }
    this.level = level;
  }

  @Override
  public byte[] compress(byte[] input) {
    Deflater deflater = new Deflater(level);
    try {
      deflater.setInput(input);
      deflater.finish();
      ByteArrayOutputStream out = new ByteArrayOutputStream(input.length);
      byte[] buffer = new byte[4096];
      while (!deflater.finished()) {
        int written = deflater.deflate(buffer);
        if (written == 0) {
          break;
        }
        out.write(buffer, 0, written);
      }
      return out.toByteArray();
    } finally {
      deflater.end();
    }
  }

  @Override
  public byte[] decompress(byte[] compressed, int originalLength) {
    Inflater inflater = new Inflater();
    try {
      inflater.setInput(compressed);
      byte[] out = new byte[originalLength];
      int written = 0;
      while (written < originalLength) {
        int count = inflater.inflate(out, written, originalLength - written);
        if (count > 0) {
          written += count;
          continue;
        }
        if (inflater.finished()) {
          throw new ProtocolException("DEFLATE payload ended before " + originalLength + " bytes");
        }
        if (inflater.needsInput() || inflater.needsDictionary()) {
          throw new ProtocolException("Truncated DEFLATE payload");
        }
        break;
      }
      return out;
    } catch (DataFormatException e) {
      throw new ProtocolException("Invalid DEFLATE payload", e);
    } finally {
      inflater.end();
    }
  }
}
