package com.sync;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

import com.protocol.Compression;
import com.protocol.Frame;
import com.protocol.MessageType;

class SyncServerTest {
  @Test
  void relaysDeltaToEveryOtherSessionAndAcknowledgesSource() throws Exception {
    ServerConfig config = config(4, 1024, 1024 * 1024, 1024 * 1024, 10, 32);
    try (SyncServer server = new SyncServer(config)) {
      server.start();
      try (TestClient source = new TestClient(server.boundSyncPort());
          TestClient first = new TestClient(server.boundSyncPort());
          TestClient second = new TestClient(server.boundSyncPort())) {
        long sourceId = source.handshake(11);
        first.handshake(22);
        second.handshake(33);

        byte[] payload = "hello delta".getBytes(StandardCharsets.UTF_8);
        source.send(Frame.delta(payload));

        assertEnvelope(first.next(), MessageType.DELTA, sourceId, payload, 0, 1);
        assertEnvelope(second.next(), MessageType.DELTA, sourceId, payload, 0, 1);

        Frame ack = source.next();
        assertEquals(MessageType.ACK, ack.type());
        SyncProtocol.Ack decoded = SyncProtocol.decodeAck(ack.payload());
        assertEquals(sourceId, decoded.sessionId());
        assertEquals(1L, decoded.sequence());
        assertEquals(1, decoded.chunks());
        assertEquals(2, decoded.delivered());

        awaitUntil(() -> server.metrics().framesRelayed() == 2, "two relayed frames");
        awaitUntil(() -> server.activeSessions() == 3, "three active sessions");
        assertTrue(server.metrics().averageSyncLagMillis() >= 0);
      }
    }
  }

  @Test
  void reassemblesFramesSplitByTheChunkerAndByTheSocket() throws Exception {
    ServerConfig config = config(2, 64, 1024 * 1024, 1024 * 1024, 10, 64);
    try (SyncServer server = new SyncServer(config)) {
      server.start();
      try (TestClient source = new TestClient(server.boundSyncPort());
          TestClient peer = new TestClient(server.boundSyncPort())) {
        long sourceId = source.handshake(1);
        peer.handshake(2);

        byte[] payload = new byte[500];
        for (int i = 0; i < payload.length; i++) {
          payload[i] = (byte) i;
        }
        source.sendSplit(Frame.delta(payload));

        ByteArrayOutputStream rebuilt = new ByteArrayOutputStream();
        SyncProtocol.Envelope first = SyncProtocol.decodeEnvelope(peer.next().payload());
        int total = first.chunkCount();
        assertEquals(8, total);
        rebuilt.writeBytes(first.chunk());
        for (int index = 1; index < total; index++) {
          SyncProtocol.Envelope envelope = SyncProtocol.decodeEnvelope(peer.next().payload());
          assertEquals(sourceId, envelope.sessionId());
          assertEquals(index, envelope.chunkIndex());
          assertEquals(total, envelope.chunkCount());
          rebuilt.writeBytes(envelope.chunk());
        }
        assertArrayEquals(payload, rebuilt.toByteArray());

        SyncProtocol.Ack ack = SyncProtocol.decodeAck(source.next().payload());
        assertEquals(total, ack.chunks());
        assertEquals(total, ack.delivered());
      }
    }
  }

  @Test
  void rejectsSessionsBeyondTheAdmissionSemaphore() throws Exception {
    ServerConfig config = config(1, 1024, 1024 * 1024, 1024 * 1024, 10, 16);
    try (SyncServer server = new SyncServer(config)) {
      server.start();
      try (TestClient first = new TestClient(server.boundSyncPort());
          TestClient second = new TestClient(server.boundSyncPort())) {
        first.handshake(1);
        assertThrows(IOException.class, () -> second.handshake(2));
        awaitUntil(() -> server.metrics().rejectedSessions() >= 1, "a rejected session");
        assertEquals(1, server.activeSessions());
      }
    }
  }

