package dev.reviewbot.shared.installations;

import java.util.Optional;
import java.util.function.Supplier;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.reviewbot.shared.crypto.EncryptedApiKey;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;

/**
 * Read side of {@code installations} (§5.1). The key stays ciphertext here: it is decrypted only in
 * the adapter call path (E5-3), and is never put in a record, whose toString would print it. A
 * database failure leaves as {@link DependencyUnavailableException} (POSTGRES), so it parks.
 */
public final class InstallationRepository {

  private final JdbcTemplate jdbc;

  public InstallationRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** §7.1 step 2.6: false for no row, no key, or a cleared key. Does not load the key bytes. */
  public boolean hasApiKey(long installationId) {
    return read(
        () ->
            jdbc.queryForObject(
                """
                SELECT EXISTS (
                  SELECT 1 FROM installations
                   WHERE installation_id = ? AND api_key_ciphertext IS NOT NULL
                )
                """,
                Boolean.class,
                installationId));
  }

  /** The stored BYOK key, still encrypted; empty when there is no row or no key. */
  public Optional<EncryptedApiKey> findEncryptedApiKey(long installationId) {
    return read(
        () ->
            jdbc
                .query(
                    """
                    SELECT api_key_encrypted_dek, api_key_nonce, api_key_ciphertext, api_key_version
                      FROM installations
                     WHERE installation_id = ? AND api_key_ciphertext IS NOT NULL
                    """,
                    (rs, rowNum) ->
                        new EncryptedApiKey(
                            rs.getBytes("api_key_encrypted_dek"),
                            rs.getBytes("api_key_nonce"),
                            rs.getBytes("api_key_ciphertext"),
                            rs.getInt("api_key_version")),
                    installationId)
                .stream()
                .findFirst());
  }

  /** The installation's model; empty for an unknown installation (the column default lives in SQL). */
  public Optional<String> findDefaultModel(long installationId) {
    return read(
        () ->
            jdbc
                .query(
                    "SELECT default_model FROM installations WHERE installation_id = ?",
                    (rs, rowNum) -> rs.getString("default_model"),
                    installationId)
                .stream()
                .findFirst());
  }

  private static <T> T read(Supplier<T> query) {
    try {
      return query.get();
    } catch (DataAccessException e) {
      throw new DependencyUnavailableException(Dependency.POSTGRES, e);
    }
  }
}
