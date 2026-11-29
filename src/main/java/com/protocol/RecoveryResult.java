package com.protocol;

/** Outcome of replaying a log at startup. */
public record RecoveryResult(int entriesRecovered, long truncatedBytes, long issueOffset,
    String repairReason, String issue, boolean flagged) {
  public boolean truncated() {
    return truncatedBytes > 0;
  }

  public boolean clean() {
    return issue == null && !flagged;
  }
}
