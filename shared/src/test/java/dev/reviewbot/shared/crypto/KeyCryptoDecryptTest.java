package dev.reviewbot.shared.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;

class KeyCryptoDecryptTest {

  private static final long ACME = 42L;
  private static final long MALLORY = 43L;
  private static final String KEY = "sk-ant-abc";

  private final FakeKmsKeyProvider kms = new FakeKmsKeyProvider();
  private final KeyCryptoService crypto = new KeyCryptoService(kms);

  @ParameterizedTest
  @ValueSource(strings = {KEY, "sk-ant-é中", "x"})
  void whatWasSavedComesBack(String apiKey) {
    assertThat(crypto.decrypt(ACME, crypto.encrypt(ACME, apiKey, 1))).isEqualTo(apiKey);
  }

  @Test
  void aRowSavedBeforeARestartIsStillReadable() {
    EncryptedApiKey stored = crypto.encrypt(ACME, KEY, 1);

    assertThat(new KeyCryptoService(new FakeKmsKeyProvider()).decrypt(ACME, stored)).isEqualTo(KEY);
  }

  @Test
  void aRowCopiedToAnotherInstallationIsRefused() {
    EncryptedApiKey acmesRow = crypto.encrypt(ACME, KEY, 1);

    assertInvalidKey(MALLORY, acmesRow);
  }

  @Test
  void aChangeInAnyByteOfTheCiphertextIsNoticed() {
    EncryptedApiKey good = crypto.encrypt(ACME, KEY, 1);
    for (int i = 0; i < good.ciphertext().length; i++) {
      assertInvalidKey(
          ACME, new EncryptedApiKey(good.encryptedDek(), good.nonce(), flipBit(good.ciphertext(), i), 1));
    }
  }

  @Test
  void aChangeInAnyByteOfTheNonceIsNoticed() {
    EncryptedApiKey good = crypto.encrypt(ACME, KEY, 1);
    for (int i = 0; i < good.nonce().length; i++) {
      assertInvalidKey(
          ACME, new EncryptedApiKey(good.encryptedDek(), flipBit(good.nonce(), i), good.ciphertext(), 1));
    }
  }

  @Test
  void aChangedEncryptedDataKeyIsNoticed() {
    EncryptedApiKey good = crypto.encrypt(ACME, KEY, 1);

    assertInvalidKey(
        ACME, new EncryptedApiKey(flipBit(good.encryptedDek(), 0), good.nonce(), good.ciphertext(), 1));
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 11})
  void aNonceOfTheWrongLengthIsRefused(int length) {
    EncryptedApiKey good = crypto.encrypt(ACME, KEY, 1);

    assertInvalidKey(
        ACME,
        new EncryptedApiKey(
            good.encryptedDek(), Arrays.copyOf(good.nonce(), length), good.ciphertext(), 1));
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 15, 25})
  void aCutOffCiphertextIsRefused(int length) {
    EncryptedApiKey good = crypto.encrypt(ACME, KEY, 1);

    assertInvalidKey(
        ACME,
        new EncryptedApiKey(
            good.encryptedDek(), good.nonce(), Arrays.copyOf(good.ciphertext(), length), 1));
  }

  // Nothing is known about the customer's key here, so it must not be called invalid.
  @Test
  void withKmsDownTheReviewIsParkedNotFailed() {
    EncryptedApiKey stored = crypto.encrypt(ACME, KEY, 1);
    kms.goDown();

    DependencyUnavailableException e =
        catchThrowableOfType(
            () -> crypto.decrypt(ACME, stored), DependencyUnavailableException.class);

    assertThat(e).isNotNull();
    assertThat(e.dependency()).isEqualTo(Dependency.KMS);
  }

  @Test
  void thePlainDataKeyIsWipedAfterADecrypt() {
    crypto.decrypt(ACME, crypto.encrypt(ACME, KEY, 1));

    assertThat(kms.lastPlainKey()).containsOnly(0);
  }

  @Test
  void thePlainDataKeyIsWipedAfterAFailedDecrypt() {
    EncryptedApiKey good = crypto.encrypt(ACME, KEY, 1);

    assertInvalidKey(
        ACME, new EncryptedApiKey(good.encryptedDek(), good.nonce(), flipBit(good.ciphertext(), 0), 1));

    assertThat(kms.lastPlainKey()).containsOnly(0);
  }

  private void assertInvalidKey(long installationId, EncryptedApiKey stored) {
    TerminalReviewException e =
        catchThrowableOfType(
            () -> crypto.decrypt(installationId, stored), TerminalReviewException.class);

    assertThat(e).as("decrypt must refuse the row").isNotNull();
    assertThat(e.failureClass()).isEqualTo(FailureClass.MISSING_OR_INVALID_API_KEY);
    StringWriter trace = new StringWriter();
    e.printStackTrace(new PrintWriter(trace));
    assertThat(trace.toString()).doesNotContain(KEY);
  }

  private static byte[] flipBit(byte[] bytes, int index) {
    byte[] changed = bytes.clone();
    changed[index] ^= 1;
    return changed;
  }
}
