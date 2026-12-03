package dev.reviewbot.shared.crypto;

import java.util.Objects;

/** The four stored fields of one BYOK key (S-5). The arrays are not copied; treat them as read-only. */
public record EncryptedApiKey(byte[] encryptedDek, byte[] nonce, byte[] ciphertext, int keyVersion) {

  public EncryptedApiKey {
    Objects.requireNonNull(encryptedDek, "encryptedDek");
    Objects.requireNonNull(nonce, "nonce");
    Objects.requireNonNull(ciphertext, "ciphertext");
  }

  @Override
  public String toString() {
    return "EncryptedApiKey[keyVersion=" + keyVersion + "]";
  }
}
