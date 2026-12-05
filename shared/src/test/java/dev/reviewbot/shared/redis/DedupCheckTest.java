package dev.reviewbot.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.redisson.api.RedissonClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.keys.RedisKeys;
import dev.reviewbot.shared.redis.DedupService.Verdict;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;
import dev.reviewbot.shared.reviews.ReviewStatus;

class DedupCheckTest extends RedisTestSupport {

  /** Each drainer opens its own connection here (no pool), and the test Postgres allows about 100. */
  private static final int DRAINERS = 50;

  private RedissonClient redisson;

  @BeforeEach
  void emptyRedis() {
    redisson = clientFor(REDIS);
    redisson.getKeys().flushdb();
  }

  @Test
  void aMarkerAnswersWithoutTheDatabase() {
    dedupOn(REDIS).markReviewed(KEY);

    assertThat(new DedupService(redisson, deadDatabase()).check(KEY))
        .isEqualTo(Verdict.ALREADY_REVIEWED);
  }

  @Test
  void anEmptyRedisAsksTheDatabaseAndWritesTheMarkerBack() {
    seed(KEY, ReviewStatus.SUCCEEDED);

    assertThat(dedupOn(REDIS).check(KEY)).isEqualTo(Verdict.ALREADY_REVIEWED);

    assertThat(marker(redisson, KEY).remainTimeToLive())
        .isGreaterThan(RedisKeys.DEDUP_TTL.minusMinutes(1).toMillis());
  }

  @Test
  void aReviewNobodyPostedProceedsAndLeavesNoMarker() {
    assertThat(dedupOn(REDIS).check(KEY)).isEqualTo(Verdict.PROCEED);

    assertThat(marker(redisson, KEY).isExists()).isFalse();
  }

  @ParameterizedTest
  @EnumSource(value = ReviewStatus.class, names = "SUCCEEDED", mode = EnumSource.Mode.EXCLUDE)
  void onlyASucceededRowCounts(ReviewStatus status) {
    seed(KEY, status);

    assertThat(dedupOn(REDIS).check(KEY)).isEqualTo(Verdict.PROCEED);

    assertThat(marker(redisson, KEY).isExists()).isFalse();
  }

  @Test
  void roundTwoIsNotAnsweredByRoundOnesRow() {
    ReviewKey roundTwo = round(2);
    seed(KEY, ReviewStatus.SUCCEEDED);

    assertThat(dedupOn(REDIS).check(roundTwo)).isEqualTo(Verdict.PROCEED);

    assertThat(marker(redisson, roundTwo).isExists()).isFalse();
  }

  @Test
  void roundTwoIsNotAnsweredByRoundOnesMarker() {
    dedupOn(REDIS).markReviewed(KEY);

    assertThat(dedupOn(REDIS).check(round(2))).isEqualTo(Verdict.PROCEED);
  }

