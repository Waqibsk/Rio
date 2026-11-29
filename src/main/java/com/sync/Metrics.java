package com.sync;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** Lock-free counters and sync-lag samples exposed by the health endpoint. */
public final class Metrics {
  private final AtomicInteger activeSessions = new AtomicInteger();
  private final LongAdder acceptedSessions = new LongAdder();
  private final LongAdder rejectedSessions = new LongAdder();
  private final LongAdder framesReceived = new LongAdder();
  private final LongAdder framesRelayed = new LongAdder();
  private final LongAdder throttledFrames = new LongAdder();
  private final LongAdder droppedFrames = new LongAdder();
  private final LongAdder bytesRelayed = new LongAdder();
  private final LongAdder syncLagNanosSum = new LongAdder();
  private final LongAdder syncLagSamples = new LongAdder();
  private final AtomicLong maxSyncLagNanos = new AtomicLong();

  public void sessionOpened() {
    activeSessions.incrementAndGet();
    acceptedSessions.increment();
  }

  public void sessionClosed() {
    activeSessions.decrementAndGet();
  }

  public void sessionRejected() {
    rejectedSessions.increment();
  }

  public void frameReceived() {
    framesReceived.increment();
  }

  public void frameRelayed(int encodedBytes) {
    framesRelayed.increment();
    bytesRelayed.add(encodedBytes);
  }

  public void frameThrottled() {
    throttledFrames.increment();
  }

  public void frameDropped() {
    droppedFrames.increment();
  }

  /** Records the time from frame arrival to completed fan-out, in nanoseconds. */
  public void recordSyncLagNanos(long nanos) {
    long value = Math.max(0, nanos);
    syncLagNanosSum.add(value);
    syncLagSamples.increment();
    maxSyncLagNanos.accumulateAndGet(value, Math::max);
  }

  public long averageSyncLagMillis() {
    return snapshot().averageSyncLagMillis();
  }

  public MetricsSnapshot snapshot() {
    long samples = syncLagSamples.sum();
    long averageMillis = samples == 0
        ? 0
        : (long) (syncLagNanosSum.sum() / (double) samples / 1_000_000.0);
    return new MetricsSnapshot(
        activeSessions.get(),
        acceptedSessions.sum(),
        rejectedSessions.sum(),
        framesReceived.sum(),
        framesRelayed.sum(),
        throttledFrames.sum(),
        droppedFrames.sum(),
        bytesRelayed.sum(),
        averageMillis,
        maxSyncLagNanos.get() / 1_000_000);
  }

  /** Point-in-time view of the relay, also used to render health JSON. */
  public record MetricsSnapshot(
      int activeSessions,
      long acceptedSessions,
      long rejectedSessions,
      long framesReceived,
      long framesRelayed,
      long throttledFrames,
      long droppedFrames,
      long bytesRelayed,
      long averageSyncLagMillis,
      long maxSyncLagMillis) {

    public String toJson() {
      return String.format(Locale.ROOT,
          "{\"activeSessions\":%d,\"acceptedSessions\":%d,\"rejectedSessions\":%d,"
              + "\"framesReceived\":%d,\"framesRelayed\":%d,\"throttledFrames\":%d,"
              + "\"droppedFrames\":%d,\"bytesRelayed\":%d,"
              + "\"averageSyncLagMillis\":%d,\"maxSyncLagMillis\":%d}",
          activeSessions, acceptedSessions, rejectedSessions, framesReceived, framesRelayed,
          throttledFrames, droppedFrames, bytesRelayed, averageSyncLagMillis, maxSyncLagMillis);
    }
  }
}
