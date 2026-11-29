package com.bench;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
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

import com.models.crdt.LWWRegister;
import com.models.crdt.ORSet;
import com.models.crdt.PNCounter;
import com.protocol.CrdtDeltaCodec;

/** Microbenchmarks for decoding and merging real CRDT deltas. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 2, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 3, time = 200, timeUnit = TimeUnit.MILLISECONDS)
@Fork(1)
public class CrdtMergeBenchmark {
  @Param({ "16", "128" })
  public int replicaCount;

  private CrdtDeltaCodec.PnCounterDelta counterDelta;
  private CrdtDeltaCodec.OrSetDelta setDelta;
  private CrdtDeltaCodec.LwwRegisterDelta registerDelta;
  private byte[] encodedCounter;

  @Setup(Level.Trial)
  public void setup() {
    Map<String, Long> p = new HashMap<>();
    Map<String, Long> n = new HashMap<>();
    Map<String, Set<ORSet.Dot>> entries = new HashMap<>();
    Map<String, Long> context = new HashMap<>();

    for (int i = 0; i < replicaCount; i++) {
      String id = "node-" + i;
      p.put(id, (long) (i + 1));
      if (i % 3 == 0) {
        n.put(id, 1L);
      }
      entries.put("element-" + i, Set.of(new ORSet.Dot(id, i + 1)));
      context.put(id, (long) (i + 1));
    }

    counterDelta = new CrdtDeltaCodec.PnCounterDelta("source", p, n);
    setDelta = new CrdtDeltaCodec.OrSetDelta("source", entries, context);
    registerDelta = new CrdtDeltaCodec.LwwRegisterDelta("source", "value", 42L, "writer");
    encodedCounter = CrdtDeltaCodec.encode(counterDelta);
  }

  @Benchmark
  public long mergeCounter(Blackhole blackhole) {
    PNCounter target = new PNCounter("target");
    target.join(counterDelta.toCounter());
    long value = target.value();
    blackhole.consume(value);
    return value;
  }

  @Benchmark
  public void mergeSet(Blackhole blackhole) {
    ORSet<String> target = new ORSet<>("target");
    target.join(setDelta.toSet());
    blackhole.consume(target.elements().size());
  }

  @Benchmark
  public void mergeRegister(Blackhole blackhole) {
    LWWRegister<String> target = new LWWRegister<>("target");
    target.join(registerDelta.toRegister());
    blackhole.consume(target.get());
  }

  @Benchmark
  public void decodeAndMergeCounter(Blackhole blackhole) {
    if (CrdtDeltaCodec.decode(encodedCounter) instanceof CrdtDeltaCodec.PnCounterDelta decoded) {
      PNCounter target = new PNCounter("target");
      target.join(decoded.toCounter());
      blackhole.consume(target.value());
    }
  }
}
