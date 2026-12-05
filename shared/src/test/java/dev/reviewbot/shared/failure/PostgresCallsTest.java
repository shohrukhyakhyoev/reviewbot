package dev.reviewbot.shared.failure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.SQLException;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

class PostgresCallsTest {

  static Stream<DataAccessException> outages() {
    return Stream.of(
        new CannotGetJdbcConnectionException("connection refused"),
        new DataAccessResourceFailureException("socket closed"),
        new TransientDataAccessResourceException("server restarting"),
        new QueryTimeoutException("statement timeout"),
        new RecoverableDataAccessException("failover"));
  }

  @ParameterizedTest
  @MethodSource("outages")
  void aDatabaseOutageParksOnPostgres(DataAccessException outage) {
    Throwable thrown = catchThrowable(() -> PostgresCalls.parkingOnOutage(() -> {
      throw outage;
    }));

    assertThat(FailureClassifier.classify(thrown))
        .isEqualTo(new Outcome.BreakerParked(Dependency.POSTGRES));
  }

  // Not outages: re-parking them would freeze the counters forever while Postgres is healthy.
  static Stream<DataAccessException> faultsOfTheMessageOrTheCode() {
    return Stream.of(
        new BadSqlGrammarException("count", "SELECT nope", new SQLException("syntax")),
        new DataIntegrityViolationException("reviews_status_check"),
        new IncorrectResultSizeDataAccessException(1, 2),
        new CannotAcquireLockException("deadlock"));
  }

  @ParameterizedTest
  @MethodSource("faultsOfTheMessageOrTheCode")
  void anyOtherDatabaseErrorIsRethrownAsIs(DataAccessException fault) {
    Throwable thrown = catchThrowable(() -> PostgresCalls.parkingOnOutage(() -> {
      throw fault;
    }));

    assertThat(thrown).isSameAs(fault);
    assertThat(FailureClassifier.classify(thrown)).isInstanceOf(Outcome.Transient.class);
  }

  @Test
  void aSuccessfulCallReturnsItsValue() {
    assertThat(PostgresCalls.parkingOnOutage(() -> 7L)).isEqualTo(7L);
  }
}
