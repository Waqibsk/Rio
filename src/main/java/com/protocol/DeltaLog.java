package com.protocol;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Append-only, hash-chained commit log. Every record is a binary frame whose
 * payload contains the previous record's SHA-256 hash, so replay detects both
 * torn writes and tampering.
 */
public final class DeltaLog implements AutoCloseable {
  private final Path path;
  private final FrameCodec codec;
  private final RecoveryPolicy policy;
  private final FileChannel channel;
  private final List<LogEntry> entries = new ArrayList<>();

  private RecoveryResult recovery;
  private long nextSequence;
  private byte[] lastHash = LogEntry.genesisHash();
  private long endOffset;
  private long damagedOffset = -1;
  private boolean usable;
  private boolean closed;

  private DeltaLog(Path path, FrameCodec codec, RecoveryPolicy policy) throws IOException {
    this.path = Objects.requireNonNull(path, "path");
    this.codec = Objects.requireNonNull(codec, "codec");
    this.policy = Objects.requireNonNull(policy, "policy");
    this.channel = FileChannel.open(path, StandardOpenOption.CREATE,
        StandardOpenOption.READ, StandardOpenOption.WRITE);
    recover();
  }

  public static DeltaLog open(Path path) throws IOException {
    return open(path, RecoveryPolicy.TRUNCATE, new FrameCodec());
  }

  public static DeltaLog open(Path path, RecoveryPolicy policy) throws IOException {
    return open(path, policy, new FrameCodec());
  }

  public static DeltaLog open(Path path, RecoveryPolicy policy, FrameCodec codec) throws IOException {
    return new DeltaLog(path, codec == null ? new FrameCodec() : codec,
        policy == null ? RecoveryPolicy.TRUNCATE : policy);
  }

  /** Appends an uncompressed DELTA record. */
  public synchronized LogEntry append(byte[] payload) throws IOException {
    return append(MessageType.DELTA, payload, Compression.NONE);
  }

  public synchronized LogEntry append(MessageType type, byte[] payload) throws IOException {
    return append(type, payload, Compression.NONE);
  }

  /** Appends one record and returns it. Writes are positional, so replay never rewinds the channel. */
  public synchronized LogEntry append(MessageType type, byte[] payload, Compression compression)
      throws IOException {
    ensureWritable();
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(payload, "payload");
    Objects.requireNonNull(compression, "compression");

    long timestamp = System.currentTimeMillis();
    byte[] body = LogEntry.encodeBody(nextSequence, timestamp, lastHash, payload);
    byte[] hash = LogEntry.hash(nextSequence, timestamp, lastHash, type, compression, payload);
    byte[] entryPayload = new byte[body.length + LogEntry.HASH_BYTES];
    System.arraycopy(body, 0, entryPayload, 0, body.length);
    System.arraycopy(hash, 0, entryPayload, body.length, hash.length);

    byte[] encoded = codec.encode(new Frame(type, compression, entryPayload));
    writeFully(encoded);

    LogEntry entry = new LogEntry(nextSequence, lastHash, timestamp, type, compression, payload, hash);
    entries.add(entry);
    lastHash = hash;
    nextSequence++;
    return entry;
  }

  /** Flushes log data (and optionally metadata) to stable storage. */
  public synchronized void force(boolean metadata) throws IOException {
    if (closed) {
      throw new IllegalStateException("DeltaLog is closed");
    }
    channel.force(metadata);
  }

  public synchronized List<LogEntry> entries() {
    return List.copyOf(entries);
  }

  public synchronized int size() {
    return entries.size();
  }

  public synchronized long nextSequence() {
    return nextSequence;
  }

  public synchronized byte[] lastHash() {
    return lastHash.clone();
  }

  public synchronized long endOffset() {
    return endOffset;
  }

  public synchronized RecoveryResult recovery() {
    return recovery;
  }

  public synchronized boolean isHealthy() {
    return !closed && usable && recovery.clean();
  }

  public Path path() {
    return path;
  }

  @Override
  public synchronized void close() throws IOException {
    if (!closed) {
      channel.close();
      closed = true;
    }
  }

  private void ensureWritable() {
    if (closed) {
      throw new IllegalStateException("DeltaLog is closed");
    }
    if (!usable) {
      throw new IllegalStateException("DeltaLog has unrecovered damage at offset " + damagedOffset
          + "; reopen with RecoveryPolicy.TRUNCATE to repair it");
    }
  }

