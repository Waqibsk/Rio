package com.protocol;

/** Message kinds carried in the low nibble of a frame's type byte. */
public enum MessageType {
  DELTA(0x1),
  SNAPSHOT(0x2),
  ACK(0x3),
  PING(0x4);

  private final int id;

  MessageType(int id) {
    this.id = id;
  }

  public int id() {
    return id;
  }

  public static MessageType fromId(int id) {
    for (MessageType type : values()) {
      if (type.id == id) {
        return type;
      }
    }
    throw new ProtocolException("Unknown message type id: " + id);
  }
}
