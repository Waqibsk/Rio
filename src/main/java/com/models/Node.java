package com.models;

import java.util.List;

import com.models.crdt.LWWRegister;
import com.models.crdt.ORSet;
import com.models.crdt.PNCounter;

// Structure of a sample Node
public class Node {
  private String nodeId;
  public HybridLogicalClock clock;
  private LWWRegister<String> status;
  public PNCounter sampleCount;
  private ORSet<String> data;

  public Node(String nodeId, String status) {
    this.nodeId = nodeId;
    this.clock = new HybridLogicalClock();
    this.status = new LWWRegister<String>(nodeId);
    this.status.set(status, 0);
    this.sampleCount = new PNCounter(nodeId);
    this.data = new ORSet<String>(nodeId);

  }

  /**
   * Builds a Merkle tree from the current state of this node. It is rebuilt on
   * demand so mutations made through the public CRDT fields are always reflected.
   */
  public MerkleTree merkleTree() {
    return new MerkleTree(List.of(
        "nodeId=" + CanonicalState.string(nodeId),
        "status=" + status.canonicalState(),
        "clock=" + clock.getClockState(),
        "sampleCount=" + sampleCount.canonicalState(),
        "data=" + data.canonicalState()));
  }

  public String merkleRoot() {
    return merkleTree().getRootHex();
  }

}
