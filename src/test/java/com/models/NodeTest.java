package com.models;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

}
