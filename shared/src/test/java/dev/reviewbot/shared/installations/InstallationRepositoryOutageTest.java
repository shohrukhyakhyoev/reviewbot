package dev.reviewbot.shared.installations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;

/** Every read parks on Postgres when the database is down, so no caller has to remember it. */
class InstallationRepositoryOutageTest {

  private final InstallationRepository repository = new InstallationRepository(new DownDatabase());

  static List<Consumer<InstallationRepository>> everyRead() {
    return List.of(
        r -> r.hasApiKey(42L), r -> r.findEncryptedApiKey(42L), r -> r.findDefaultModel(42L));
  }

  @ParameterizedTest
  @MethodSource("everyRead")
  void aDatabaseOutageParksOnPostgres(Consumer<InstallationRepository> read) {
    DependencyUnavailableException e =
        catchThrowableOfType(() -> read.accept(repository), DependencyUnavailableException.class);

    assertThat(e).isNotNull();
    assertThat(e.dependency()).isEqualTo(Dependency.POSTGRES);
  }

  private static final class DownDatabase extends JdbcTemplate {

    @Override
    public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
      throw new DataAccessResourceFailureException("connection refused");
    }

    @Override
    public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
      throw new DataAccessResourceFailureException("connection refused");
    }
  }
}
