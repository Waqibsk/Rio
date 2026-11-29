package com.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AdaptiveChunkerTest {
  /** Checks growth, queue-pressure shrink, lag shrink, and the configured floor. */
  @Test
  void growsWhenHealthyAndShrinksOnQueuePressureOrLag() {
    AdaptiveChunker chunker = new AdaptiveChunker(256, 1024, 4096, 50);

    assertEquals(1152, chunker.nextChunkSize(0, 256, 0));
    assertEquals(576, chunker.nextChunkSize(128, 256, 0));
    assertEquals(288, chunker.nextChunkSize(0, 256, 100));
    assertEquals(324, chunker.nextChunkSize(0, 256, 0));
    assertEquals(256, chunker.nextChunkSize(256, 256, 0));
  }

  @Test
  void staysWithinConfiguredBounds() {
    AdaptiveChunker chunker = new AdaptiveChunker(512, 1024, 2048, 50);
    for (int i = 0; i < 50; i++) {
      int size = chunker.nextChunkSize(0, 10, 0);
      assertTrue(size >= 512 && size <= 2048, "unexpected chunk size " + size);
    }
    assertEquals(2048, chunker.currentChunkSize());
  }
}
