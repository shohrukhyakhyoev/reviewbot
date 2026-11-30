package dev.reviewbot.shared.redis;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.RedisTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.keys.RedisKeys;
import dev.reviewbot.shared.redis.LockAttempt.Acquired;
import dev.reviewbot.shared.redis.LockAttempt.Held;
import dev.reviewbot.shared.redis.LockAttempt.RedisDown;

/** The per-PR lock across instances (§7.1 step 5, I2). */
public class ReviewLockService {

  private static final Logger log = LoggerFactory.getLogger(ReviewLockService.class);

  private static final long NO_LEASE = -1;

  // Never the thread id: a late command of one hold must not match the next one.
  private static final AtomicLong OWNERS = new AtomicLong();

  private final RedissonClient redisson;
  private final ReviewbotProperties.Timeouts timeouts;

  public ReviewLockService(RedissonClient redisson, ReviewbotProperties.Timeouts timeouts) {
    this.redisson = redisson;
    this.timeouts = timeouts;
  }

  public LockAttempt tryAcquire(PrKey pr) {
    RLock lock = redisson.getLock(RedisKeys.lock(pr));
    long owner = OWNERS.incrementAndGet();
    try {
      return acquiredInTime(lock, owner) ? new Acquired(lock, owner) : new Held();
    } catch (RedisException e) {
      return new RedisDown(e);
    }
  }

  /** For a {@code finally}. Frees only this acquisition, whatever thread calls it. */
  public void release(Acquired acquired) {
    RLock lock = acquired.lock();
    try {
      uninterruptibly(lock.unlockAsync(acquired.owner()));
    } catch (IllegalMonitorStateException e) {
      log.warn("{} was lost before release; its PR may have been reviewed twice", lock.getName());
    } catch (RedisException e) {
      log.warn(
          "{} not released ({}); it expires on its own",
          lock.getName(),
          e.getClass().getSimpleName());
    }
  }

  /** Waits at most the lock wait plus one operation, so an outage answers within that time. */
  private boolean acquiredInTime(RLock lock, long owner) {
    CompletableFuture<Boolean> attempt =
        lock.tryLockAsync(timeouts.lockWait().toMillis(), NO_LEASE, TimeUnit.MILLISECONDS, owner)
            .toCompletableFuture();
    Duration budget = timeouts.lockWait().plus(timeouts.redis());
    try {
      return uninterruptibly(attempt.copy().orTimeout(budget.toMillis(), TimeUnit.MILLISECONDS));
    } catch (RedisException e) {
      undoIfAcquiredLate(attempt, lock, owner);
      throw e;
    }
  }

  /** A late success would be kept alive by the watchdog: nobody holds its answer. */
  private static void undoIfAcquiredLate(
      CompletableFuture<Boolean> attempt, RLock lock, long owner) {
    attempt.whenComplete(
        (acquired, error) -> {
          if (Boolean.TRUE.equals(acquired)) {
            lock.unlockAsync(owner);
          }
        });
  }

  // Redisson sends the command before it waits, so an interrupted wait would leave a lock nobody
  // releases. join() waits for the answer and keeps the interrupt flag.
  private static <T> T uninterruptibly(CompletionStage<T> command) {
    try {
      return command.toCompletableFuture().join();
    } catch (CompletionException e) {
      throw unwrapped(e);
    }
  }

  private static RuntimeException unwrapped(CompletionException e) {
    Throwable cause = e;
    while ((cause instanceof CompletionException || cause instanceof ExecutionException)
        && cause.getCause() != null) {
      cause = cause.getCause();
    }
    if (cause instanceof RedisException || cause instanceof IllegalMonitorStateException) {
      return (RuntimeException) cause;
    }
    // Async commands fail with whatever broke (a closed channel, a timeout): all of it is Redis down.
    return cause instanceof TimeoutException
        ? new RedisTimeoutException("no answer from Redis in time")
        : new RedisException("Redis command failed", cause);
  }
}
