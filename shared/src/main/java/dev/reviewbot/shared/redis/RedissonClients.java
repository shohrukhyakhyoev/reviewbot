package dev.reviewbot.shared.redis;

import java.time.Duration;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

import dev.reviewbot.shared.keys.RedisKeys;

/** Redis client wiring for the two pipeline workers (§12). */
public final class RedissonClients {

  private static final int CONNECTION_POOL_SIZE = 256;

  private RedissonClients() {}

  /**
   * Lazy, so a worker starts with Redis down; no retries, so a command fails after its 2 s. A wait
   * for a free connection comes on top, hence more connections than the in-flight cap (200).
   */
  public static RedissonClient failFast(String redisUrl, Duration opTimeout) {
    int timeoutMillis = Math.toIntExact(opTimeout.toMillis());
    Config config = new Config();
    config.setLazyInitialization(true);
    config.setLockWatchdogTimeout(RedisKeys.LOCK_TTL.toMillis());
    config
        .useSingleServer()
        .setAddress(redisUrl)
        .setTimeout(timeoutMillis)
        .setConnectTimeout(timeoutMillis)
        .setRetryAttempts(0)
        .setConnectionPoolSize(CONNECTION_POOL_SIZE);
    return Redisson.create(config);
  }
}
