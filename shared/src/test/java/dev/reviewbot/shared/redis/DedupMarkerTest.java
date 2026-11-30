package dev.reviewbot.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.testcontainers.containers.GenericContainer;

import dev.reviewbot.shared.keys.RedisKeys;

class DedupMarkerTest extends RedisTestSupport {

  private RedissonClient redisson;

  @BeforeEach
  void emptyRedis() {
    redisson = clientFor(REDIS);
    redisson.getKeys().flushdb();
  }

  @Test
  void theMarkerExpiresAfterSevenDays() {
    dedupOn(REDIS).markReviewed(KEY);

    assertThat(RedisKeys.DEDUP_TTL).isEqualTo(Duration.ofDays(7));
    assertThat(marker(redisson, KEY).remainTimeToLive())
        .isLessThanOrEqualTo(RedisKeys.DEDUP_TTL.toMillis())
        .isGreaterThan(RedisKeys.DEDUP_TTL.minusMinutes(1).toMillis());
  }

  @Test
  void eachRoundHasItsOwnMarker() {
    dedupOn(REDIS).markReviewed(KEY);

    assertThat(marker(redisson, KEY).isExists()).isTrue();
    assertThat(marker(redisson, round(2)).isExists()).isFalse();
  }

  @Test
  void aRedisThatDoesNotAnswerIsSwallowedWithinTheBudget() {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      DedupService dedup = dedupOn(redis);
      dedup.markReviewed(round(9));
      pause(redis);

      Duration elapsed =
          timed(
              () ->
                  assertThatCode(() -> dedup.markReviewed(KEY)).doesNotThrowAnyException());

      // Measured about 2.1 s against the 2 s op timeout (§12); the rest is CI slack.
      assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
    }
  }

  @Test
  void aStoppedRedisUnderAConnectedWorkerIsSwallowed() throws Exception {
    int port = freePort();
    try (GenericContainer<?> redis = redisOnPort(port)) {
      redis.start();
      DedupService dedup = new DedupService(clientFor("redis://localhost:" + port), null);
      dedup.markReviewed(round(9));
      redis.stop();

      assertThatCode(() -> dedup.markReviewed(KEY)).doesNotThrowAnyException();
    }
  }

  @Test
  void aRefusedConnectionIsSwallowed() throws Exception {
    DedupService dedup = new DedupService(clientFor(urlOfClosedPort()), null);

    assertThatCode(() -> dedup.markReviewed(KEY)).doesNotThrowAnyException();
  }
}
