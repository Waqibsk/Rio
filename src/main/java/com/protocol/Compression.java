package com.protocol;

/** Compression algorithms carried in the high nibble of a frame's type byte. */
public enum Compression {
  NONE(0),
  DEFLATE(1),
  LZ4(2),
  ZSTD(3);

  private final int id;

  Compression(int id) {
    this.id = id;
  }

  public int id() {
    return id;
  }

  public static Compression fromId(int id) {
    for (Compression compression : values()) {
      if (compression.id == id) {
        return compression;
      }
    }
    throw new ProtocolException("Unknown compression id: " + id);
  }
}
