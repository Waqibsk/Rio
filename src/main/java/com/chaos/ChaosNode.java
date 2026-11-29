package com.chaos;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

import com.models.crdt.LWWRegister;
import com.models.crdt.ORSet;
import com.models.crdt.PNCounter;
import com.protocol.CrdtDeltaCodec;

/**
 * A simulated replica: it owns real CRDT state, exchanges serialized deltas
 * through a {@link ChaosNetwork}, and can run anti-entropy rounds after a
 * partition heals.
 */
public final class ChaosNode implements AutoCloseable {
  /** Deterministic, comparable snapshot of a replica's state. */
  public record State(long counterValue, String counter, String set, String register) {
  }

  private final String id;
  private final ChaosNetwork network;
  private final ReentrantLock lock = new ReentrantLock();
  private final PNCounter counter;
  private final ORSet<String> set;
  private final LWWRegister<String> register;
  private final AtomicLong timestamps = new AtomicLong();

  public ChaosNode(String id, ChaosNetwork network) {
    this.id = Objects.requireNonNull(id, "id");
    this.network = Objects.requireNonNull(network, "network");
    this.counter = new PNCounter(id);
    this.set = new ORSet<>(id);
    this.register = new LWWRegister<>(id);
    network.register(id, this::receive);
  }

  public String id() {
    return id;
  }

  public void increment(long amount) {
    PNCounter delta;
    lock.lock();
    try {
      delta = counter.increment(amount);
    } finally {
      lock.unlock();
    }
    broadcast(CrdtDeltaCodec.encode(delta));
  }

  public void decrement(long amount) {
    PNCounter delta;
    lock.lock();
    try {
      delta = counter.decrement(amount);
    } finally {
      lock.unlock();
    }
    broadcast(CrdtDeltaCodec.encode(delta));
  }

  public void add(String element) {
    ORSet<String> delta;
    lock.lock();
    try {
      delta = set.add(element);
    } finally {
      lock.unlock();
    }
    broadcast(CrdtDeltaCodec.encode(delta));
  }

  public void remove(String element) {
    ORSet<String> delta;
    lock.lock();
    try {
      delta = set.remove(element);
    } finally {
      lock.unlock();
    }
    broadcast(CrdtDeltaCodec.encode(delta));
  }

  public void set(String value) {
    LWWRegister<String> delta;
    lock.lock();
    try {
      delta = register.set(value, timestamps.incrementAndGet());
    } finally {
      lock.unlock();
    }
    broadcast(CrdtDeltaCodec.encode(delta));
  }

  /** Sends complete state to every peer; repeated rounds repair lost deltas. */
  public void antiEntropy() {
    byte[] counterState;
    byte[] setState;
    byte[] registerState;
    lock.lock();
    try {
      counterState = CrdtDeltaCodec.encode(counter);
      setState = CrdtDeltaCodec.encode(set);
      registerState = CrdtDeltaCodec.encode(register);
    } finally {
      lock.unlock();
    }
    broadcast(counterState);
    broadcast(setState);
    broadcast(registerState);
  }

  public State state() {
    lock.lock();
    try {
      return new State(counter.value(), counter.canonicalState(),
          set.canonicalState(), register.canonicalState());
    } finally {
      lock.unlock();
    }
  }

  private void broadcast(byte[] payload) {
    for (String peer : network.peers(id)) {
      network.send(id, peer, payload);
    }
  }

  private void receive(byte[] payload) {
    CrdtDeltaCodec.Delta delta = CrdtDeltaCodec.decode(payload);
    lock.lock();
    try {
      if (delta instanceof CrdtDeltaCodec.PnCounterDelta counterDelta) {
        counter.join(counterDelta.toCounter());
      } else if (delta instanceof CrdtDeltaCodec.LwwRegisterDelta registerDelta) {
        register.join(registerDelta.toRegister());
      } else if (delta instanceof CrdtDeltaCodec.OrSetDelta setDelta) {
        set.join(setDelta.toSet());
      } else {
        throw new IllegalStateException("Unsupported delta: " + delta.kind());
      }
    } finally {
      lock.unlock();
    }
  }

  @Override
  public void close() {
    network.unregister(id);
  }
}
