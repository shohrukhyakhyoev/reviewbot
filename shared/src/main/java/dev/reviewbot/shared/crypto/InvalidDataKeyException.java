package dev.reviewbot.shared.crypto;

/** KMS answered that the encrypted data key is not one it can decrypt. */
public class InvalidDataKeyException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public InvalidDataKeyException(Throwable cause) {
    super("encrypted data key rejected by KMS", cause);
  }
}
