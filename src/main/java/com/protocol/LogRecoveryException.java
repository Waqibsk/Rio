package com.protocol;

/**
 * Thrown when damage is found before the end of the log, where truncating would
 * lose committed data.
 */
public final class LogRecoveryException extends RuntimeException {
  public LogRecoveryException(String message) {
    super(message);
  }
}
