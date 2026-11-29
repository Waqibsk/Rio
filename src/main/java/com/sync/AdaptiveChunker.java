package com.sync;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Additive-increase / multiplicative-decrease chunk sizing.
 *
 * <p>Queue pressure and observed sync lag shrink chunks; healthy periods grow
 * them back. The decision is a single atomic read-modify-write, so it is safe
 * to call from many virtual threads without holding a lock across socket I/O.
 */
public final class AdaptiveChunker {
  private final int minChunkBytes;
  private final int maxChunkBytes;
  private final int targetLagMillis;
  private final AtomicInteger chunkSize;

  public AdaptiveChunker(int minChunkBytes, int initialChunkBytes, int maxChunkBytes, int targetLagMillis) {
    if (minChunkBytes <= 0 || maxChunkBytes < minChunkBytes) {
      throw new IllegalArgumentException("chunk bounds must satisfy 0 < min <= max");
    }
    if (initialChunkBytes < minChunkBytes || initialChunkBytes > maxChunkBytes) {
      throw new IllegalArgumentException("initial chunk size is out of bounds");
    }
    if (targetLagMillis <= 0) {
      throw new IllegalArgumentException("targetLagMillis must be positive");
    }
    this.minChunkBytes = minChunkBytes;
    this.maxChunkBytes = maxChunkBytes;
    this.targetLagMillis = targetLagMillis;
    this.chunkSize = new AtomicInteger(initialChunkBytes);
  }

  public int currentChunkSize() {
    return chunkSize.get();
  }

  /**
   * Returns the chunk size to use now and updates the controller.
   *
   * @param queueDepth current outbound frames waiting for the busiest peer
   * @param queueCapacity configured per-peer queue capacity
   * @param lagMillis recent average sync lag
   */
  public int nextChunkSize(int queueDepth, int queueCapacity, long lagMillis) {
    int current = chunkSize.get();
    boolean congested = lagMillis > targetLagMillis
        || (queueCapacity > 0 && (long) queueDepth * 2 >= queueCapacity);
    int next = congested
        ? Math.max(minChunkBytes, current / 2)
        : Math.min(maxChunkBytes, current + Math.max(1, current / 8));
    chunkSize.set(next);
    return next;
  }
}
