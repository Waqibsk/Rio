package com.sync;

import java.util.Locale;

/** Entry point for the standalone sync relay. */
public final class SyncApplication {
  private SyncApplication() {
  }

  public static void main(String[] args) throws Exception {
    ServerConfig config = ServerConfig.fromArgs(args);
    SyncServer server = new SyncServer(config);
    server.start();
    Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "sync-shutdown"));

    System.out.println(String.format(Locale.ROOT,
        "Rio sync relay started: sync=%d health=%d maxSessions=%d%n"
            + "Health: http://localhost:%d/health  Metrics: http://localhost:%d/metrics",
        server.boundSyncPort(), server.boundHealthPort(), config.maxSessions(),
        server.boundHealthPort(), server.boundHealthPort()));
  }
}
