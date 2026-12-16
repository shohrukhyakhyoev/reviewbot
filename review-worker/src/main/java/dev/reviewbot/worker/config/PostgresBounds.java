package dev.reviewbot.worker.config;

import java.time.Duration;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * §12's Postgres op timeout on every way a call can wait: for a pooled connection, for a server
 * that is alive but slow (query timeout), and for one that stopped answering on an open connection
 * (socket timeout). Without the last, a drainer waits forever inside the PR lock while the Redisson
 * watchdog keeps renewing it.
 */
public final class PostgresBounds {

  private PostgresBounds() {}

  public static HikariDataSource bounded(HikariDataSource pool, Duration opTimeout) {
    pool.setConnectionTimeout(opTimeout.toMillis());
    // pgjdbc reads these in whole seconds. A timed-out query waits for its cancel request, which a
    // silent server never answers: without cancelSignalTimeout (default 10 s) that wait is the
    // longest part. A silent server is thus cut off within about twice the op timeout.
    int seconds = wholeSeconds(opTimeout);
    pool.addDataSourceProperty("connectTimeout", seconds);
    pool.addDataSourceProperty("socketTimeout", seconds);
    pool.addDataSourceProperty("cancelSignalTimeout", seconds);
    return pool;
  }

  public static JdbcTemplate jdbcTemplate(DataSource dataSource, Duration opTimeout) {
    var jdbc = new JdbcTemplate(dataSource);
    jdbc.setQueryTimeout(wholeSeconds(opTimeout));
    return jdbc;
  }

  static int wholeSeconds(Duration timeout) {
    return (int) Math.max(1, (timeout.toMillis() + 999) / 1000);
  }
}
