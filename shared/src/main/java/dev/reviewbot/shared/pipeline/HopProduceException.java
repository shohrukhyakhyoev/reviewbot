package dev.reviewbot.shared.pipeline;

/** The broker did not acknowledge a hop record (error, timeout or interrupt). */
public class HopProduceException extends RuntimeException {

  public HopProduceException(String message, Throwable cause) {
    super(message, cause);
  }
}
