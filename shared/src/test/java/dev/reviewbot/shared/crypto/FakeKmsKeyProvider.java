package dev.reviewbot.shared.crypto;

import java.util.Arrays;

/**
 * Deterministic KMS stand-in: the same data key every time (so only a fresh nonce can make two
 * encryptions differ), encrypted by flipping its bits. Remembers the last plain key it handed out.
 */
public final class FakeKmsKeyProvider implements KmsKeyProvider {

  private static final int DEK_BYTES = 32;

  private boolean down;
  private byte[] lastPlainKey;
  private int decryptCalls;

  public void goDown() {
    down = true;
  }

  public int decryptCalls() {
    return decryptCalls;
  }

  /** The array the caller got, not a copy: shows whether the caller wiped it. */
  public byte[] lastPlainKey() {
    return lastPlainKey;
  }

  @Override
  public DataKey generateDataKey() {
    requireUp();
    lastPlainKey = theKey();
    return new DataKey(lastPlainKey, flipped(theKey()));
  }

  @Override
  public byte[] decryptDataKey(byte[] encryptedDek) {
    decryptCalls++;
    requireUp();
    if (!Arrays.equals(flipped(encryptedDek), theKey())) {
      throw new InvalidDataKeyException(new IllegalStateException("not a blob of this KMS"));
    }
    lastPlainKey = theKey();
    return lastPlainKey;
  }

  private void requireUp() {
    if (down) {
      throw new KmsUnavailableException(new IllegalStateException("KMS is down"));
    }
  }

  private static byte[] theKey() {
    byte[] dek = new byte[DEK_BYTES];
    for (int i = 0; i < dek.length; i++) {
      dek[i] = (byte) (i + 1);
    }
    return dek;
  }

  private static byte[] flipped(byte[] bytes) {
    byte[] result = bytes.clone();
    for (int i = 0; i < result.length; i++) {
      result[i] = (byte) ~result[i];
    }
    return result;
  }
}
