package com.models.crdt;

import com.models.CanonicalState;

public class LWWRegister<V> implements DeltaCRDT<LWWRegister<V>> {
  private final String nodeId;
  private V value;
  private long timestamp;
  private String writerId;

  public LWWRegister(String nodeId) {
    this.nodeId = nodeId;
    this.timestamp = -1L;
  }

  public String nodeId() {
    return nodeId;
  }

  public long timestamp() {
    return timestamp;
  }

  public String writerId() {
    return writerId;
  }

  public static LWWRegister<String> fromStringState(String nodeId, String value,
      long timestamp, String writerId) {
    LWWRegister<String> register = new LWWRegister<>(nodeId);
    register.value = value;
    register.timestamp = timestamp;
    register.writerId = writerId;
    return register;
  }

  public LWWRegister<V> set(V newValue, long currentTimestamp) {
    if (shouldOverwrite(currentTimestamp, this.nodeId)) {
      this.value = newValue;
      this.timestamp = currentTimestamp;
      this.writerId = this.nodeId;
    }

    LWWRegister<V> delta = new LWWRegister<>(this.nodeId);
    delta.value = newValue;
    delta.timestamp = currentTimestamp;
    delta.writerId = this.nodeId;
    return delta;
  }

  @Override
  public void join(LWWRegister<V> delta) {
    if (delta.isEmpty())
      return;
    if (shouldOverwrite(delta.timestamp, delta.writerId)) {
      this.value = delta.value;
      this.timestamp = delta.timestamp;
      this.writerId = delta.writerId;
    }
  }

  private boolean shouldOverwrite(long incomingTs, String incomingWriter) {
    if (incomingTs > this.timestamp)
      return true;
    if (incomingTs == this.timestamp && incomingWriter != null) {
      return this.writerId == null || incomingWriter.compareTo(this.writerId) > 0;
    }
    return false;
  }

  @Override
  public boolean isEmpty() {
    return timestamp == -1L;
  }

  public String canonicalState() {
    return "value=" + CanonicalState.object(value)
        + ",timestamp=" + timestamp
        + ",writer=" + CanonicalState.string(writerId);
  }

  public V get() {
    return value;
  }
}
