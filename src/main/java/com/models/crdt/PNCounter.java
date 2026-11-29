package com.models.crdt;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import com.models.CanonicalState;

public class PNCounter implements DeltaCRDT<PNCounter> {
  private final String nodeId;
  private final Map<String, Long> pMap = new HashMap<>();
  private final Map<String, Long> nMap = new HashMap<>();

  public PNCounter(String nodeId) {
    this.nodeId = nodeId;
  }

  public String nodeId() {
    return nodeId;
  }

  public static PNCounter fromState(String nodeId, Map<String, Long> pMap, Map<String, Long> nMap) {
    PNCounter counter = new PNCounter(nodeId);
    counter.pMap.putAll(pMap);
    counter.nMap.putAll(nMap);
    return counter;
  }

  public void printMaps() {
    System.out.println("PNCounter[" + nodeId + "] pMap=" + pMap + ", nMap=" + nMap);
  }

  public PNCounter increment(long delta) {
    if (delta < 0) {
      throw new IllegalArgumentException("Increment delta must be non-negative; use decrement() instead.");
    }
    if (delta == 0)
      return emptyDelta();

    long newVal = pMap.getOrDefault(nodeId, 0L) + delta;
    pMap.put(nodeId, newVal);

    PNCounter deltaState = emptyDelta();
    deltaState.pMap.put(this.nodeId, newVal);
    return deltaState;
  }

  public PNCounter decrement(long delta) {
    if (delta < 0) {
      throw new IllegalArgumentException("Decrement delta must be non-negative.");
    }
    if (delta == 0)
      return emptyDelta();

    long newVal = nMap.getOrDefault(nodeId, 0L) + delta;
    nMap.put(nodeId, newVal);

    PNCounter deltaState = emptyDelta();
    deltaState.nMap.put(this.nodeId, newVal);
    return deltaState;
  }

  @Override
  public void join(PNCounter other) {
    if (other == null || other.isEmpty())
      return;

    other.pMap.forEach((id, count) -> this.pMap.merge(id, count, Math::max));
    other.nMap.forEach((id, count) -> this.nMap.merge(id, count, Math::max));
  }

  @Override
  public boolean isEmpty() {
    return pMap.isEmpty() && nMap.isEmpty();
  }

  public long value() {
    long pSum = pMap.values().stream().mapToLong(Long::longValue).sum();
    long nSum = nMap.values().stream().mapToLong(Long::longValue).sum();
    return pSum - nSum;
  }

  public String canonicalState() {
    return "p=" + CanonicalState.longs(pMap) + ",n=" + CanonicalState.longs(nMap);
  }

  public PNCounter emptyDelta() {
    return new PNCounter(this.nodeId);
  }

  public Map<String, Long> getPMap() {
    return Collections.unmodifiableMap(pMap);
  }

  public Map<String, Long> getNMap() {
    return Collections.unmodifiableMap(nMap);
  }
}
