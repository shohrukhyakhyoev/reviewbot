package dev.reviewbot.shared.installations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;

import dev.reviewbot.shared.crypto.EncryptedApiKey;
import dev.reviewbot.shared.reviews.PostgresTestSupport;

class InstallationRepositoryTest extends PostgresTestSupport {

  private static final long INSTALLATION = 42L;
  private static final byte[] DEK = {9, 8, (byte) 0x80};
  private static final byte[] NONCE = {5, 6, 7};
  private static final byte[] CIPHERTEXT = {1, 2, 3, 4, (byte) 0xFF};

  private final InstallationRepository repository = new InstallationRepository(JDBC);

  @Test
  void aStoredKeyIsPresentAndReadBackByteForByte() {
    insertKey(INSTALLATION);

    assertThat(repository.hasApiKey(INSTALLATION)).isTrue();
    EncryptedApiKey key = repository.findEncryptedApiKey(INSTALLATION).orElseThrow();
    assertThat(key.encryptedDek()).isEqualTo(DEK);
    assertThat(key.nonce()).isEqualTo(NONCE);
    assertThat(key.ciphertext()).isEqualTo(CIPHERTEXT);
    assertThat(key.keyVersion()).isEqualTo(3);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "api_key_encrypted_dek", "api_key_nonce", "api_key_ciphertext", "api_key_version"
      })
  void aPartlyStoredKeyIsRejectedByTheTable(String missingColumn) {
    insertKey(INSTALLATION);

    assertThatThrownBy(() -> JDBC.update("UPDATE installations SET " + missingColumn + " = NULL"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void anInstallationWithoutAKeyHasNone() {
    JDBC.update("INSERT INTO installations (installation_id) VALUES (?)", INSTALLATION);

    assertThat(repository.hasApiKey(INSTALLATION)).isFalse();
    assertThat(repository.findEncryptedApiKey(INSTALLATION)).isEmpty();
  }

  @Test
  void anUnknownInstallationHasNoKeyAndNoModel() {
    assertThat(repository.hasApiKey(INSTALLATION)).isFalse();
    assertThat(repository.findEncryptedApiKey(INSTALLATION)).isEmpty();
    assertThat(repository.findDefaultModel(INSTALLATION)).isEmpty();
  }

  @Test
  void anotherInstallationsKeyDoesNotCount() {
    insertKey(99L);

    assertThat(repository.hasApiKey(INSTALLATION)).isFalse();
  }

  @Test
  void theDefaultModelIsTheColumnDefaultUnlessSet() {
    JDBC.update("INSERT INTO installations (installation_id) VALUES (?)", INSTALLATION);
    assertThat(repository.findDefaultModel(INSTALLATION)).hasValue("claude-sonnet-4-6");

    JDBC.update(
        "UPDATE installations SET default_model = 'claude-opus-4-1' WHERE installation_id = ?",
        INSTALLATION);
    assertThat(repository.findDefaultModel(INSTALLATION)).hasValue("claude-opus-4-1");
  }

  private static void insertKey(long installationId) {
    JDBC.update(
        """
        INSERT INTO installations (installation_id, api_key_encrypted_dek, api_key_nonce,
                                   api_key_ciphertext, api_key_version)
        VALUES (?, ?, ?, ?, 3)
        """,
        installationId,
        DEK,
        NONCE,
        CIPHERTEXT);
  }
}
