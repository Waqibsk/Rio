package com.models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class MerkleTreeTest {
  @Test
  void identicalLeavesProduceIdenticalRoots() {
    MerkleTree first = new MerkleTree(List.of("a", "b", "c"));
    MerkleTree second = new MerkleTree(List.of("a", "b", "c"));

    assertEquals(first.getRootHex(), second.getRootHex());
    assertEquals(first.getRootHex(), java.util.HexFormat.of().formatHex(first.getRoot()));
  }

  @Test
  void changingALeafChangesTheRoot() {
    MerkleTree original = new MerkleTree(List.of("a", "b", "c"));
    MerkleTree changed = new MerkleTree(List.of("a", "x", "c"));

    assertNotEquals(original.getRootHex(), changed.getRootHex());
  }

  @Test
  void proofsVerifyEveryLeaf() {
    List<String> leaves = List.of("a", "b", "c");
    MerkleTree tree = new MerkleTree(leaves);

    for (int i = 0; i < leaves.size(); i++) {
      assertTrue(tree.verify(i, leaves.get(i)));
    }
    assertFalse(tree.verify(0, "wrong"));
  }
}
