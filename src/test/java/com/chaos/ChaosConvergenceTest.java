package com.chaos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class ChaosConvergenceTest {
  @Test
  void partitionsLossLatencyBandwidthAndResetStillConverge() throws Exception {
    try (ChaosNetwork network = new ChaosNetwork(2_026_112_9L)) {
      List<ChaosNode> nodes = List.of(
          new ChaosNode("n1", network),
          new ChaosNode("n2", network),
          new ChaosNode("n3", network),
          new ChaosNode("n4", network));
      try {
        network.partition(List.of("n1", "n2"), List.of("n3", "n4"));

        nodes.get(0).increment(3);
        nodes.get(1).increment(5);
        nodes.get(0).add("left");
        nodes.get(1).add("left-2");
        nodes.get(0).set("left");

        nodes.get(2).increment(7);
        nodes.get(3).increment(11);
        nodes.get(2).add("right");
        nodes.get(3).add("right-2");
        nodes.get(2).set("right");
        nodes.get(3).set("right-later");

        assertNotEquals(nodes.get(0).state(), nodes.get(2).state(), "partition should cause divergence");

        network.setLatency(5);
        network.setLossRate(0.2);
        network.setBandwidth(4096);
        network.heal();
        network.reset("n1", "n3");

        awaitConvergence(nodes, network, 5000);

        Set<ChaosNode.State> states = nodes.stream()
            .map(ChaosNode::state)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        assertEquals(1, states.size(), "all replicas must end in the same state: " + states);
        ChaosNode.State winner = states.iterator().next();
        assertEquals(26, winner.counterValue(), "partition-local increments must all be merged");
        assertTrue(winner.register().contains("right-later"), "LWW should pick the newest write");

        ChaosNetwork.ChaosStats stats = network.stats();
        assertTrue(stats.packetsDropped() > 0, "chaos should actually drop packets");
        assertTrue(stats.packetsDelivered() > 0, "healed links should deliver packets");
        assertEquals(1, stats.resets());
      } finally {
        nodes.forEach(ChaosNode::close);
      }
    }
  }

  private static void awaitConvergence(List<ChaosNode> nodes, ChaosNetwork network, long timeoutMillis)
      throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
    while (true) {
      nodes.forEach(ChaosNode::antiEntropy);
      Thread.sleep(40);

      Set<ChaosNode.State> states = nodes.stream()
          .map(ChaosNode::state)
          .collect(Collectors.toSet());
      if (states.size() == 1) {
        return;
      }
      if (System.nanoTime() >= deadline) {
        fail("Replicas did not converge within " + timeoutMillis + "ms: " + states);
      }
    }
  }
}
