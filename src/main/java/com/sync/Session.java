package com.sync;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One admitted client: a bounded outbound queue, its own rate bucket, and a
 * dedicated virtual-thread writer. Nothing in this class holds a lock while
 * reading or writing a socket.
 */
final class Session {
  private static final long WRITER_POLL_MILLIS = 100;

  private final long id;
  private final Socket socket;
  private final OutputStream output;
  private final BlockingQueue<byte[]> outbound;
  private final TokenBucket limiter;
  private final AtomicLong sequences = new AtomicLong();
  private final AtomicBoolean closed = new AtomicBoolean();
  private final CountDownLatch writerStopped = new CountDownLatch(1);

  Session(long id, Socket socket, ServerConfig config) throws IOException {
    this.id = id;
    this.socket = socket;
    this.output = socket.getOutputStream();
    this.outbound = new ArrayBlockingQueue<>(config.maxOutboundFramesPerSession());
    this.limiter = new TokenBucket(config.rateCapacityBytes(), config.rateRefillBytesPerSecond());
  }

  long id() {
    return id;
  }

  InputStream input() throws IOException {
    return socket.getInputStream();
  }

  TokenBucket limiter() {
    return limiter;
  }

  boolean isClosed() {
    return closed.get();
  }

  int pendingFrames() {
    return outbound.size();
  }

  long nextSequence() {
    return sequences.incrementAndGet();
  }

  /** Non-blocking backpressure: a full queue drops the frame for this peer. */
  boolean offer(byte[] encodedFrame) {
    if (closed.get()) {
      return false;
    }
    return outbound.offer(encodedFrame);
  }

  /** Writes the handshake reply before the writer thread takes over. */
  void sendInitial(byte[] encodedFrame) throws IOException {
    output.write(encodedFrame);
    output.flush();
  }

  void writeLoop() {
    try {
      while (!closed.get()) {
        byte[] frame = outbound.poll(WRITER_POLL_MILLIS, TimeUnit.MILLISECONDS);
        if (frame == null) {
          continue;
        }
        try {
          output.write(frame);
          output.flush();
        } catch (IOException e) {
          close();
          break;
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      writerStopped.countDown();
    }
  }

  /** Closes the socket and marks this session closed; failures are ignored. */
  void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    try {
      socket.close();
    } catch (IOException ignored) {
    }
  }

  void awaitWriterStopped(long timeoutMillis) {
    try {
      writerStopped.await(timeoutMillis, TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
