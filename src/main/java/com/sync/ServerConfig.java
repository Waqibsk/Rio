package com.sync;

import java.util.Locale;

import com.protocol.FrameCodec;

/**
 * Immutable tuning knobs for the virtual-thread sync relay.
 *
 * <p>
 * All limits are hard limits: a connection that exceeds an inbound limit is
 * closed, a client that exceeds its rate bucket is throttled, and a peer whose
 * outbound queue is full loses that frame instead of growing without bound.
 */
public record ServerConfig(
    int syncPort,
    int healthPort,
    int maxSessions,
    int maxRelayOperations,
    int maxOutboundFramesPerSession,
    int maxInboundFrameBytes,
    int minChunkBytes,
    int initialChunkBytes,
    int maxChunkBytes,
    int targetSyncLagMillis,
    long rateCapacityBytes,
    long rateRefillBytesPerSecond,
    long rateWaitMillis,
    int readBufferBytes) {

  public ServerConfig {
    if (syncPort < 0 || syncPort > 65535) {
      throw new IllegalArgumentException("syncPort must be in [0, 65535]");
    }
    if (healthPort < 0 || healthPort > 65535) {
      throw new IllegalArgumentException("healthPort must be in [0, 65535]");
    }
    if (maxSessions <= 0) {
      throw new IllegalArgumentException("maxSessions must be positive");
    }
    if (maxRelayOperations <= 0) {
      throw new IllegalArgumentException("maxRelayOperations must be positive");
    }
    if (maxOutboundFramesPerSession <= 0) {
      throw new IllegalArgumentException("maxOutboundFramesPerSession must be positive");
    }
    if (maxInboundFrameBytes <= FrameCodec.HEADER_BYTES + SyncProtocol.ENVELOPE_BYTES) {
      throw new IllegalArgumentException("maxInboundFrameBytes is too small for an envelope");
    }
    if (maxInboundFrameBytes > FrameCodec.MAX_PAYLOAD_BYTES + FrameCodec.HEADER_BYTES) {
      throw new IllegalArgumentException("maxInboundFrameBytes exceeds the codec limit");
    }
    if (minChunkBytes <= 0 || maxChunkBytes < minChunkBytes) {
      throw new IllegalArgumentException("chunk bounds must satisfy 0 < min <= max");
    }
    if (initialChunkBytes < minChunkBytes || initialChunkBytes > maxChunkBytes) {
      throw new IllegalArgumentException("initialChunkBytes must be within the chunk bounds");
    }
    if (maxChunkBytes + SyncProtocol.ENVELOPE_BYTES + FrameCodec.HEADER_BYTES > maxInboundFrameBytes) {
      throw new IllegalArgumentException("an envelope chunk does not fit in maxInboundFrameBytes");
    }
    if (targetSyncLagMillis <= 0) {
      throw new IllegalArgumentException("targetSyncLagMillis must be positive");
    }
    if (rateCapacityBytes <= 0 || rateRefillBytesPerSecond <= 0) {
      throw new IllegalArgumentException("rate limits must be positive");
    }
    if (rateWaitMillis < 0) {
      throw new IllegalArgumentException("rateWaitMillis must be non-negative");
    }
    if (readBufferBytes <= 0) {
      throw new IllegalArgumentException("readBufferBytes must be positive");
    }
  }

  public static ServerConfig defaults() {
    return new ServerConfig(
        9090,
        9091,
        128,
        32,
        256,
        1024 * 1024,
        1024,
        8192,
        32 * 1024,
        50,
        256 * 1024,
        1024 * 1024,
        25,
        8192);
  }

  /**
   * Parses {@code --flag=value} / {@code --flag value} overrides of the defaults.
   */
  public static ServerConfig fromArgs(String[] args) {
    ServerConfig base = defaults();
    int syncPort = intArg(args, "--sync-port", base.syncPort());
    int healthPort = intArg(args, "--health-port", base.healthPort());
    int maxSessions = intArg(args, "--max-sessions", base.maxSessions());
    int maxChunkBytes = intArg(args, "--max-chunk-bytes", base.maxChunkBytes());
    return new ServerConfig(
        syncPort,
        healthPort,
        maxSessions,
        base.maxRelayOperations(),
        base.maxOutboundFramesPerSession(),
        base.maxInboundFrameBytes(),
        base.minChunkBytes(),
        Math.min(base.initialChunkBytes(), maxChunkBytes),
        maxChunkBytes,
        base.targetSyncLagMillis(),
        base.rateCapacityBytes(),
        base.rateRefillBytesPerSecond(),
        base.rateWaitMillis(),
        base.readBufferBytes());
  }

  private static int intArg(String[] args, String flag, int fallback) {
    for (int i = 0; i < args.length; i++) {
      String arg = args[i];
      if (arg.equals(flag)) {
        if (i + 1 >= args.length) {
          throw new IllegalArgumentException("Missing value for " + flag);
        }
        return Integer.parseInt(args[i + 1]);
      }
      String prefix = flag + "=";
      if (arg.startsWith(prefix)) {
        return Integer.parseInt(arg.substring(prefix.length()));
      }
    }
    return fallback;
  }

  @Override
  public String toString() {
    return String.format(Locale.ROOT,
        "syncPort=%d healthPort=%d maxSessions=%d maxChunkBytes=%d",
        syncPort, healthPort, maxSessions, maxChunkBytes);
  }
}
