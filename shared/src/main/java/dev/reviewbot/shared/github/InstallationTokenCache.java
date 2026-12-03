package dev.reviewbot.shared.github;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongFunction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One token per installation, renewed lazily inside its last 5 minutes; one exchange at a time. */
final class InstallationTokenCache {

  static final Duration REFRESH_BEFORE_EXPIRY = Duration.ofMinutes(5);
  static final Duration RENEWAL_BACKOFF = Duration.ofSeconds(30);
  private static final Logger LOG = LoggerFactory.getLogger(InstallationTokenCache.class);

  private final LongFunction<InstallationToken> exchange;
  private final Clock clock;
  private final ConcurrentMap<Long, Slot> slots = new ConcurrentHashMap<>();

  private static final class Slot {
    // ReentrantLock, not synchronized: the exchange is network I/O and would pin a virtual thread.
    final ReentrantLock lock = new ReentrantLock();
    volatile InstallationToken token;
    // After a failed early renewal, callers use the still-valid token until this instant instead
    // of queueing behind one more exchange that is likely to fail too.
    volatile Instant nextRenewalAttempt = Instant.MIN;
  }

  InstallationTokenCache(LongFunction<InstallationToken> exchange, Clock clock) {
    this.exchange = exchange;
    this.clock = clock;
  }

  InstallationToken get(long installationId) {
    Slot slot = slot(installationId);
    InstallationToken cached = slot.token;
    if (isFresh(cached) || isBackingOff(slot, cached)) {
      return cached;
    }
    slot.lock.lock();
    try {
      // Re-check: a caller that held the lock before us may have refreshed already.
      InstallationToken current = slot.token;
      if (isFresh(current) || isBackingOff(slot, current)) {
        return current;
      }
      return renewOrKeepValid(slot, installationId);
    } finally {
      slot.lock.unlock();
    }
  }

  /** After a 401 on {@code rejected}: it is dead, so a failed renewal leaves no token behind. */
  InstallationToken replaceRejected(long installationId, InstallationToken rejected) {
    return renewUnlessReplaced(installationId, rejected, true);
  }

  /** After a 403/404 that a newer token might fix: a failed renewal keeps {@code suspect}. */
  InstallationToken renewSuspect(long installationId, InstallationToken suspect) {
    return renewUnlessReplaced(installationId, suspect, false);
  }

  private InstallationToken renewUnlessReplaced(
      long installationId, InstallationToken old, boolean dead) {
    Slot slot = slot(installationId);
    slot.lock.lock();
    try {
      InstallationToken current = slot.token;
      if (current != old && isValid(current)) {
        return current;
      }
      if (dead) {
        slot.token = null;
      }
      return renew(slot, installationId);
    } finally {
      slot.lock.unlock();
    }
  }

  private Slot slot(long installationId) {
    return slots.computeIfAbsent(installationId, id -> new Slot());
  }

  // Renewing early is a courtesy: while the current token still works, a failed exchange must not
  // fail the call.
  private InstallationToken renewOrKeepValid(Slot slot, long installationId) {
    try {
      return renew(slot, installationId);
    } catch (RuntimeException e) {
      InstallationToken current = slot.token;
      if (!isValid(current)) {
        throw e;
      }
      slot.nextRenewalAttempt = clock.instant().plus(RENEWAL_BACKOFF);
      LOG.warn(
          "GitHub token renewal failed for installation {} ({}); using the current token until it expires",
          installationId,
          e.getClass().getSimpleName());
      return current;
    }
  }

  private InstallationToken renew(Slot slot, long installationId) {
    InstallationToken fresh = exchange.apply(installationId);
    slot.token = fresh;
    return fresh;
  }

  private boolean isBackingOff(Slot slot, InstallationToken token) {
    return isValid(token) && clock.instant().isBefore(slot.nextRenewalAttempt);
  }

  private boolean isValid(InstallationToken token) {
    return token != null && clock.instant().isBefore(token.expiresAt());
  }

  private boolean isFresh(InstallationToken token) {
    return token != null
        && clock.instant().isBefore(token.expiresAt().minus(REFRESH_BEFORE_EXPIRY));
  }
}
