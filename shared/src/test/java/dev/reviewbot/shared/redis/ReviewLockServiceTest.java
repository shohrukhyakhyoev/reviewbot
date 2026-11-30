package dev.reviewbot.shared.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.testcontainers.containers.GenericContainer;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.keys.RedisKeys;
import dev.reviewbot.shared.redis.LockAttempt.Acquired;
import dev.reviewbot.shared.redis.LockAttempt.Held;
import dev.reviewbot.shared.redis.LockAttempt.RedisDown;

class ReviewLockServiceTest extends RedisTestSupport {

  private static final String LOCK_KEY = RedisKeys.lock(PR);
  private static final PrKey OTHER_PR = new PrKey(42L, "octo/repo", 8);

  /** The 2 s lock wait plus slack. */
  private static final Duration HELD_BUDGET = Duration.ofSeconds(3);

  /** The lock wait plus one operation (4 s at §12 defaults); the rest is CI slack. */
  private static final Duration OUTAGE_BUDGET =
      TIMEOUTS.lockWait().plus(TIMEOUTS.redis()).plusMillis(1_500);

  private RedissonClient observer;

  @BeforeEach
  void emptyRedis() {
    observer = clientFor(REDIS);
    observer.getKeys().flushdb();
  }

  @Test
  void ofManyRacingWorkersExactlyOneAcquires() throws Exception {
    int threadsPerWorker = 4;
    List<ReviewLockService> workers = List.of(locksOn(REDIS), locksOn(REDIS));
    int contenders = workers.size() * threadsPerWorker;
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch everyoneAnswered = new CountDownLatch(contenders);
    List<Future<LockAttempt>> answers = new ArrayList<>();

    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (ReviewLockService worker : workers) {
        for (int i = 0; i < threadsPerWorker; i++) {
          answers.add(
              pool.submit(
                  () -> {
                    start.await();
                    LockAttempt attempt = worker.tryAcquire(PR);
                    everyoneAnswered.countDown();
                    if (attempt instanceof Acquired acquired) {
                      everyoneAnswered.await(20, TimeUnit.SECONDS);
                      worker.release(acquired);
                    }
                    return attempt;
                  }));
        }
      }
      start.countDown();
    }

