package dev.reviewbot.shared.crypto;

/** The KMS seam (O13): the gateway may only generate data keys, the workers may only decrypt them. */
public interface KmsKeyProvider {

  /** Throws {@link KmsUnavailableException} when KMS cannot answer. */
  DataKey generateDataKey();

  /** Throws {@link KmsUnavailableException}, or {@link InvalidDataKeyException} for a bad blob. */
  byte[] decryptDataKey(byte[] encryptedDek);
}
