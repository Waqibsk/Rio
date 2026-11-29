package com.chaos;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * In-process, scriptable network wrapper for chaos tests.
 *
 * <p>It models the Toxiproxy controls the tests need — partitions, latency,
 * packet loss, bandwidth caps and TCP-reset-like in-flight cancellation —
 * without requiring an external proxy process. Deliveries run on a small
 * scheduled executor; state merging remains the responsibility of the nodes.
 */
public final class ChaosNetwork implements AutoCloseable {
  private static final Logger LOG = Logger.getLogger(ChaosNetwork.class.getName());

  private record LinkKey(String from, String to) {
  }

  private static final class Link {
    volatile long latencyMillis;
    volatile double lossRate;
    volatile long bytesPerSecond;
    final AtomicLong epoch = new AtomicLong();

    private final ReentrantLock rateLock = new ReentrantLock();
    private double availableBytes;
    private long lastNanos = System.nanoTime();

    Link(long latencyMillis, double lossRate, long bytesPerSecond) {
      this.latencyMillis = latencyMillis;
      this.lossRate = lossRate;
      this.bytesPerSecond = bytesPerSecond;
      this.availableBytes = bytesPerSecond;
    }

    /** Reserves bandwidth now and returns the extra wait before delivery. */
    long reserveNanos(int bytes) {
      if (bytesPerSecond <= 0) {
        return 0;
      }
      rateLock.lock();
      try {
        long now = System.nanoTime();
        double rate = bytesPerSecond;
        availableBytes = Math.min(rate,
            availableBytes + Math.max(0, now - lastNanos) * rate / 1_000_000_000.0);
        lastNanos = now;
        if (availableBytes >= bytes) {
          availableBytes -= bytes;
          return 0;
        }
        double deficit = bytes - availableBytes;
        availableBytes = 0;
        return (long) (deficit * 1_000_000_000.0 / rate);
      } finally {
        rateLock.unlock();
      }
    }
  }

  public record ChaosStats(long packetsSent, long packetsDropped, long packetsDelivered, long resets) {
  }

