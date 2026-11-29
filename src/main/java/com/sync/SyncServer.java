package com.sync;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.protocol.Compression;
import com.protocol.Frame;
import com.protocol.FrameCodec;
import com.protocol.FrameDecoder;
import com.protocol.MessageType;
import com.protocol.ProtocolException;
import com.sun.net.httpserver.HttpExchange;
import com.sync.Metrics.MetricsSnapshot;
import com.sun.net.httpserver.HttpServer;

/**
 * Multi-client sync relay built on one virtual thread per connection task.
 *
 * <p>Admission and fan-out are guarded by semaphores rather than pooled
 * threads (JEP 444), every peer has a bounded outbound queue, and each client
 * has its own byte-rate token bucket. Large frames are split with an adaptive
 * chunker so a slow peer cannot turn one burst into unbounded memory use.
 */
public final class SyncServer implements AutoCloseable {
  private static final Logger LOG = Logger.getLogger(SyncServer.class.getName());
  private static final long PARK_SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(1);

  private final ServerConfig config;
  private final Metrics metrics;
  private final ExecutorService virtualThreads = Executors.newVirtualThreadPerTaskExecutor();
  private final Semaphore sessionSlots;
  private final Semaphore relaySlots;
  private final ConcurrentHashMap<Long, Session> sessions = new ConcurrentHashMap<>();
  private final AtomicLong nextSessionId = new AtomicLong(1);
  private final AtomicBoolean running = new AtomicBoolean();
  private final FrameCodec codec = new FrameCodec();
  private final AdaptiveChunker chunker;

  private ServerSocket serverSocket;
  private HttpServer healthServer;
  private int boundSyncPort;
  private int boundHealthPort;

  public SyncServer(ServerConfig config) {
    this(config, new Metrics());
  }

  public SyncServer(ServerConfig config, Metrics metrics) {
    this.config = config;
    this.metrics = metrics;
    this.sessionSlots = new Semaphore(config.maxSessions());
    this.relaySlots = new Semaphore(config.maxRelayOperations());
    this.chunker = new AdaptiveChunker(
        config.minChunkBytes(),
        config.initialChunkBytes(),
        config.maxChunkBytes(),
        config.targetSyncLagMillis());
  }

  public void start() throws IOException {
    if (!running.compareAndSet(false, true)) {
      throw new IllegalStateException("SyncServer already started");
    }
    try {
      serverSocket = new ServerSocket(config.syncPort());
      boundSyncPort = serverSocket.getLocalPort();

      healthServer = HttpServer.create(new InetSocketAddress(config.healthPort()), 0);
      boundHealthPort = healthServer.getAddress().getPort();
      healthServer.setExecutor(virtualThreads);
      healthServer.createContext("/health", this::handleHealth);
      healthServer.createContext("/metrics", this::handleMetrics);
      healthServer.start();

      virtualThreads.submit(this::acceptLoop);
    } catch (IOException e) {
      running.set(false);
      closeQuietly(serverSocket);
      if (healthServer != null) {
        healthServer.stop(0);
      }
      throw e;
    }
  }

  public int boundSyncPort() {
    return boundSyncPort;
  }

  public int boundHealthPort() {
    return boundHealthPort;
  }

  public MetricsSnapshot metrics() {
    return metrics.snapshot();
  }

  public int activeSessions() {
    return sessions.size();
  }

  private void acceptLoop() {
    while (running.get()) {
      final Socket socket;
      try {
        socket = serverSocket.accept();
      } catch (IOException e) {
        if (running.get()) {
          LOG.log(Level.WARNING, "Sync accept loop stopped", e);
        }
        return;
      }

      if (!sessionSlots.tryAcquire()) {
        metrics.sessionRejected();
        closeQuietly(socket);
        continue;
      }
      virtualThreads.submit(() -> handleConnection(socket));
    }
  }

