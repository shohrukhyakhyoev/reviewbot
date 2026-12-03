package dev.reviewbot.shared.anthropic;

import java.util.ArrayList;
import java.util.List;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import dev.reviewbot.shared.crypto.EncryptedApiKey;

/** The installations table without a database: one stored key, or an outage. */
final class FakeInstallationsTable extends JdbcTemplate {

  private final List<EncryptedApiKey> rows = new ArrayList<>();
  private boolean down;

  void store(EncryptedApiKey key) {
    rows.add(key);
  }

  void goDown() {
    down = true;
  }

  @Override
  @SuppressWarnings("unchecked")
  public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
    if (down) {
      throw new DataAccessResourceFailureException("connection refused");
    }
    return (List<T>) List.copyOf(rows);
  }
}
