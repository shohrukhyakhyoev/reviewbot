package dev.reviewbot.shared.redis;

import org.redisson.api.RLock;
import org.redisson.client.RedisException;

/** The three answers of {@link ReviewLockService#tryAcquire} (§7.1 step 5). */
public sealed interface LockAttempt {

  /** Ours until {@link ReviewLockService#release}. */
  final class Acquired implements LockAttempt {
    private final RLock lock;
    private final long owner;

    Acquired(RLock lock, long owner) {
      this.lock = lock;
      this.owner = owner;
    }

    RLock lock() {
      return lock;
    }

    long owner() {
      return owner;
    }
  }

  /** Another worker has this PR: {@code DEFER(LOCK_HELD)}. */
  record Held() implements LockAttempt {}

  /** Redis did not answer: {@code BREAKER_PARKED(redis)}. */
  record RedisDown(RedisException cause) implements LockAttempt {}
}