  private void writeFully(byte[] bytes) throws IOException {
    ByteBuffer buffer = ByteBuffer.wrap(bytes);
    long position = endOffset;
    while (buffer.hasRemaining()) {
      int written = channel.write(buffer, position);
      if (written == 0) {
        Thread.onSpinWait();
        continue;
      }
      position += written;
    }
    endOffset = position;
  }

  /** Replays every complete entry and deals with damage at the tail. */
  private void recover() throws IOException {
    long fileSize = channel.size();
    long offset = 0;
    int recoveredCount = 0;
    boolean damaged = false;
    boolean trailing = false;
    String issue = null;
    long issueOffset = -1;

    while (offset < fileSize) {
      ByteBuffer header = ByteBuffer.allocate(FrameCodec.HEADER_BYTES);
      int headerRead = readFully(channel, header, offset);
      if (headerRead < FrameCodec.HEADER_BYTES) {
        damaged = true;
        trailing = true;
        issue = "partial frame header (" + headerRead + " bytes)";
        issueOffset = offset;
        break;
      }

      int storedLength;
      try {
        storedLength = codec.storedLength(ByteBuffer.wrap(header.array()));
      } catch (ProtocolException e) {
        damaged = true;
        trailing = offset + FrameCodec.HEADER_BYTES == fileSize;
        issue = e.getMessage();
        issueOffset = offset;
        break;
      }

      long frameLength = (long) FrameCodec.HEADER_BYTES + storedLength;
      if (offset + frameLength > fileSize) {
        damaged = true;
        trailing = true;
        issue = "partial frame payload";
        issueOffset = offset;
        break;
      }

      byte[] encoded = new byte[(int) frameLength];
      System.arraycopy(header.array(), 0, encoded, 0, FrameCodec.HEADER_BYTES);
      ByteBuffer payloadView = ByteBuffer.wrap(encoded, FrameCodec.HEADER_BYTES, storedLength);
      if (readFully(channel, payloadView, offset + FrameCodec.HEADER_BYTES) != storedLength) {
        damaged = true;
        trailing = true;
        issue = "partial frame payload";
        issueOffset = offset;
        break;
      }

      LogEntry entry;
      try {
        entry = LogEntry.fromFrame(codec.decode(ByteBuffer.wrap(encoded)));
      } catch (ProtocolException e) {
        damaged = true;
        trailing = offset + frameLength == fileSize;
        issue = e.getMessage();
        issueOffset = offset;
        break;
      }

      if (entry.sequence() != nextSequence) {
        damaged = true;
        trailing = offset + frameLength == fileSize;
        issue = "expected sequence " + nextSequence + " but found " + entry.sequence();
        issueOffset = offset;
        break;
      }
      if (!MessageDigest.isEqual(entry.previousHash(), lastHash)) {
        damaged = true;
        trailing = offset + frameLength == fileSize;
        issue = "hash chain broken at sequence " + entry.sequence();
        issueOffset = offset;
        break;
      }

      entries.add(entry);
      lastHash = entry.hashBytes();
      nextSequence = entry.sequence() + 1;
      recoveredCount++;
      offset += frameLength;
    }

    if (!damaged) {
      endOffset = offset;
      usable = true;
      recovery = new RecoveryResult(recoveredCount, 0, -1, null, null, false);
      return;
    }

    if (!trailing) {
      throw new LogRecoveryException("Corruption at offset " + issueOffset + ": " + issue);
    }

    if (policy == RecoveryPolicy.TRUNCATE) {
      long removed = fileSize - issueOffset;
      channel.truncate(issueOffset);
      endOffset = issueOffset;
      usable = true;
      recovery = new RecoveryResult(recoveredCount, removed, issueOffset, issue, null, false);
      return;
    }

    endOffset = fileSize;
    damagedOffset = issueOffset;
    usable = false;
    recovery = new RecoveryResult(recoveredCount, 0, issueOffset, null, issue, true);
  }

  private static int readFully(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
    int total = 0;
    while (buffer.hasRemaining()) {
      int read = channel.read(buffer, position + total);
      if (read <= 0) {
        break;
      }
      total += read;
    }
    return total;
  }
}
