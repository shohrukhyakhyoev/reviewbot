package dev.reviewbot.shared.crypto;

/** KMS gave no verdict: timeout, throttling, 5xx, or our own credentials or configuration. */
public class KmsUnavailableException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public KmsUnavailableException(Throwable cause) {
    super("KMS unavailable", cause);
  }
}