  private void handleConnection(Socket socket) {
    Session session = null;
    try {
      socket.setTcpNoDelay(true);
      FrameReader reader = new FrameReader(
          sessionInput(socket), new FrameDecoder(), config.readBufferBytes(), config.maxInboundFrameBytes());

      Frame hello = reader.next();
      if (hello == null || hello.type() != MessageType.PING || hello.payload().length != Long.BYTES) {
        metrics.sessionRejected();
        return;
      }

      long requestedId = SyncProtocol.clientId(hello.payload());
      long sessionId = allocateSessionId(requestedId);
      if (sessionId < 0) {
        metrics.sessionRejected();
        return;
      }

      session = new Session(sessionId, socket, config);
      if (sessions.putIfAbsent(sessionId, session) != null) {
        metrics.sessionRejected();
        session.close();
        session = null;
        return;
      }
      metrics.sessionOpened();
      session.sendInitial(codec.encode(
          new Frame(MessageType.PING, Compression.NONE, SyncProtocol.sessionId(sessionId))));

      virtualThreads.submit(session::writeLoop);
      readLoop(session, reader);
    } catch (IOException | ProtocolException e) {
      LOG.log(Level.FINE, "Sync session ended: " + e.getMessage());
    } finally {
      if (session != null) {
        closeSession(session);
      }
      sessionSlots.release();
    }
  }

  private InputStream sessionInput(Socket socket) throws IOException {
    return socket.getInputStream();
  }

  private long allocateSessionId(long requestedId) {
    if (requestedId != 0) {
      return requestedId;
    }
    for (int attempt = 0; attempt < 1000; attempt++) {
      long generated = nextSessionId.getAndIncrement();
      if (!sessions.containsKey(generated)) {
        return generated;
      }
    }
    return -1;
  }

  /** Reads client frames until disconnect; heartbeat and ACK frames are not relayed. */
  private void readLoop(Session session, FrameReader reader) throws IOException {
    while (running.get() && !session.isClosed()) {
      Frame frame = reader.next();
      if (frame == null) {
        return;
      }
      if (frame.type() == MessageType.PING || frame.type() == MessageType.ACK) {
        continue;
      }
      if (frame.type() != MessageType.DELTA && frame.type() != MessageType.SNAPSHOT) {
        throw new ProtocolException("Unexpected frame type: " + frame.type());
      }

      long startedNanos = System.nanoTime();
      long sequence = session.nextSequence();
      int meteredBytes = Math.max(1, frame.payload().length);
      if (!session.limiter().tryConsume(meteredBytes) && !awaitToken(session.limiter(), meteredBytes)) {
        metrics.frameThrottled();
        metrics.frameDropped();
        sendAck(session, sequence, 0, 0);
        continue;
      }

      metrics.frameReceived();
      publish(session, frame.type(), frame.payload(), sequence, startedNanos);
    }
  }

