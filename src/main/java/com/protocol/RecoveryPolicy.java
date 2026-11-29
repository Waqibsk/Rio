package com.protocol;

/**
 * What to do when startup finds a damaged trailing log entry.
 * 1. TRUNCATE: Discard the incomplete last entry so the log can be appended to
 * again.
 * 2. FLAGE: Keep the bytes on disk and report the damage; the log becomes
 * read-only.
 */

public enum RecoveryPolicy {
  TRUNCATE,
  FLAG
}
