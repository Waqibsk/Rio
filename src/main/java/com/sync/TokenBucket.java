package com.sync;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * Per-client byte-rate limiter with burst capacity.
 *
 * <p>The lock guards only in-memory arithmetic, never I/O, so a virtual thread
 * waiting here unmounts instead of pinning its carrier (JEP 444).
 */
public final class TokenBucket {
  private final double capacity;
  private final double refillPerSecond;
  private final LongSupplier clock;
  private final ReentrantLock lock = new ReentrantLock();
  private double tokens;
  private long lastNanos;

  public TokenBucket(long capacity, long refillPerSecond) {
    this(capacity, refillPerSecond, System::nanoTime);
  }

  /** Clock injection keeps refill behavior testable without sleeping. */
  public TokenBucket(long capacity, long refillPerSecond, LongSupplier clock) {
    if (capacity <= 0 || refillPerSecond <= 0) {
      throw new IllegalArgumentException("capacity and refill rate must be positive");
    }
    this.capacity = capacity;
    this.refillPerSecond = refillPerSecond;
    this.clock = clock;
    this.tokens = capacity;
    this.lastNanos = clock.getAsLong();
  }

  /** Consumes {@code permits} bytes if the bucket has enough tokens. */
  public boolean tryConsume(long permits) {
    if (permits <= 0 || permits > capacity) {
      return false;
    }
    lock.lock();
    try {
      refill(clock.getAsLong());
      if (tokens < permits) {
        return false;
      }
      tokens -= permits;
      return true;
    } finally {
      lock.unlock();
    }
  }

  public double availableTokens() {
    lock.lock();
    try {
      refill(clock.getAsLong());
      return tokens;
    } finally {
      lock.unlock();
    }
  }

  private void refill(long now) {
    long elapsed = now - lastNanos;
    if (elapsed <= 0) {
      return;
    }
    tokens = Math.min(capacity, tokens + elapsed * refillPerSecond / 1_000_000_000.0);
    lastNanos = now;
  }
}