  /** Waits at most the configured budget for a rate token, then drops. */
  private boolean awaitToken(TokenBucket limiter, long permits) {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.rateWaitMillis());
    while (running.get()) {
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0) {
        return false;
      }
      LockSupport.parkNanos(Math.min(remaining, PARK_SLICE_NANOS));
      if (limiter.tryConsume(permits)) {
        return true;
      }
    }
    return false;
  }

  private void publish(
      Session source, MessageType type, byte[] payload, long sequence, long startedNanos) {
    if (!relaySlots.tryAcquire()) {
      metrics.frameThrottled();
      metrics.frameDropped();
      sendAck(source, sequence, 0, 0);
      return;
    }
    try {
      int chunkSize = chunker.nextChunkSize(
          maxOutboundDepth(), config.maxOutboundFramesPerSession(), metrics.averageSyncLagMillis());
      java.util.List<byte[]> fragments = SyncProtocol.chunks(payload, chunkSize);

      Session[] targets = sessions.values().stream()
          .filter(target -> target != source && !target.isClosed())
          .toArray(Session[]::new);
      int delivered = 0;
      for (Session target : targets) {
        for (int index = 0; index < fragments.size(); index++) {
          byte[] envelope = SyncProtocol.encodeEnvelope(
              source.id(), sequence, index, fragments.size(), fragments.get(index));
          byte[] encoded = codec.encode(new Frame(type, Compression.NONE, envelope));
          if (target.offer(encoded)) {
            delivered++;
            metrics.frameRelayed(encoded.length);
          } else {
            metrics.frameDropped();
          }
        }
      }
      sendAck(source, sequence, fragments.size(), delivered);
      metrics.recordSyncLagNanos(System.nanoTime() - startedNanos);
    } finally {
      relaySlots.release();
    }
  }

  private void sendAck(Session session, long sequence, int chunks, int delivered) {
    byte[] ack = SyncProtocol.encodeAck(new SyncProtocol.Ack(session.id(), sequence, chunks, delivered));
    session.offer(codec.encode(Frame.ack(ack)));
  }

  private int maxOutboundDepth() {
    int max = 0;
    for (Session session : sessions.values()) {
      max = Math.max(max, session.pendingFrames());
    }
    return max;
  }

  private void closeSession(Session session) {
    sessions.remove(session.id(), session);
    session.close();
    metrics.sessionClosed();
  }

  private void handleHealth(HttpExchange exchange) {
    MetricsSnapshot snapshot = metrics.snapshot();
    String status = snapshot.activeSessions() >= config.maxSessions() ? "saturated" : "ok";
    String json = String.format(Locale.ROOT,
        "{\"status\":\"%s\",\"maxSessions\":%d,\"activeSessions\":%d,"
            + "\"throttledFrames\":%d,\"droppedFrames\":%d,"
            + "\"averageSyncLagMillis\":%d,\"maxSyncLagMillis\":%d}",
        status, config.maxSessions(), snapshot.activeSessions(), snapshot.throttledFrames(),
        snapshot.droppedFrames(), snapshot.averageSyncLagMillis(), snapshot.maxSyncLagMillis());
    respond(exchange, 200, json);
  }

  private void handleMetrics(HttpExchange exchange) {
    respond(exchange, 200, metrics.snapshot().toJson());
  }

  private static void respond(HttpExchange exchange, int status, String body) {
    byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    try {
      exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
      exchange.sendResponseHeaders(status, bytes.length);
      try (var out = exchange.getResponseBody()) {
        out.write(bytes);
      }
    } catch (IOException e) {
      LOG.log(Level.FINE, "Could not write health response: " + e.getMessage());
    } finally {
      exchange.close();
    }
  }

  /** Closes a client socket, ignoring failures during shutdown. */
  private static void closeQuietly(Socket socket) {
    try {
      socket.close();
    } catch (IOException ignored) {
    }
  }

  /** Closes the listening socket, ignoring failures during shutdown. */
  private static void closeQuietly(ServerSocket socket) {
    if (socket == null) {
      return;
    }
    try {
      socket.close();
    } catch (IOException ignored) {
    }
  }

  public void stop() {
    if (!running.compareAndSet(true, false)) {
      return;
    }
    closeQuietly(serverSocket);
    if (healthServer != null) {
      healthServer.stop(0);
    }
    for (Session session : sessions.values().toArray(Session[]::new)) {
      closeSession(session);
    }
    virtualThreads.shutdownNow();
  }

  @Override
  public void close() {
    stop();
  }

  /** Incremental frame reader with a hard cap on buffered inbound bytes. */
  private static final class FrameReader {
    private final InputStream input;
    private final FrameDecoder decoder;
    private final byte[] buffer;
    private final int maxBufferedBytes;
    private final ArrayDeque<Frame> ready = new ArrayDeque<>();

    FrameReader(InputStream input, FrameDecoder decoder, int bufferBytes, int maxBufferedBytes) {
      this.input = input;
      this.decoder = decoder;
      this.buffer = new byte[bufferBytes];
      this.maxBufferedBytes = maxBufferedBytes;
    }

    Frame next() throws IOException {
      while (!ready.isEmpty()) {
        return ready.removeFirst();
      }
      while (true) {
        int read = input.read(buffer);
        if (read < 0) {
          return null;
        }
        if (decoder.pendingBytes() + read > maxBufferedBytes) {
          throw new ProtocolException("Inbound frame exceeds " + maxBufferedBytes + " bytes");
        }
        ready.addAll(decoder.accept(ByteBuffer.wrap(buffer, 0, read)));
        if (!ready.isEmpty()) {
          return ready.removeFirst();
        }
      }
    }
  }
}