  @Test
  void aRedisThatHangsFallsBackToTheDatabase() {
    seed(KEY, ReviewStatus.SUCCEEDED);
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      DedupService dedup = warmedUp(redis);
      pause(redis);

      Duration elapsed =
          timed(() -> assertThat(dedup.check(KEY)).isEqualTo(Verdict.ALREADY_REVIEWED));

      assertThat(elapsed).isLessThan(TIMEOUTS.redis().multipliedBy(2).plusSeconds(1));
    }
  }

  @Test
  void aRedisThatHangsStillProceedsForAnUnreviewedSha() {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      DedupService dedup = warmedUp(redis);
      pause(redis);

      assertThat(dedup.check(KEY)).isEqualTo(Verdict.PROCEED);
    }
  }

  /** A worker that starts while Redis hangs: its drainers meet the first connect together. */
  @Test
  void manyDrainersOfAColdWorkerAllAnswerFromTheDatabase() throws Exception {
    try (GenericContainer<?> redis = startPausedRedis()) {
      DedupService dedup = dedupOn(redis);
      List<Future<Verdict>> answers = new ArrayList<>();
      Duration elapsed =
          timed(
              () -> {
                try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                  for (int i = 0; i < DRAINERS; i++) {
                    answers.add(pool.submit(() -> dedup.check(KEY)));
                  }
                }
              });
      assertThat(elapsed).isLessThan(TIMEOUTS.redis().multipliedBy(2).plusSeconds(2));

      for (Future<Verdict> answer : answers) {
        assertThat(answer.get()).isEqualTo(Verdict.PROCEED);
      }
    }
  }

  /** A worker that started while Redis hung must read its marker again once Redis is back. */
  @Test
  void aColdWorkerReadsMarkersAgainWhenRedisComesBack() throws InterruptedException {
    try (GenericContainer<?> redis = startPausedRedis()) {
      DedupService dedup = dedupOn(redis);
      assertThat(dedup.check(KEY)).isEqualTo(Verdict.PROCEED);

      unpause(redis);
      seedMarker(redis);

      Verdict verdict = Verdict.PROCEED;
      for (int i = 0; i < 10 && verdict == Verdict.PROCEED; i++) {
        Thread.sleep(Duration.ofSeconds(1));
        verdict = dedup.check(KEY);
      }
      assertThat(verdict).isEqualTo(Verdict.ALREADY_REVIEWED);
    }
  }

  /** "Redis stopped": connections close under a worker that was connected. */
  @Test
  void aStoppedRedisUnderAConnectedWorkerFallsBackToTheDatabase() throws Exception {
    int port = freePort();
    try (GenericContainer<?> redis = redisOnPort(port)) {
      redis.start();
      DedupService dedup = dedupOnUrl("redis://localhost:" + port);
      dedup.check(round(9));
      redis.stop();

      assertThat(dedup.check(KEY)).isEqualTo(Verdict.PROCEED);
      seed(KEY, ReviewStatus.SUCCEEDED);
      assertThat(dedup.check(KEY)).isEqualTo(Verdict.ALREADY_REVIEWED);
    }
  }

  @Test
  void aRefusedConnectionFallsBackToTheDatabase() throws IOException {
    seed(KEY, ReviewStatus.SUCCEEDED);
    DedupService dedup =
        new DedupService(clientFor(urlOfClosedPort()), new ReviewRepository(JDBC, STALE_PROCESSING));

    assertThat(dedup.check(KEY)).isEqualTo(Verdict.ALREADY_REVIEWED);
  }

  @Test
  void aMissWithTheDatabaseDownParksTheEventOnPostgres() {
    DedupService dedup = new DedupService(redisson, deadDatabase());

    assertThatThrownBy(() -> dedup.check(KEY)).asInstanceOf(type(DependencyUnavailableException.class))
        .extracting(DependencyUnavailableException::dependency)
        .isEqualTo(Dependency.POSTGRES);
  }

  @Test
  void redisAndTheDatabaseBothDownParksTheEventOnPostgres() throws IOException {
    DedupService dedup = new DedupService(clientFor(urlOfClosedPort()), deadDatabase());

    assertThatThrownBy(() -> dedup.check(KEY)).asInstanceOf(type(DependencyUnavailableException.class))
        .extracting(DependencyUnavailableException::dependency)
        .isEqualTo(Dependency.POSTGRES);
  }

  @Test
  void anInvalidKeyIsNotMistakenForARedisOutage() {
    ReviewKey blankSha = new ReviewKey(42L, "octo/repo", 7, " ", 1);

    assertThatIllegalArgumentException().isThrownBy(() -> dedupOn(REDIS).check(blankSha));
  }

  /** A connected client: only then does a hang cost a timeout rather than a failed connect. */
  private DedupService warmedUp(GenericContainer<?> redis) {
    DedupService dedup = dedupOn(redis);
    dedup.check(round(9));
    return dedup;
  }

  private DedupService dedupOnUrl(String redisUrl) {
    return new DedupService(clientFor(redisUrl), new ReviewRepository(JDBC, STALE_PROCESSING));
  }

  private void seedMarker(GenericContainer<?> redis) {
    marker(clientFor(redis), KEY).set("1", RedisKeys.DEDUP_TTL);
  }

  private static ReviewRepository deadDatabase() {
    return new ReviewRepository(
        new JdbcTemplate(
            new DriverManagerDataSource("jdbc:postgresql://localhost:1/none", "u", "p")),
        STALE_PROCESSING);
  }

  private static void seed(ReviewKey key, ReviewStatus status) {
    JDBC.update(
        """
        INSERT INTO reviews (installation_id, repo_full_name, pr_number, head_sha, round, status,
                             first_received_at)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """,
        key.installationId(),
        key.repoFullName(),
        key.prNumber(),
        key.headSha(),
        key.round(),
        status.name(),
        Timestamp.from(Instant.parse("2026-11-20T10:15:30Z")));
  }
}
