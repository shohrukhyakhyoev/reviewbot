package dev.reviewbot.worker.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.PostgresCalls;
import dev.reviewbot.shared.reviews.ReviewRepository;

// R1: a Postgres that stops answering must end the call within the op timeout, as a park.
class PostgresBoundsTest {

  private static final Duration OP_TIMEOUT = Duration.ofSeconds(2);

  private final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
  private HikariDataSource pool;

  @AfterEach
  void stop() {
    if (pool != null) {
      pool.close();
    }
    postgres.stop();
  }

  @Test
  void aServerThatStopsAnsweringOnAnOpenConnectionParksWithinTheTimeout() {
    postgres.start();
    var jdbc = PostgresBounds.jdbcTemplate(pool(), OP_TIMEOUT);
    assertThat(jdbc.queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
    var reviews = new ReviewRepository(jdbc, Duration.ofMinutes(10));
    postgres.getDockerClient().pauseContainerCmd(postgres.getContainerId()).exec();
    try {
      long start = System.nanoTime();
      Throwable thrown = catchThrowable(() -> reviews.countInFlight(1L));
      Duration took = Duration.ofNanos(System.nanoTime() - start);

      assertThat(thrown)
          .isInstanceOfSatisfying(
              DependencyUnavailableException.class,
              e -> assertThat(e.dependency()).isEqualTo(Dependency.POSTGRES));
      assertThat(took).isLessThan(OP_TIMEOUT.multipliedBy(2).plusSeconds(2));
    } finally {
      postgres.getDockerClient().unpauseContainerCmd(postgres.getContainerId()).exec();
    }
  }

  // Goes through PostgresCalls like every repository call: a cancelled statement must park, not
  // count an error attempt (that depends on how Spring translates the cancel's SQL state).
  @Test
  void aStatementCutOffByTheTimeoutParks() {
    postgres.start();
    var jdbc = PostgresBounds.jdbcTemplate(pool(), OP_TIMEOUT);
    long start = System.nanoTime();

    Throwable thrown =
        catchThrowable(
            () ->
                PostgresCalls.parkingOnOutage(
                    () -> jdbc.queryForObject("SELECT pg_sleep(30)::text", String.class)));

    assertThat(thrown)
        .isInstanceOfSatisfying(
            DependencyUnavailableException.class,
            e -> assertThat(e.dependency()).isEqualTo(Dependency.POSTGRES));
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(OP_TIMEOUT.plusSeconds(3));
  }

  @Test
  void subSecondTimeoutsRoundUpToWholeSeconds() {
    assertThat(PostgresBounds.wholeSeconds(Duration.ofMillis(1))).isEqualTo(1);
    assertThat(PostgresBounds.wholeSeconds(Duration.ofSeconds(5))).isEqualTo(5);
    assertThat(PostgresBounds.wholeSeconds(Duration.ofMillis(5001))).isEqualTo(6);
  }

  private HikariDataSource pool() {
    var raw = new HikariDataSource();
    raw.setJdbcUrl(postgres.getJdbcUrl());
    raw.setUsername(postgres.getUsername());
    raw.setPassword(postgres.getPassword());
    pool = PostgresBounds.bounded(raw, OP_TIMEOUT);
    return pool;
  }
}
