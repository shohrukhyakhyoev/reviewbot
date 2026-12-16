package dev.reviewbot.shared.reviews;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;

/** The pipeline's Postgres calls (§7.1 steps 2, 2.5, 3, 6, 12a) park when the database is down (P1-4). */
class ReviewRepositoryOutageTest {

  private static final ReviewKey KEY = new ReviewKey(12345L, "acme/app", 17, "abc123", 1);
  private static final ClaimRequest CLAIM = new ClaimRequest(KEY, Instant.EPOCH, false, false);

  private final ReviewRepository repository = new ReviewRepository(new DownDatabase(), Duration.ofMinutes(10));

  static List<Consumer<ReviewRepository>> pipelineCalls() {
    return List.of(
        r -> r.countInFlight(12345L),
        r -> r.skip(KEY, Instant.EPOCH, FailureClass.PR_CLOSED),
        r -> r.skip(KEY, Instant.EPOCH, FailureClass.AUTHOR_NOT_PERMITTED),
        r -> r.claim(CLAIM),
        r -> r.stampPostAttempt(42L),
        r -> r.finalizeSucceeded(42L, 9001L),
        r -> r.parkForRetry(42L, FailureClass.LOCK_HELD),
        r -> r.parkForRetry(42L, FailureClass.GITHUB_UNAVAILABLE),
        r -> r.startDeferClock(42L),
        r -> r.failClaimed(42L, FailureClass.PR_NOT_FOUND),
        r -> r.failUnclaimed(KEY, Instant.EPOCH, FailureClass.PR_NOT_FOUND));
  }

  @ParameterizedTest
  @MethodSource("pipelineCalls")
  void aDatabaseOutageParksOnPostgres(Consumer<ReviewRepository> call) {
    assertParksOnPostgres(() -> call.accept(repository));
  }

  @Test
  void anOutageBetweenTheClaimsReadAndItsInsertParksOnPostgres() {
    ReviewRepository failsAfterTheRead =
        new ReviewRepository(new DownAfterTheRead(), Duration.ofMinutes(10));

    assertParksOnPostgres(() -> failsAfterTheRead.claim(CLAIM));
  }

  private static void assertParksOnPostgres(ThrowingCallable call) {
    DependencyUnavailableException e =
        catchThrowableOfType(call, DependencyUnavailableException.class);

    assertThat(e).isNotNull();
    assertThat(e.dependency()).isEqualTo(Dependency.POSTGRES);
  }

  private static class DownDatabase extends JdbcTemplate {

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

  /** Finds no row, then fails the INSERT: the outage lands mid-claim. */
  private static final class DownAfterTheRead extends DownDatabase {

    @Override
    public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
      return List.of();
    }
  }
}
