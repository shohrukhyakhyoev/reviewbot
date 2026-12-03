package dev.reviewbot.shared.crypto;

import java.util.Arrays;
import java.util.Objects;

/** A fresh AES-256 data key in both forms; {@link #close()} wipes the plain one. */
public final class DataKey implements AutoCloseable {

  private final byte[] plaintext;
  private final byte[] encrypted;

  public DataKey(byte[] plaintext, byte[] encrypted) {
    this.plaintext = Objects.requireNonNull(plaintext, "plaintext");
    this.encrypted = Objects.requireNonNull(encrypted, "encrypted");
  }

  public byte[] plaintext() {
    return plaintext;
  }

  public byte[] encrypted() {
    return encrypted;
  }

  @Override
  public void close() {
    Arrays.fill(plaintext, (byte) 0);
  }
}
