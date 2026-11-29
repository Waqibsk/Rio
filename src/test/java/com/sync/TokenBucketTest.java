package com.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class TokenBucketTest {
  /** Advances the clock by 50 ms to check refill and the 100-token cap. */
  @Test
  void consumesBurstThenRefillsAtConfiguredRate() {
    AtomicLong clock = new AtomicLong(1_000_000_000L);
    TokenBucket bucket = new TokenBucket(100, 1000, clock::get);

    assertTrue(bucket.tryConsume(60));
    assertTrue(bucket.tryConsume(40));
    assertFalse(bucket.tryConsume(1));
    assertEquals(0, bucket.availableTokens(), 0.0001);

    clock.addAndGet(50_000_000L);
    assertEquals(50, bucket.availableTokens(), 0.0001);
    assertTrue(bucket.tryConsume(50));
    assertFalse(bucket.tryConsume(1));

    clock.addAndGet(1_000_000_000L);
    assertEquals(100, bucket.availableTokens(), 0.0001);
  }

  @Test
  void rejectsRequestsLargerThanBurstCapacity() {
    TokenBucket bucket = new TokenBucket(16, 16, System::nanoTime);
    assertFalse(bucket.tryConsume(17));
    assertTrue(bucket.tryConsume(16));
  }
}
