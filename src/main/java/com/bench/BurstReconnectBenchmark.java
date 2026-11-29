package com.bench;

import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import com.protocol.BinaryWireProtocol;
import com.protocol.Compression;
import com.protocol.Frame;
import com.protocol.FrameCodec;
import com.protocol.MessageType;
import com.sync.ServerConfig;
import com.sync.SyncProtocol;
import com.sync.SyncServer;

/** Burst reconnect load against the real sync server under a 512 MiB heap cap. */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Warmup(iterations = 1, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 2, time = 300, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgs = { "-Xmx512m", "-XX:+ExitOnOutOfMemoryError" })
public class BurstReconnectBenchmark {
  private static final int REPLY_BYTES = FrameCodec.HEADER_BYTES + Long.BYTES;

  @Param({ "50", "200" })
  public int burstSize;

  private SyncServer server;
  private int port;
  private byte[] handshake;

  @Setup(Level.Trial)
  public void startServer() throws Exception {
    ServerConfig base = ServerConfig.defaults();
    ServerConfig config = new ServerConfig(
        0,
        0,
        64,
        8,
        128,
        base.maxInboundFrameBytes(),
        1024,
        4096,
        16 * 1024,
        base.targetSyncLagMillis(),
        1024 * 1024,
        1024 * 1024,
        0,
        base.readBufferBytes());
    server = new SyncServer(config);
    server.start();
    port = server.boundSyncPort();
    handshake = BinaryWireProtocol.encode(
        new Frame(MessageType.PING, Compression.NONE, SyncProtocol.handshake(0)));
  }

  @TearDown(Level.Trial)
  public void stopServer() {
    if (server != null) {
      server.stop();
    }
  }

  /**
   * Opens a burst of short-lived clients; SO_LINGER=0 avoids TIME_WAIT buildup.
   * Rejected connections are expected under load.
   */
  @Benchmark
  public int burstReconnect(Blackhole blackhole) {
    int admitted = 0;
    for (int i = 0; i < burstSize; i++) {
      try (Socket socket = new Socket("127.0.0.1", port)) {
        socket.setSoLinger(true, 0);
        socket.setSoTimeout(500);
        socket.getOutputStream().write(handshake);
        byte[] reply = socket.getInputStream().readNBytes(REPLY_BYTES);
        if (reply.length == REPLY_BYTES) {
          admitted++;
        }
      } catch (IOException ignored) {
      }
    }
    blackhole.consume(admitted);
    return admitted;
  }
}
