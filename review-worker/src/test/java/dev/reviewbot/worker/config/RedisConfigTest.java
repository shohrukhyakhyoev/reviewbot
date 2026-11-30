package dev.reviewbot.worker.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.keys.RedisKeys;

/** The worker's own bean; the lock tests build their client with the same factory. */
class RedisConfigTest {

  private final ReviewbotProperties reviewbot =
      new Binder(new MapConfigurationPropertySource(Map.of()))
          .bindOrCreate("reviewbot", ReviewbotProperties.class);

  @Test
  void theWorkersClientFailsFastAndRunsTheWatchdogAtTheLockTtl() {
    WorkerProperties worker =
        new WorkerProperties("localhost:9092", "redis://localhost:6379", true);
    RedissonClient client = new RedisConfig().redissonClient(worker, reviewbot);
    try {
      Config config = client.getConfig();
      SingleServerConfig server = config.useSingleServer();

      assertThat(server.getTimeout()).isEqualTo(2_000);
      assertThat(server.getConnectTimeout()).isEqualTo(2_000);
      assertThat(server.getRetryAttempts()).isZero();
      assertThat(server.getConnectionPoolSize()).isGreaterThan(reviewbot.consumer().inFlightCap());
      assertThat(config.getLockWatchdogTimeout()).isEqualTo(RedisKeys.LOCK_TTL.toMillis());
    } finally {
      client.shutdown();
    }
  }
}