  @Test
  void throttlesAndDropsFramesOverThePerClientRate() throws Exception {
    ServerConfig config = config(2, 1024, 16, 1, 0, 16);
    try (SyncServer server = new SyncServer(config)) {
      server.start();
      try (TestClient source = new TestClient(server.boundSyncPort());
          TestClient peer = new TestClient(server.boundSyncPort())) {
        source.handshake(1);
        peer.handshake(2);

        source.send(Frame.delta(new byte[100]));
        awaitUntil(() -> server.metrics().throttledFrames() >= 1, "a throttled frame");

        SyncProtocol.Ack ack = SyncProtocol.decodeAck(source.next().payload());
        assertEquals(0, ack.chunks());
        assertEquals(0, ack.delivered());
        assertEquals(1, server.metrics().droppedFrames());
        assertEquals(0, server.metrics().framesRelayed());
      }
    }
  }

  @Test
  void healthAndMetricsExposeSessionsThrottlingDropsAndLag() throws Exception {
    ServerConfig config = config(4, 1024, 1024 * 1024, 1024 * 1024, 10, 16);
    try (SyncServer server = new SyncServer(config)) {
      server.start();
      try (TestClient first = new TestClient(server.boundSyncPort());
          TestClient second = new TestClient(server.boundSyncPort())) {
        first.handshake(1);
        second.handshake(2);
        awaitUntil(() -> server.activeSessions() == 2, "two active sessions");

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        HttpResponse<String> health = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.boundHealthPort() + "/health"))
                .timeout(Duration.ofSeconds(2)).build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, health.statusCode());
        assertTrue(health.body().contains("\"activeSessions\":2"), health.body());
        assertTrue(health.body().contains("\"throttledFrames\""), health.body());
        assertTrue(health.body().contains("\"droppedFrames\""), health.body());
        assertTrue(health.body().contains("\"averageSyncLagMillis\""), health.body());

        HttpResponse<String> metrics = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.boundHealthPort() + "/metrics"))
                .timeout(Duration.ofSeconds(2)).build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, metrics.statusCode());
        assertTrue(metrics.body().contains("\"framesReceived\""), metrics.body());
      }
    }
  }

  @Test
  void closingSessionReleasesItsAdmissionPermit() throws Exception {
    ServerConfig config = config(1, 1024, 1024 * 1024, 1024 * 1024, 10, 16);
    try (SyncServer server = new SyncServer(config)) {
      server.start();
      try (TestClient first = new TestClient(server.boundSyncPort())) {
        first.handshake(1);
        assertEquals(1, server.activeSessions());
      }
      awaitUntil(() -> server.activeSessions() == 0, "session cleanup");
      try (TestClient second = new TestClient(server.boundSyncPort())) {
        assertTrue(second.handshake(2) > 0);
      }
    }
  }

  private static void assertEnvelope(Frame frame, MessageType type, long sourceId,
      byte[] payload, int index, int count) {
    assertEquals(type, frame.type());
    assertEquals(Compression.NONE, frame.compression());
    SyncProtocol.Envelope envelope = SyncProtocol.decodeEnvelope(frame.payload());
    assertEquals(sourceId, envelope.sessionId());
    assertEquals(index, envelope.chunkIndex());
    assertEquals(count, envelope.chunkCount());
    assertArrayEquals(payload, envelope.chunk());
  }

  private static ServerConfig config(int maxSessions, int chunkBytes, long capacity,
      long refill, long waitMillis, int queueCapacity) {
    ServerConfig base = ServerConfig.defaults();
    return new ServerConfig(
        0,
        0,
        maxSessions,
        4,
        queueCapacity,
        base.maxInboundFrameBytes(),
        chunkBytes,
        chunkBytes,
        chunkBytes,
        base.targetSyncLagMillis(),
        capacity,
        refill,
        waitMillis,
        base.readBufferBytes());
  }

  private static void awaitUntil(BooleanSupplier condition, String description) throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
    while (!condition.getAsBoolean()) {
      if (System.nanoTime() >= deadline) {
        fail("Timed out waiting for " + description);
      }
      Thread.sleep(10);
    }
  }
}
