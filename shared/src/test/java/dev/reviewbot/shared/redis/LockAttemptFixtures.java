package dev.reviewbot.shared.redis;

import dev.reviewbot.shared.redis.LockAttempt.Acquired;

/** Lets other modules' unit tests produce the {@code Acquired} answer without a real Redis. */
public final class LockAttemptFixtures {

  private LockAttemptFixtures() {}

  public static Acquired acquired() {
    return new Acquired(null, 1L);
  }
}