    List<LockAttempt> results = new ArrayList<>();
    for (Future<LockAttempt> answer : answers) {
      results.add(answer.get());
    }
    assertThat(results).filteredOn(Acquired.class::isInstance).hasSize(1);
    assertThat(results).filteredOn(Held.class::isInstance).hasSize(contenders - 1);
  }

  @Test
  void anotherWorkerIsToldItIsHeldWithinTheWait() {
    acquire(locksOn(REDIS), PR);
    ReviewLockService other = locksOn(REDIS);

    AtomicReference<LockAttempt> answer = new AtomicReference<>();
    Duration elapsed = timed(() -> answer.set(other.tryAcquire(PR)));

    assertThat(answer.get()).isInstanceOf(Held.class);
    assertThat(elapsed).isLessThan(HELD_BUDGET);
  }

  @Test
  void aWaitingWorkerGetsTheLockWhenItIsReleasedInTime() throws Exception {
    ReviewLockService holder = locksOn(REDIS);
    ReviewLockService waiter = locksOn(REDIS);
    Acquired acquired = acquire(holder, PR);

    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      Future<LockAttempt> answer = pool.submit(() -> waiter.tryAcquire(PR));
      Thread.sleep(Duration.ofSeconds(1));
      assertThat(answer.isDone()).isFalse();
      holder.release(acquired);

      assertThat(answer.get()).isInstanceOf(Acquired.class);
    }
  }

  @Test
  void aReleasedPrIsFreeAtOnce() {
    ReviewLockService worker = locksOn(REDIS);
    ReviewLockService other = locksOn(REDIS);

    worker.release(acquire(worker, PR));

    assertThat(lockExists()).isFalse();
    assertThat(other.tryAcquire(PR)).isInstanceOf(Acquired.class);
  }

  @Test
  void theLockIsReleasedWhenTheReviewThrows() {
    ReviewLockService worker = locksOn(REDIS);
    Acquired acquired = acquire(worker, PR);

    assertThatCode(
            () -> {
              try {
                throw new IllegalStateException("review failed");
              } finally {
                worker.release(acquired);
              }
            })
        .hasMessage("review failed");

    assertThat(lockExists()).isFalse();
  }

  @Test
  void otherPrsAreNotBlocked() {
    acquire(locksOn(REDIS), PR);

    assertThat(locksOn(REDIS).tryAcquire(OTHER_PR)).isInstanceOf(Acquired.class);
  }

  /** Longer than the 30 s TTL, so only renewal keeps it: any leaseTime breaks this (§19.3). */
  @Test
  void aReviewLongerThanTheTtlKeepsItsLockAndCannotBeStolen() throws InterruptedException {
    ReviewLockService worker = locksOn(REDIS);
    ReviewLockService other = locksOn(REDIS);
    Acquired acquired = acquire(worker, PR);
    assertThat(lockTtl()).isBetween(1L, RedisKeys.LOCK_TTL.toMillis());

    Thread.sleep(Duration.ofSeconds(37));
    assertThat(other.tryAcquire(PR)).isInstanceOf(Held.class);
    Thread.sleep(Duration.ofSeconds(1));
    assertThat(lockTtl()).isPositive();

    worker.release(acquired);
    assertThat(other.tryAcquire(PR)).isInstanceOf(Acquired.class);
  }

  @Test
  void aRedisThatHangsIsReportedAsDownWithinTheBudget() {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      ReviewLockService worker = warmedUp(redis);
      pause(redis);

      AtomicReference<LockAttempt> answer = new AtomicReference<>();
      Duration elapsed = timed(() -> answer.set(worker.tryAcquire(PR)));

      assertThat(answer.get()).isInstanceOf(RedisDown.class);
      assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
    }
  }

  @Test
  void aRefusedConnectionIsReportedAsDownWithItsCause() throws IOException {
    ReviewLockService worker = new ReviewLockService(clientFor(urlOfClosedPort()), TIMEOUTS);

    assertThat(worker.tryAcquire(PR))
        .isInstanceOfSatisfying(RedisDown.class, down -> assertThat(down.cause()).isNotNull());
  }

  @Test
  void releasingWhileRedisIsDownDoesNotThrow() {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      ReviewLockService worker = locksOn(redis);
      Acquired acquired = acquire(worker, PR);
      pause(redis);

      Duration elapsed =
          timed(() -> assertThatCode(() -> worker.release(acquired)).doesNotThrowAnyException());

      assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
    }
  }

  @Test
  void releasingALockThatAlreadyLapsedDoesNotThrow() {
    ReviewLockService worker = locksOn(REDIS);
    Acquired acquired = acquire(worker, PR);
    lapse();

    assertThatCode(() -> worker.release(acquired)).doesNotThrowAnyException();
  }

  @Test
  void releasingALapsedLockDoesNotFreeItsNewHolder() {
    ReviewLockService slow = locksOn(REDIS);
    Acquired lapsed = acquire(slow, PR);
    lapse();
    acquire(locksOn(REDIS), PR);

    assertThatCode(() -> slow.release(lapsed)).doesNotThrowAnyException();

    assertThat(locksOn(REDIS).tryAcquire(PR)).isInstanceOf(Held.class);
  }

  @Test
  void anInterruptedWaitIsNotAcquiredAndKeepsTheInterruptFlag() throws InterruptedException {
    acquire(locksOn(REDIS), PR);
    ReviewLockService waiter = locksOn(REDIS);
    AtomicReference<LockAttempt> answer = new AtomicReference<>();
    AtomicBoolean stillInterrupted = new AtomicBoolean();
    Thread thread =
        new Thread(
            () -> {
              answer.set(waiter.tryAcquire(PR));
              stillInterrupted.set(Thread.currentThread().isInterrupted());
            });

    thread.start();
    Thread.sleep(Duration.ofMillis(500));
    thread.interrupt();
    thread.join(Duration.ofSeconds(10));

    assertThat(answer.get()).isInstanceOf(Held.class);
    assertThat(stillInterrupted).isTrue();
  }

  @Test
  void anInterruptWhileAcquiringLeavesNoLockBehind() throws InterruptedException {
    ReviewLockService worker = locksOn(REDIS);
    worker.release(acquire(worker, PR));

    for (int pr = 1; pr <= 20; pr++) {
      PrKey candidate = new PrKey(42L, "octo/repo", pr);
      Thread thread =
          new Thread(
              () -> {
                Thread.currentThread().interrupt();
                if (worker.tryAcquire(candidate) instanceof Acquired acquired) {
                  Thread.interrupted();
                  worker.release(acquired);
                }
              });
      thread.start();
      thread.join(Duration.ofSeconds(10));
    }

    Thread.sleep(Duration.ofMillis(500));
    assertThat(observer.getKeys().getKeysByPattern("lock:review:*")).isEmpty();
  }

  @Test
  void aStaleReleaseOnTheSameThreadDoesNotFreeTheNextHold() {
    ReviewLockService worker = locksOn(REDIS);
    Acquired first = acquire(worker, PR);
    lapse();
    acquire(worker, PR);

    worker.release(first);

    assertThat(locksOn(REDIS).tryAcquire(PR)).isInstanceOf(Held.class);
  }

  @Test
  void theSameThreadCannotAcquireTwice() {
    ReviewLockService worker = locksOn(REDIS);
    acquire(worker, PR);

    assertThat(worker.tryAcquire(PR)).isInstanceOf(Held.class);
  }

  @Test
  void anotherThreadCanRelease() throws InterruptedException {
    ReviewLockService worker = locksOn(REDIS);
    Acquired acquired = acquire(worker, PR);

    Thread thread = new Thread(() -> worker.release(acquired));
    thread.start();
    thread.join(Duration.ofSeconds(10));

    assertThat(lockExists()).isFalse();
  }

  @Test
  void aReleaseOnAnInterruptedThreadWaitsForTheAnswerAndKeepsTheFlag() throws InterruptedException {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      ReviewLockService worker = locksOn(redis);
      RedissonClient watcher = clientFor(redis);
      Acquired acquired = acquire(worker, PR);
      pause(redis);
      AtomicBoolean flagKept = new AtomicBoolean();
      Thread thread =
          new Thread(
              () -> {
                Thread.currentThread().interrupt();
                worker.release(acquired);
                flagKept.set(Thread.currentThread().isInterrupted());
              });

      thread.start();
      thread.join(Duration.ofSeconds(1));
      assertThat(thread.isAlive()).isTrue();
      unpause(redis);
      thread.join(Duration.ofSeconds(10));

      assertThat(flagKept).isTrue();
      assertThat(watcher.getKeys().countExists(LOCK_KEY)).isZero();
    }
  }

  /** The answer comes after the caller gave up: whoever acquired for nobody must give it back. */
  @Test
  void aLateAcquireIsGivenBack() throws InterruptedException {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      RedissonClient client = clientFor(redis);
      RedissonClient watcher = clientFor(redis);
      client.getBucket("warm").set("1");
      ReviewLockService impatient =
          new ReviewLockService(client, waitAndRedis(Duration.ofMillis(100)));
      pause(redis);
      Thread unpauser =
          new Thread(
              () -> {
                try {
                  Thread.sleep(Duration.ofSeconds(1));
                } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                }
                unpause(redis);
              });
      unpauser.start();

      assertThat(impatient.tryAcquire(PR)).isInstanceOf(RedisDown.class);
      unpauser.join();
      Thread.sleep(Duration.ofSeconds(1));

      assertThat(watcher.getKeys().countExists(LOCK_KEY)).isZero();
    }
  }

  private static ReviewbotProperties.Timeouts waitAndRedis(Duration each) {
    return new ReviewbotProperties.Timeouts(
        TIMEOUTS.githubConnect(),
        TIMEOUTS.githubRead(),
        TIMEOUTS.anthropic(),
        TIMEOUTS.postgres(),
        each,
        each,
        TIMEOUTS.gatewayProduce());
  }

  @Test
  void aThousandfoldOutageAnswersEveryDrainerWithinTheBudget() throws Exception {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      ReviewLockService worker = warmedUp(redis);
      pause(redis);
      List<Future<LockAttempt>> answers = new ArrayList<>();

      Duration elapsed =
          timed(
              () -> {
                try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                  for (int pr = 100; pr < 300; pr++) {
                    PrKey candidate = new PrKey(42L, "octo/repo", pr);
                    answers.add(pool.submit(() -> worker.tryAcquire(candidate)));
                  }
                }
              });

      for (Future<LockAttempt> answer : answers) {
        assertThat(answer.get()).isInstanceOf(RedisDown.class);
      }
      assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
    }
  }

  @Test
  void aColdWorkerThatMeetsAHangingRedisAnswersEveryDrainerAsDown() throws Exception {
    try (GenericContainer<?> redis = startPausedRedis()) {
      ReviewLockService worker = locksOn(redis);
      List<Future<LockAttempt>> answers = new ArrayList<>();

      Duration elapsed =
          timed(
              () -> {
                try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                  for (int pr = 100; pr < 300; pr++) {
                    PrKey candidate = new PrKey(42L, "octo/repo", pr);
                    answers.add(pool.submit(() -> worker.tryAcquire(candidate)));
                  }
                }
              });

      for (Future<LockAttempt> answer : answers) {
        assertThat(answer.get()).isInstanceOf(RedisDown.class);
      }
      assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
    }
  }

  @Test
  void aColdWorkerThatMeetsARefusingRedisAnswersEveryDrainerAsDown() throws Exception {
    ReviewLockService worker = new ReviewLockService(clientFor(urlOfClosedPort()), TIMEOUTS);
    List<Future<LockAttempt>> answers = new ArrayList<>();

    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int pr = 100; pr < 300; pr++) {
        PrKey candidate = new PrKey(42L, "octo/repo", pr);
        answers.add(pool.submit(() -> worker.tryAcquire(candidate)));
      }
    }

    for (Future<LockAttempt> answer : answers) {
      assertThat(answer.get()).isInstanceOf(RedisDown.class);
    }
  }

  /** "Redis stopped" (the acceptance criterion): connections close, then nothing listens. */
  @Test
  void aStoppedRedisUnderAConnectedWorkerIsReportedAsDownWithinTheBudget() throws Exception {
    int port = freePort();
    try (GenericContainer<?> redis = redisOnPort(port)) {
      redis.start();
      ReviewLockService worker = warmedUp("redis://localhost:" + port);
      redis.stop();

      AtomicReference<LockAttempt> answer = new AtomicReference<>();
      Duration elapsed = timed(() -> answer.set(worker.tryAcquire(PR)));

      assertThat(answer.get()).isInstanceOf(RedisDown.class);
      assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
    }
  }

  @Test
  void releasingIntoAStoppedRedisDoesNotThrow() throws Exception {
    int port = freePort();
    try (GenericContainer<?> redis = redisOnPort(port)) {
      redis.start();
      ReviewLockService worker = locksOnUrl("redis://localhost:" + port);
      Acquired acquired = acquire(worker, PR);
      redis.stop();

      Duration elapsed =
          timed(() -> assertThatCode(() -> worker.release(acquired)).doesNotThrowAnyException());

      assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
    }
  }

  @Test
  void aConnectedWorkerAcquiresAgainAfterRedisRestarts() throws Exception {
    int port = freePort();
    ReviewLockService worker;
    try (GenericContainer<?> redis = redisOnPort(port)) {
      redis.start();
      worker = warmedUp("redis://localhost:" + port);
    }
    assertThat(worker.tryAcquire(PR)).isInstanceOf(RedisDown.class);

    try (GenericContainer<?> restarted = redisOnPort(port)) {
      restarted.start();

      assertThat(answerAfterRecovery(worker)).isInstanceOf(Acquired.class);
    }
  }

  @Test
  void twoHundredDrainersMeetARefusingRedisWithinTheBudget() throws Exception {
    ReviewLockService worker = new ReviewLockService(clientFor(urlOfClosedPort()), TIMEOUTS);
    List<Future<LockAttempt>> answers = new ArrayList<>();

    Duration elapsed =
        timed(
            () -> {
              try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int pr = 100; pr < 300; pr++) {
                  PrKey candidate = new PrKey(42L, "octo/repo", pr);
                  answers.add(pool.submit(() -> worker.tryAcquire(candidate)));
                }
              }
            });

    for (Future<LockAttempt> answer : answers) {
      assertThat(answer.get()).isInstanceOf(RedisDown.class);
    }
    assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
  }

  /** The PR is held, the lock has answered once, and what then hangs is the subscription. */
  @Test
  void aHangInTheSubscriptionIsAnAnswerNotAnException() throws Exception {
    aHangingCommandWhileWaiting("SUBSCRIBE", 1);
  }

  /** After the subscription the lock is asked for a second time; that command hangs. */
  @Test
  void aHangInTheSecondAttemptIsAnAnswerNotAnException() throws Exception {
    aHangingCommandWhileWaiting("EVAL", 2);
  }

  private void aHangingCommandWhileWaiting(String command, int occurrence) throws Exception {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      acquire(locksOn(redis), PR);
      try (StallingProxy proxy = new StallingProxy(redis, StallingProxy.Reaction.HANG, command, occurrence)) {
        proxy.start();
        ReviewLockService waiter = warmedUp(proxy.url());
        proxy.arm();

        AtomicReference<LockAttempt> answer = new AtomicReference<>();
        Duration elapsed = timed(() -> answer.set(waiter.tryAcquire(PR)));

        assertThat(proxy.hasReacted()).isTrue();
        assertThat(answer.get()).isInstanceOfAny(Held.class, RedisDown.class);
        assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
      }
    }
  }

  /** The watchdog resets the TTL to 30 s every 10 s: 13 s after taking it, a live one is above 20 s. */
  private static final Duration JUST_AFTER_A_RENEWAL = Duration.ofSeconds(13);
  private static final long RENEWED_ABOVE_MILLIS = 20_000;

  /** The normal case in production: the second review of a PR on a connected worker. */
  @Test
  void theNextHoldOnTheSameClientIsRenewed() throws InterruptedException {
    ReviewLockService worker = locksOn(REDIS);
    worker.release(acquire(worker, PR));

    acquire(worker, PR);
    Thread.sleep(JUST_AFTER_A_RENEWAL);

    assertThat(lockTtl()).isGreaterThan(RENEWED_ABOVE_MILLIS);
  }

  @Test
  void aHoldAfterALateAcquireIsRenewed() throws InterruptedException {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      RedissonClient client = clientFor(redis);
      client.getBucket("warm").set("1");
      ReviewLockService impatient =
          new ReviewLockService(client, waitAndRedis(Duration.ofMillis(100)));
      pause(redis);
      Thread unpauser = new Thread(() -> unpauseAfter(redis, Duration.ofSeconds(1)));
      unpauser.start();
      assertThat(impatient.tryAcquire(PR)).isInstanceOf(RedisDown.class);
      unpauser.join();
      Thread.sleep(Duration.ofSeconds(1));

      acquire(new ReviewLockService(client, TIMEOUTS), PR);
      Thread.sleep(JUST_AFTER_A_RENEWAL);

      assertThat(client.getKeys().remainTimeToLive(LOCK_KEY)).isGreaterThan(RENEWED_ABOVE_MILLIS);
    }
  }

  /**
   * The first command of the release fails, whatever it is, so the unlock never reaches Redis. The
   * dead hold must not stay renewed for the life of the JVM.
   */
  @Test
  void aFailedReleaseEndsTheRenewal() throws Exception {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      RedissonClient watcher = clientFor(redis);
      try (StallingProxy proxy =
          new StallingProxy(redis, StallingProxy.Reaction.CUT, StallingProxy.ANY_COMMAND, 1)) {
        proxy.start();
        ReviewLockService worker = warmedUp(proxy.url());
        Acquired acquired = acquire(worker, PR);
        proxy.arm();

        worker.release(acquired);
        Thread.sleep(JUST_AFTER_A_RENEWAL);

        assertThat(proxy.hasReacted()).isTrue();
        assertThat(watcher.getKeys().remainTimeToLive(LOCK_KEY))
            .isBetween(1L, RENEWED_ABOVE_MILLIS);
      }
    }
  }

  /** Owner numbers are unique in the JVM, so two services on one client are two owners. */
  @Test
  void twoServicesOnOneClientAreTwoOwners() {
    RedissonClient shared = clientFor(REDIS);
    ReviewLockService first = new ReviewLockService(shared, TIMEOUTS);
    ReviewLockService second = new ReviewLockService(shared, TIMEOUTS);
    acquire(first, PR);

    assertThat(second.tryAcquire(PR)).isInstanceOf(Held.class);
  }

  @Test
  void aHangWhileWaitingForTheLockIsAnAnswerNotAnException() throws InterruptedException {
    try (GenericContainer<?> redis = newRedis()) {
      redis.start();
      acquire(locksOn(redis), PR);
      ReviewLockService waiter = warmedUp(redis);
      Thread pauser = new Thread(() -> pauseAfter(redis, Duration.ofMillis(500)));
      pauser.start();

      AtomicReference<LockAttempt> answer = new AtomicReference<>();
      Duration elapsed = timed(() -> answer.set(waiter.tryAcquire(PR)));
      pauser.join();

      assertThat(answer.get()).isInstanceOfAny(Held.class, RedisDown.class);
      assertThat(elapsed).isLessThan(OUTAGE_BUDGET);
    }
  }

  /** A worker that started while Redis was down must work as soon as Redis is back. */
  @Test
  void aColdWorkerRecoversWhenAHangingRedisComesBack() throws InterruptedException {
    try (GenericContainer<?> redis = startPausedRedis()) {
      ReviewLockService worker = locksOn(redis);
      assertThat(worker.tryAcquire(PR)).isInstanceOf(RedisDown.class);

      unpause(redis);

      assertThat(answerAfterRecovery(worker)).isInstanceOf(Acquired.class);
    }
  }

  @Test
  void aColdWorkerRecoversWhenARefusingRedisComesBack() throws Exception {
    int port = freePort();
    ReviewLockService worker =
        new ReviewLockService(clientFor("redis://localhost:" + port), TIMEOUTS);
    assertThat(worker.tryAcquire(PR)).isInstanceOf(RedisDown.class);

    try (GenericContainer<?> redis = redisOnPort(port)) {
      redis.start();

      assertThat(answerAfterRecovery(worker)).isInstanceOf(Acquired.class);
    }
  }

  private static void unpauseAfter(GenericContainer<?> redis, Duration delay) {
    try {
      Thread.sleep(delay);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    unpause(redis);
  }

  private static void pauseAfter(GenericContainer<?> redis, Duration delay) {
    try {
      Thread.sleep(delay);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    pause(redis);
  }

  private static LockAttempt answerAfterRecovery(ReviewLockService worker)
      throws InterruptedException {
    LockAttempt attempt = null;
    for (int i = 0; i < 10; i++) {
      attempt = worker.tryAcquire(PR);
      if (attempt instanceof Acquired) {
        return attempt;
      }
      Thread.sleep(Duration.ofSeconds(1));
    }
    return attempt;
  }

  private ReviewLockService locksOnUrl(String redisUrl) {
    return new ReviewLockService(clientFor(redisUrl), TIMEOUTS);
  }

  private ReviewLockService warmedUp(GenericContainer<?> redis) {
    return warmedUp("redis://" + redis.getHost() + ":" + redis.getFirstMappedPort());
  }

  private ReviewLockService warmedUp(String redisUrl) {
    ReviewLockService worker = locksOnUrl(redisUrl);
    worker.release(acquire(worker, OTHER_PR));
    return worker;
  }

  private static Acquired acquire(ReviewLockService worker, PrKey pr) {
    LockAttempt attempt = worker.tryAcquire(pr);
    assertThat(attempt).isInstanceOf(Acquired.class);
    return (Acquired) attempt;
  }

  /** What a lost lock looks like from Redis' side. */
  private void lapse() {
    observer.getKeys().delete(LOCK_KEY);
  }

  private long lockTtl() {
    return observer.getKeys().remainTimeToLive(LOCK_KEY);
  }

  private boolean lockExists() {
    return observer.getKeys().countExists(LOCK_KEY) == 1;
  }
}
