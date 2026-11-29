package com.bench;

import java.nio.ByteBuffer;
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
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import com.protocol.BinaryWireProtocol;
import com.protocol.Frame;
import com.protocol.FrameCodec;

/** Framing benchmarks: CRC-covered header plus an uncompressed payload. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 2, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 3, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@Fork(1)
public class FrameCodecBenchmark {
  @Param({ "64", "4096", "65536" })
  public int payloadBytes;

  private FrameCodec codec;
  private Frame frame;
  private byte[] encoded;

  @Setup(Level.Trial)
  public void setup() {
    codec = BinaryWireProtocol.codec();
    byte[] payload = new byte[payloadBytes];
    for (int i = 0; i < payload.length; i++) {
      payload[i] = (byte) (i % 31);
    }
    frame = Frame.delta(payload);
    encoded = codec.encode(frame);
  }

  @Benchmark
  public void encode(Blackhole blackhole) {
    blackhole.consume(codec.encode(frame));
  }

  @Benchmark
  public void decode(Blackhole blackhole) {
    Frame decoded = codec.decode(ByteBuffer.wrap(encoded));
    blackhole.consume(decoded.payload());
  }

  @Benchmark
  public void roundTrip(Blackhole blackhole) {
    byte[] bytes = codec.encode(frame);
    Frame decoded = codec.decode(ByteBuffer.wrap(bytes));
    blackhole.consume(decoded.payload().length);
  }
}
