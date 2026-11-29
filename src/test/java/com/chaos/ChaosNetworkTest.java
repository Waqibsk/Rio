package com.chaos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

class ChaosNetworkTest {
  @Test
  void latencyDelaysButDoesNotLoseDelivery() throws Exception {
    try (ChaosNetwork network = new ChaosNetwork(1)) {
      AtomicInteger received = new AtomicInteger();
      network.register("b", bytes -> received.incrementAndGet());
      network.setLatency(150);

      network.send("a", "b", new byte[] { 1 });
      assertEquals(0, received.get());
      awaitUntil(() -> received.get() == 1, 1000, "latent delivery");
      assertEquals(1, network.stats().packetsDelivered());
      assertEquals(0, network.stats().packetsDropped());
    }
  }

  @Test
  void lossAndPartitionDropPacketsAndHealingRestoresDelivery() throws Exception {
    try (ChaosNetwork network = new ChaosNetwork(2)) {
      AtomicInteger received = new AtomicInteger();
      network.register("b", bytes -> received.incrementAndGet());

      network.setLossRate(1.0);
      network.send("a", "b", new byte[] { 1 });
      assertEquals(0, received.get());
      assertTrue(network.stats().packetsDropped() >= 1);

      network.setLossRate(0);
      network.partition(List.of("a"), List.of("b"));
      network.send("a", "b", new byte[] { 2 });
      assertEquals(0, received.get());

      network.heal();
      network.send("a", "b", new byte[] { 3 });
      awaitUntil(() -> received.get() == 1, 1000, "delivery after heal");
    }
  }

  /** The reset cancels an in-flight packet before its scheduled delivery. */
  @Test
  void resetCancelsInFlightPackets() throws Exception {
    try (ChaosNetwork network = new ChaosNetwork(3)) {
      AtomicInteger received = new AtomicInteger();
      network.register("b", bytes -> received.incrementAndGet());
      network.setLatency(200);

      network.send("a", "b", new byte[] { 1 });
      network.reset("a", "b");
      Thread.sleep(80);

      assertEquals(0, received.get());
      assertEquals(1, network.stats().resets());

      Thread.sleep(200);
      assertEquals(0, received.get());
      assertTrue(network.stats().packetsDropped() >= 1);
    }
  }

  /** A 300-byte payload at 100 B/s should not arrive immediately. */
  @Test
  void bandwidthCapAddsDelayForBursts() throws Exception {
    try (ChaosNetwork network = new ChaosNetwork(4)) {
      AtomicInteger received = new AtomicInteger();
      network.register("b", bytes -> received.incrementAndGet());
      network.setBandwidth(100);

      byte[] payload = new byte[300];
      network.send("a", "b", payload);
      Thread.sleep(100);
      assertEquals(0, received.get());
      awaitUntil(() -> received.get() == 1, 2000, "bandwidth-shaped delivery");
    }
  }

  private static void awaitUntil(BooleanSupplier condition, long timeoutMillis, String description)
      throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
    while (!condition.getAsBoolean()) {
      if (System.nanoTime() >= deadline) {
        fail("Timed out waiting for " + description);
      }
      Thread.sleep(5);
    }
  }
}
