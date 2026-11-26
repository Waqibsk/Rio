
package com.models;

/* 
 * HybridLogicalClock class (each node will contain this clock) 
 */
public class HybridLogicalClock {
  private HLC hlc;
  private long physicalTime;
  private int logicalCounter;
  private long clockState = 0L;
  private long maxSkewThresold = 12L;

  public void tick() {
    clockState = hlc.pack(physicalTime, logicalCounter + 1);
  }

  public void recieve(long physicalTime, int logicalCounter) {
    clockState = hlc.pack(physicalTime, logicalCounter);
  }

  public long getClockState() {
    return clockState;
  }

  public Boolean checkMaxSkew(long incomingPhysicalTime) {
    return (physicalTime - incomingPhysicalTime) <= maxSkewThresold;
  }

}
