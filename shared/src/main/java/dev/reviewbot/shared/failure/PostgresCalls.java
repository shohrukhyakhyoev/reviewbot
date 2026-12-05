package dev.reviewbot.shared.failure;

import java.util.function.Supplier;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;

/**
 * §10.1 route by kind: only a Postgres that is down or unreachable parks. Bad SQL, a constraint
 * violation or a wrong row count is a fault of this message or of our code: it is rethrown, so it
 * counts attempts and reaches the DLQ instead of parking forever with frozen counters.
 */
public final class PostgresCalls {

  private PostgresCalls() {}

  public static <T> T parkingOnOutage(Supplier<T> call) {
    try {
      return call.get();
    } catch (DataAccessResourceFailureException
        | TransientDataAccessResourceException
        | QueryTimeoutException
        | RecoverableDataAccessException e) {
      throw new DependencyUnavailableException(Dependency.POSTGRES, e);
    }
  }
}