  private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, runnable -> {
    Thread thread = new Thread(runnable, "chaos-link");
    thread.setDaemon(true);
    return thread;
  });
  private final ConcurrentHashMap<String, Consumer<byte[]>> receivers = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<LinkKey, Link> links = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Integer> partition = new ConcurrentHashMap<>();
  private final LongAdder packetsSent = new LongAdder();
  private final LongAdder packetsDropped = new LongAdder();
  private final LongAdder packetsDelivered = new LongAdder();
  private final LongAdder resets = new LongAdder();
  private final ReentrantLock randomLock = new ReentrantLock();
  private final Random random;

  private volatile long defaultLatencyMillis;
  private volatile double defaultLossRate;
  private volatile long defaultBandwidthBytesPerSecond;

  public ChaosNetwork(long seed) {
    this.random = new Random(seed);
  }

  public ChaosNetwork() {
    this(2_026_112_9L);
  }

  public void register(String nodeId, Consumer<byte[]> receiver) {
    receivers.put(Objects.requireNonNull(nodeId, "nodeId"), Objects.requireNonNull(receiver, "receiver"));
  }

  public void unregister(String nodeId) {
    receivers.remove(nodeId);
  }

  public Set<String> peers(String nodeId) {
    Set<String> peers = ConcurrentHashMap.newKeySet();
    peers.addAll(receivers.keySet());
    peers.remove(nodeId);
    return peers;
  }

  /** Splits registered nodes into two isolated groups; everyone else is isolated too. */
  public void partition(Collection<String> groupA, Collection<String> groupB) {
    Map<String, Integer> groups = new HashMap<>();
    groupA.forEach(id -> groups.put(id, 0));
    groupB.forEach(id -> groups.put(id, 1));
    partition(groups);
  }

  public void partition(Map<String, Integer> groups) {
    partition.clear();
    partition.putAll(groups);
  }

  public void heal() {
    partition.clear();
  }

  public boolean isPartitioned(String from, String to) {
    if (partition.isEmpty()) {
      return false;
    }
    Integer left = partition.get(from);
    Integer right = partition.get(to);
    return left == null || right == null || !left.equals(right);
  }

  public void setLatency(long millis) {
    if (millis < 0) {
      throw new IllegalArgumentException("latency must be non-negative");
    }
    defaultLatencyMillis = millis;
    links.values().forEach(link -> link.latencyMillis = millis);
  }

  public void setLatency(String from, String to, long millis) {
    if (millis < 0) {
      throw new IllegalArgumentException("latency must be non-negative");
    }
    link(from, to).latencyMillis = millis;
  }

  public void setLossRate(double probability) {
    checkProbability(probability);
    defaultLossRate = probability;
    links.values().forEach(link -> link.lossRate = probability);
  }

  public void setLossRate(String from, String to, double probability) {
    checkProbability(probability);
    link(from, to).lossRate = probability;
  }

  /** {@code bytesPerSecond <= 0} means unlimited bandwidth. */
  public void setBandwidth(long bytesPerSecond) {
    defaultBandwidthBytesPerSecond = bytesPerSecond;
    links.values().forEach(link -> {
      link.bytesPerSecond = bytesPerSecond;
      resetRate(link);
    });
  }

  public void setBandwidth(String from, String to, long bytesPerSecond) {
    Link link = link(from, to);
    link.bytesPerSecond = bytesPerSecond;
    resetRate(link);
  }

  /** Drops every in-flight packet on a link, like a TCP reset. */
  public void reset(String from, String to) {
    link(from, to).epoch.incrementAndGet();
    resets.increment();
  }

  public void send(String from, String to, byte[] payload) {
    Objects.requireNonNull(payload, "payload");
    if (!receivers.containsKey(to)) {
      return;
    }
    packetsSent.increment();
    Link link = link(from, to);
    long expectedEpoch = link.epoch.get();
    if (isPartitioned(from, to)) {
      packetsDropped.increment();
      return;
    }
    if (dropsPacket(link)) {
      packetsDropped.increment();
      return;
    }

    long delayNanos = TimeUnit.MILLISECONDS.toNanos(link.latencyMillis) + link.reserveNanos(payload.length);
    scheduler.schedule(() -> deliver(from, to, payload, link, expectedEpoch),
        Math.max(0, delayNanos), TimeUnit.NANOSECONDS);
  }

  public ChaosStats stats() {
    return new ChaosStats(packetsSent.sum(), packetsDropped.sum(), packetsDelivered.sum(), resets.sum());
  }

  private void deliver(String from, String to, byte[] payload, Link link, long expectedEpoch) {
    if (link.epoch.get() != expectedEpoch || isPartitioned(from, to)) {
      packetsDropped.increment();
      return;
    }
    Consumer<byte[]> receiver = receivers.get(to);
    if (receiver == null) {
      packetsDropped.increment();
      return;
    }
    try {
      receiver.accept(payload);
      packetsDelivered.increment();
    } catch (RuntimeException e) {
      packetsDropped.increment();
      LOG.log(Level.FINE, "Chaos delivery failed from " + from + " to " + to, e);
    }
  }

  private boolean dropsPacket(Link link) {
    if (link.lossRate <= 0) {
      return false;
    }
    if (link.lossRate >= 1) {
      return true;
    }
    randomLock.lock();
    try {
      return random.nextDouble() < link.lossRate;
    } finally {
      randomLock.unlock();
    }
  }

  private Link link(String from, String to) {
    return links.computeIfAbsent(new LinkKey(from, to), ignored ->
        new Link(defaultLatencyMillis, defaultLossRate, defaultBandwidthBytesPerSecond));
  }

  private static void resetRate(Link link) {
    link.rateLock.lock();
    try {
      link.availableBytes = link.bytesPerSecond;
      link.lastNanos = System.nanoTime();
    } finally {
      link.rateLock.unlock();
    }
  }

  private static void checkProbability(double probability) {
    if (probability < 0 || probability > 1) {
      throw new IllegalArgumentException("loss probability must be in [0, 1]");
    }
  }

  @Override
  public void close() {
    heal();
    scheduler.shutdownNow();
  }
}
