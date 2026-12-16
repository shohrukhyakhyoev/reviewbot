package dev.reviewbot.worker.config;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import dev.reviewbot.shared.config.ReviewbotProperties;

/** The pool and the JdbcTemplate, both bounded by §12's Postgres op timeout (PostgresBounds). */
@Configuration
class PostgresConfig {

  @Bean(destroyMethod = "close")
  HikariDataSource dataSource(DataSourceProperties properties, ReviewbotProperties reviewbot) {
    HikariDataSource pool =
        properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
    return PostgresBounds.bounded(pool, reviewbot.timeouts().postgres());
  }

  @Bean
  JdbcTemplate jdbcTemplate(DataSource dataSource, ReviewbotProperties reviewbot) {
    return PostgresBounds.jdbcTemplate(dataSource, reviewbot.timeouts().postgres());
  }
}
