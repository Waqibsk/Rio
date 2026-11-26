package com.models;

/* 
 * Structure of a HLC
 * PHYSICAL_MASK = 48 bits
 * LOGICAL_MASK = 16 bits
 */
public class HLC {
  private static final long PHYSICAL_MASK = 0xFFFFFFFFFFFFL;
  private static final long LOGICAL_MASK = 0xFFFFL;

  public long pack(long physicalTime, int logicalCounter) {
    return ((physicalTime & PHYSICAL_MASK) << 16) | (logicalCounter & LOGICAL_MASK);
  }

  public static long extractPhysical(long packedTimestamp) {
    return packedTimestamp >>> 16;
  }

  public static int extractLogical(long packedTimestamp) {
    return (int) (packedTimestamp & LOGICAL_MASK);
  }

}
