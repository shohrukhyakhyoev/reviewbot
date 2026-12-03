package dev.reviewbot.shared.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;

/** Envelope encryption of BYOK keys (§14.1, S-5). */
public final class KeyCryptoService {

  private static final int NONCE_BYTES = 12;
  private static final int CHECK_VALUE_BITS = 128;

  private final KmsKeyProvider kms;
  private final SecureRandom random = new SecureRandom();

  public KeyCryptoService(KmsKeyProvider kms) {
    this.kms = kms;
  }

  public EncryptedApiKey encrypt(long installationId, String apiKey, int keyVersion) {
    byte[] nonce = newNonce();
    try (DataKey dataKey = kms.generateDataKey()) {
      Cipher cipher = gcmCipher(Cipher.ENCRYPT_MODE, dataKey.plaintext(), nonce, installationId);
      byte[] ciphertext = cipher.doFinal(apiKey.getBytes(StandardCharsets.UTF_8));
      return new EncryptedApiKey(dataKey.encrypted(), nonce, ciphertext, keyVersion);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("cannot encrypt an API key", e);
    }
  }

  public String decrypt(long installationId, EncryptedApiKey stored) {
    byte[] plainDataKey = plainDataKey(stored);
    try {
      Cipher cipher = gcmCipher(Cipher.DECRYPT_MODE, plainDataKey, stored.nonce(), installationId);
      return new String(cipher.doFinal(stored.ciphertext()), StandardCharsets.UTF_8);
    } catch (GeneralSecurityException e) {
      throw unusableRow(e);
    } finally {
      Arrays.fill(plainDataKey, (byte) 0);
    }
  }

  private byte[] plainDataKey(EncryptedApiKey stored) {
    try {
      return kms.decryptDataKey(stored.encryptedDek());
    } catch (KmsUnavailableException e) {
      throw new DependencyUnavailableException(Dependency.KMS, e);
    } catch (InvalidDataKeyException e) {
      throw unusableRow(e);
    }
  }

  private static TerminalReviewException unusableRow(Exception cause) {
    return new TerminalReviewException(
        FailureClass.MISSING_OR_INVALID_API_KEY, "the stored API key cannot be decrypted", cause);
  }

  private static Cipher gcmCipher(int mode, byte[] plainDataKey, byte[] nonce, long installationId)
      throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(
        mode,
        new SecretKeySpec(plainDataKey, "AES"),
        new GCMParameterSpec(CHECK_VALUE_BITS, nonce));
    cipher.updateAAD(boundTo(installationId));
    return cipher;
  }

  private static byte[] boundTo(long installationId) {
    return ByteBuffer.allocate(Long.BYTES).putLong(installationId).array();
  }

  private byte[] newNonce() {
    byte[] nonce = new byte[NONCE_BYTES];
    random.nextBytes(nonce);
    return nonce;
  }
}
