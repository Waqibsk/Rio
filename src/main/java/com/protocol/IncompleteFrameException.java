package com.protocol;

/**
 * A frame is syntactically valid so far, but more bytes are needed to finish
 * it.
 */

public final class IncompleteFrameException extends ProtocolException {
  private final int needed;
  private final int available;

  public IncompleteFrameException(int needed, int available) {
    super("Incomplete frame: need " + needed + " bytes, have " + available);
    this.needed = needed;
    this.available = available;
  }

  public int needed() {
    return needed;
  }

  public int available() {
    return available;
  }
}
