package com.protocol;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeltaLogTest {
  @Test
  void entriesReplayAsAHashChainAndAppendsContinue(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("delta.log");
    byte[] secondHash;
    try (DeltaLog log = DeltaLog.open(file)) {
      LogEntry first = log.append("one".getBytes(StandardCharsets.UTF_8));
      LogEntry second = log.append("two".getBytes(StandardCharsets.UTF_8));

      assertArrayEquals(LogEntry.genesisHash(), first.previousHash());
      assertArrayEquals(first.hash(), second.previousHash());
      assertEquals(0, first.sequence());
      assertEquals(1, second.sequence());
      secondHash = second.hash();
      assertTrue(log.isHealthy());
      log.force(true);
    }

    try (DeltaLog log = DeltaLog.open(file)) {
      assertEquals(2, log.size());
      assertEquals(2, log.nextSequence());
      assertArrayEquals(secondHash, log.lastHash());
      assertTrue(log.recovery().clean());
      assertArrayEquals("one".getBytes(StandardCharsets.UTF_8), log.entries().get(0).payload());

      LogEntry third = log.append("three".getBytes(StandardCharsets.UTF_8));
      assertArrayEquals(secondHash, third.previousHash());
      assertEquals(2, third.sequence());
    }
  }

  @Test
  void partialTrailingHeaderIsTruncatedAndLogStaysUsable(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("delta.log");
    try (DeltaLog log = DeltaLog.open(file)) {
      log.append("one".getBytes(StandardCharsets.UTF_8));
      log.append("two".getBytes(StandardCharsets.UTF_8));
    }
    long committedLength = Files.size(file);
    byte[] torn = Arrays.copyOf(
        BinaryWireProtocol.encode(Frame.delta("torn".getBytes(StandardCharsets.UTF_8))), 7);
    Files.write(file, torn, StandardOpenOption.APPEND);

    try (DeltaLog log = DeltaLog.open(file, RecoveryPolicy.TRUNCATE)) {
      assertEquals(2, log.size());
      assertEquals(torn.length, log.recovery().truncatedBytes());
      assertEquals(committedLength, log.recovery().issueOffset());
      assertEquals(committedLength, log.endOffset());
      assertEquals("partial frame header (7 bytes)", log.recovery().repairReason());
      assertTrue(log.isHealthy());
      log.append("after".getBytes(StandardCharsets.UTF_8));
    }

    try (DeltaLog log = DeltaLog.open(file)) {
      assertTrue(log.recovery().clean());
      assertEquals(3, log.size());
    }
  }

  @Test
  void flagPolicyReportsDamageWithoutTruncating(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("delta.log");
    try (DeltaLog log = DeltaLog.open(file)) {
      log.append("one".getBytes(StandardCharsets.UTF_8));
    }
    long committedLength = Files.size(file);
    byte[] torn = Arrays.copyOf(
        BinaryWireProtocol.encode(Frame.delta("torn".getBytes(StandardCharsets.UTF_8))), 9);
    Files.write(file, torn, StandardOpenOption.APPEND);

    try (DeltaLog log = DeltaLog.open(file, RecoveryPolicy.FLAG)) {
      assertTrue(log.recovery().flagged());
      assertFalse(log.recovery().clean());
      assertEquals(1, log.size());
      assertEquals(committedLength, log.recovery().issueOffset());
      assertEquals(committedLength + torn.length, Files.size(file));
      assertFalse(log.isHealthy());
      assertThrows(IllegalStateException.class,
          () -> log.append("blocked".getBytes(StandardCharsets.UTF_8)));
    }
  }

  @Test
  void corruptionBeforeTheTailIsRejected(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("delta.log");
    try (DeltaLog log = DeltaLog.open(file)) {
      log.append("one".getBytes(StandardCharsets.UTF_8));
      log.append("two".getBytes(StandardCharsets.UTF_8));
      log.append("three".getBytes(StandardCharsets.UTF_8));
    }

    byte[] bytes = Files.readAllBytes(file);
    bytes[FrameCodec.HEADER_BYTES + 20] ^= 0x01;
    Files.write(file, bytes);

    assertThrows(LogRecoveryException.class, () -> DeltaLog.open(file));
  }

  @Test
  void tamperedLastEntryIsDiscarded(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("delta.log");
    try (DeltaLog log = DeltaLog.open(file)) {
      log.append("one".getBytes(StandardCharsets.UTF_8));
      log.append("two".getBytes(StandardCharsets.UTF_8));
    }

    byte[] bytes = Files.readAllBytes(file);
    bytes[bytes.length - 1] ^= 0x01;
    Files.write(file, bytes);

    try (DeltaLog log = DeltaLog.open(file)) {
      assertEquals(1, log.size());
      assertTrue(log.recovery().truncated());
      assertTrue(log.isHealthy());
      LogEntry appended = log.append("replacement".getBytes(StandardCharsets.UTF_8));
      assertEquals(1, appended.sequence());
    }
  }

  @Test
  void compressedEntriesReplayWithOriginalPayload(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("compressed.log");
    byte[] payload = "delta-".repeat(100).getBytes(StandardCharsets.UTF_8);

    try (DeltaLog log = DeltaLog.open(file)) {
      LogEntry entry = log.append(MessageType.SNAPSHOT, payload, Compression.ZSTD);
      assertEquals(Compression.ZSTD, entry.compression());
    }

    try (DeltaLog log = DeltaLog.open(file)) {
      assertEquals(1, log.size());
      LogEntry replayed = log.entries().get(0);
      assertEquals(MessageType.SNAPSHOT, replayed.type());
      assertEquals(Compression.ZSTD, replayed.compression());
      assertArrayEquals(payload, replayed.payload());
    }
  }

  @Test
  void differentPayloadsProduceDifferentChainHeads(@TempDir Path dir) throws IOException {
    Path firstFile = dir.resolve("first.log");
    Path secondFile = dir.resolve("second.log");
    byte[] firstHead;
    byte[] secondHead;
    try (DeltaLog first = DeltaLog.open(firstFile); DeltaLog second = DeltaLog.open(secondFile)) {
      first.append("a".getBytes(StandardCharsets.UTF_8));
      second.append("b".getBytes(StandardCharsets.UTF_8));
      firstHead = first.lastHash();
      secondHead = second.lastHash();
    }
    assertFalse(Arrays.equals(firstHead, secondHead));
  }
}
