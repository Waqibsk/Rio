package com.models;

import java.util.Map;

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
    this.status = new LWWRegister<String>(nodeId);
    this.status.set(status, 0);
    this.sampleCount = new PNCounter(nodeId);
    this.data = new ORSet<String>(nodeId);

  }
}
