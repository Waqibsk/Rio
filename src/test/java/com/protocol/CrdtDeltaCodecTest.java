package com.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.models.crdt.LWWRegister;
import com.models.crdt.ORSet;
import com.models.crdt.PNCounter;

class CrdtDeltaCodecTest {
  @Test
  void pnCounterStateRoundTripsThroughBinary() {
    PNCounter counter = new PNCounter("n1");
    counter.increment(5);
    counter.decrement(2);
    PNCounter replica = new PNCounter("n2");
    replica.increment(3);
    counter.join(replica);

    CrdtDeltaCodec.PnCounterDelta decoded = assertInstanceOf(CrdtDeltaCodec.PnCounterDelta.class,
        CrdtDeltaCodec.decode(CrdtDeltaCodec.encode(counter)));

    assertEquals("n1", decoded.nodeId());
    assertEquals(counter.canonicalState(), decoded.toCounter().canonicalState());
    assertEquals(counter.value(), decoded.toCounter().value());
  }

  @Test
  void lwwRegisterStateRoundTripsThroughBinary() {
    LWWRegister<String> register = new LWWRegister<>("n1");
    register.set("running", 42L);

    CrdtDeltaCodec.LwwRegisterDelta decoded = assertInstanceOf(CrdtDeltaCodec.LwwRegisterDelta.class,
        CrdtDeltaCodec.decode(CrdtDeltaCodec.encode(register)));

    assertEquals("running", decoded.value());
    assertEquals(42L, decoded.timestamp());
    assertEquals("n1", decoded.writerId());
    assertEquals(register.canonicalState(), decoded.toRegister().canonicalState());
  }

  @Test
  void orSetStateRoundTripsThroughBinary() {
    ORSet<String> set = new ORSet<>("n1");
    set.add("a");
    set.add("b");
    set.remove("a");
    set.add("c");

    CrdtDeltaCodec.OrSetDelta decoded = assertInstanceOf(CrdtDeltaCodec.OrSetDelta.class,
        CrdtDeltaCodec.decode(CrdtDeltaCodec.encode(set)));
    ORSet<String> restored = decoded.toSet();

    assertEquals("n1", decoded.nodeId());
    assertEquals(set.canonicalState(), restored.canonicalState());
    assertEquals(set.elements(), restored.elements());
  }

  @Test
  void encodedDeltasCanBeCommittedAndReplayed(@TempDir Path dir) throws IOException {
    Path file = dir.resolve("crdt.log");
    PNCounter counter = new PNCounter("n1");
    PNCounter delta = counter.increment(4);

    try (DeltaLog log = DeltaLog.open(file)) {
      log.append(CrdtDeltaCodec.encode(delta));
    }

    try (DeltaLog log = DeltaLog.open(file)) {
      LogEntry entry = log.entries().get(0);
      CrdtDeltaCodec.PnCounterDelta decoded = assertInstanceOf(CrdtDeltaCodec.PnCounterDelta.class,
          CrdtDeltaCodec.decode(entry.payload()));
      PNCounter replayed = new PNCounter("n1");
      replayed.join(decoded.toCounter());

      assertEquals(4L, replayed.value());
      assertEquals(MessageType.DELTA, entry.type());
    }
  }
}
