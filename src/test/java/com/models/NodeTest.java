package com.models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class TestNodeCounterIncrement {
  @Test

  void testPNCounter() {
    Node node = new Node("1", "running");
    Node node2 = new Node("2", "running");
    node.sampleCount.increment(4);
    node2.sampleCount.increment(8);
    node.sampleCount.decrement(2);
    node.sampleCount.increment(4);
    node2.sampleCount.join(node.sampleCount);

    // node2.sampleCount.printMaps();

    assertEquals(node2.sampleCount.value(), 14);
  }

  @Test
  void merkleRootTracksNodeState() {
    Node node = new Node("1", "running");
    String initialRoot = node.merkleRoot();

    assertEquals(initialRoot, node.merkleRoot());

    node.sampleCount.increment(4);
    assertNotEquals(initialRoot, node.merkleRoot());

    Node replica = new Node("1", "running");
    replica.sampleCount.increment(4);
    assertEquals(node.merkleRoot(), replica.merkleRoot());
  }

}
