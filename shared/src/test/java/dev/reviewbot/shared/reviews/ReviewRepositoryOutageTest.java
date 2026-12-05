package dev.reviewbot.shared.reviews;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;

/** The gate calls (§7.1 steps 2, 2.5, 3) park on Postgres when the database is down (P1-4). */
class ReviewRepositoryOutageTest {

  private static final ReviewKey KEY = new ReviewKey(12345L, "acme/app", 17, "abc123", 1);

  private final ReviewRepository repository = new ReviewRepository(new DownDatabase(), Duration.ofMinutes(10));

  static List<Consumer<ReviewRepository>> gateCalls() {
    return List.of(
        r -> r.countInFlight(12345L),
        r -> r.skip(KEY, Instant.EPOCH, FailureClass.PR_CLOSED),
        r -> r.skip(KEY, Instant.EPOCH, FailureClass.AUTHOR_NOT_PERMITTED));
  }

  @ParameterizedTest
  @MethodSource("gateCalls")
  void aDatabaseOutageParksOnPostgres(Consumer<ReviewRepository> call) {
    DependencyUnavailableException e =
        catchThrowableOfType(() -> call.accept(repository), DependencyUnavailableException.class);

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

    @Override
    public int update(String sql, Object... args) {
      throw new DataAccessResourceFailureException("connection refused");
    }
  }
}
