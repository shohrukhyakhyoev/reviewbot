package dev.reviewbot.shared.pipeline;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.pipeline.Hop.DeadLetter;
import dev.reviewbot.shared.pipeline.Hop.Retry;

/**
 * §7.2's one decision for a failed attempt: retry (when, with which counters) or dead-letter. The
 * single source of truth for exhaustion (C-2) and the defer SLA (C-3); the retry worker reuses it.
 */
public final class HopDecision {

  private final ReviewbotProperties.Backoff backoff;

  public HopDecision(ReviewbotProperties.Backoff backoff) {
    this.backoff = Objects.requireNonNull(backoff, "backoff");
  }

  /**
   * {@code counted} are this attempt's counters: {@code errorAttempts} already includes this
   * attempt (the claim counted it, or the caller added it for an unclaimed TRANSIENT);
   * {@code deferAttempts} and {@code firstDeferredAt} are as they were before this attempt.
   */
  public Hop decide(Outcome outcome, RetryCounters counted, Instant now) {
    return switch (outcome) {
      case Outcome.Transient error -> afterError(error, counted, now);
      case Outcome.Defer defer -> afterDefer(defer, counted, now);
      case Outcome.Terminal terminal ->
          new DeadLetter(terminal.failureClass(), terminal.exception(), counted);
      case Outcome.BreakerParked parked ->
          new Retry(now.plus(breakerCooldown()), FailureClass.BREAKER_PARKED, counted);
      case Outcome.Success success -> throw noHop(success);
      case Outcome.Skip skip -> throw noHop(skip);
    };
  }

  private Hop afterError(Outcome.Transient error, RetryCounters counted, Instant now) {
    int attempt = counted.errorAttempts();
    if (attempt >= maxErrorAttempts()) {
      return new DeadLetter(error.failureClass().exhausted(), error.exception(), counted);
    }
    return new Retry(now.plus(errorDelay(attempt)), error.failureClass(), counted);
  }

  // C-3: the SLA clock starts at the first defer, never at receipt.
  private Hop afterDefer(Outcome.Defer defer, RetryCounters counted, Instant now) {
    Instant firstDeferredAt = counted.firstDeferredAt() == null ? now : counted.firstDeferredAt();
    if (Duration.between(firstDeferredAt, now).compareTo(deferSla()) > 0) {
      return new DeadLetter(FailureClass.COULD_NOT_SCHEDULE, defer.exception(), counted);
    }
    var deferred =
        new RetryCounters(counted.errorAttempts(), counted.deferAttempts() + 1, firstDeferredAt);
    return new Retry(
        deferNotBefore(defer, counted.deferAttempts(), now), defer.failureClass(), deferred);
  }

  private static IllegalArgumentException noHop(Outcome outcome) {
    return new IllegalArgumentException(outcome + " has no retry or DLQ hop");
  }

  /** The §12 defer schedule; a provider's Retry-After wins. */
  private Instant deferNotBefore(Outcome.Defer defer, int defersBefore, Instant now) {
    return defer
        .notBeforeIfAny()
        .orElseGet(
            () ->
                now.plus(
                    defer.failureClass().equals(FailureClass.LOCK_HELD)
                        ? backoff.lockHeldDelay()
                        : capped(backoff.rateLimitDelays(), defersBefore)));
  }

  /** Error attempts 1–4 wait {@code errorDelays[attempt - 1]}; the last one never retries. */
  private Duration errorDelay(int failedAttempt) {
    return backoff.errorDelays().get(failedAttempt - 1);
  }

  /** {@code errorDelays.size() + 1}: 5 at the §12 defaults. */
  private int maxErrorAttempts() {
    return backoff.errorDelays().size() + 1;
  }

  private Duration deferSla() {
    return backoff.deferSla();
  }

  private Duration breakerCooldown() {
    return backoff.breakerCooldown();
  }

  // Attempt n waits the nth delay; later attempts stay on the last one.
  private static Duration capped(List<Duration> delays, int index) {
    return delays.get(Math.min(index, delays.size() - 1));
  }
}
