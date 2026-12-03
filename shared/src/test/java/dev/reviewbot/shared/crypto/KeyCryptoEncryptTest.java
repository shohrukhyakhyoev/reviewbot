package dev.reviewbot.shared.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;

import org.junit.jupiter.api.Test;

class KeyCryptoEncryptTest {

  private static final long ACME = 42L;
  private static final String KEY = "sk-ant-abc";
  private static final int GCM_TAG_BYTES = 16;

  private final FakeKmsKeyProvider kms = new FakeKmsKeyProvider();
  private final KeyCryptoService crypto = new KeyCryptoService(kms);

  @Test
  void theNonceHas96Bits() {
    assertThat(crypto.encrypt(ACME, KEY, 1).nonce()).hasSize(12);
  }

  // The fake KMS hands out the same data key every time, so only the nonce can make a difference.
  @Test
  void theSameKeySavedAThousandTimesNeverRepeatsANonceOrACiphertext() {
    Set<String> nonces = new HashSet<>();
    Set<String> ciphertexts = new HashSet<>();
    for (int i = 0; i < 1_000; i++) {
      EncryptedApiKey stored = crypto.encrypt(ACME, KEY, 1);
      nonces.add(hex(stored.nonce()));
      ciphertexts.add(hex(stored.ciphertext()));
    }

    assertThat(nonces).hasSize(1_000);
    assertThat(ciphertexts).hasSize(1_000);
  }

  // A counter would pass the test above and start again at 0 after every restart.
  @Test
  void aRestartedServiceDoesNotRepeatNonces() {
    EncryptedApiKey before = new KeyCryptoService(kms).encrypt(ACME, KEY, 1);
    EncryptedApiKey after = new KeyCryptoService(kms).encrypt(ACME, KEY, 1);

    assertThat(before.nonce()).isNotEqualTo(after.nonce());
  }

  @Test
  void theCiphertextIsTheTextPlusAFullCheckValue() {
    byte[] ciphertext = crypto.encrypt(ACME, KEY, 1).ciphertext();

    assertThat(ciphertext).hasSize(KEY.length() + GCM_TAG_BYTES);
    assertThat(new String(ciphertext, StandardCharsets.ISO_8859_1)).doesNotContain(KEY);
  }

  @Test
  void theDataKeyIsStoredOnlyInItsEncryptedForm() {
    byte[] encryptedDek = crypto.encrypt(ACME, KEY, 1).encryptedDek();

    assertThat(encryptedDek).isEqualTo(new FakeKmsKeyProvider().generateDataKey().encrypted());
  }

  @Test
  void theKeyVersionIsKept() {
    assertThat(crypto.encrypt(ACME, KEY, 7).keyVersion()).isEqualTo(7);
  }

  @Test
  void thePlainDataKeyIsWiped() {
    crypto.encrypt(ACME, KEY, 1);

    assertThat(kms.lastPlainKey()).containsOnly(0);
  }

  @Test
  void withKmsDownNothingIsEncrypted() {
    kms.goDown();

    assertThatExceptionOfType(KmsUnavailableException.class)
        .isThrownBy(() -> crypto.encrypt(ACME, KEY, 1));
  }

  private static String hex(byte[] bytes) {
    return HexFormat.of().formatHex(bytes);
  }
}
