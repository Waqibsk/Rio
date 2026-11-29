package com.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MetricsTest {
  @Test
  void tracksLagAndPublishesJson() {
    Metrics metrics = new Metrics();
    metrics.sessionOpened();
    metrics.frameReceived();
    metrics.frameRelayed(42);
    metrics.frameThrottled();
    metrics.frameDropped();
    metrics.recordSyncLagNanos(2_000_000);
    metrics.recordSyncLagNanos(6_000_000);

    Metrics.MetricsSnapshot snapshot = metrics.snapshot();
    assertEquals(1, snapshot.activeSessions());
    assertEquals(1, snapshot.framesReceived());
    assertEquals(1, snapshot.framesRelayed());
    assertEquals(42, snapshot.bytesRelayed());
    assertEquals(1, snapshot.throttledFrames());
    assertEquals(1, snapshot.droppedFrames());
    assertEquals(4, snapshot.averageSyncLagMillis());
    assertEquals(6, snapshot.maxSyncLagMillis());

    String json = snapshot.toJson();
    assertTrue(json.contains("\"activeSessions\":1"));
    assertTrue(json.contains("\"throttledFrames\":1"));
    assertTrue(json.contains("\"droppedFrames\":1"));
    assertTrue(json.contains("\"averageSyncLagMillis\":4"));

    metrics.sessionClosed();
    assertEquals(0, metrics.snapshot().activeSessions());
  }
}
