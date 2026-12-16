package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.failure.TransientReviewException;

class HopDecisionTest {

  private static final Instant NOW = Instant.parse("2026-12-16T15:00:00Z");
  private static final ReviewbotProperties.Backoff BACKOFF =
      new ReviewbotProperties.Backoff(
          List.of(
              Duration.ofSeconds(10), Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15)),
          Duration.ofSeconds(30),
          List.of(Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofMinutes(5)),
          Duration.ofHours(2),
          Duration.ofSeconds(60));

  private final HopDecision decision = new HopDecision(BACKOFF);

  private static final TransientReviewException GITHUB_DOWN =
      new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "503");
  private static final Outcome.Transient TRANSIENT =
      new Outcome.Transient(FailureClass.GITHUB_UNAVAILABLE, GITHUB_DOWN);

  private static Outcome.Defer defer(FailureClass c, Instant notBefore) {
    return new Outcome.Defer(c, notBefore, new DeferReviewException(c, "wait", null, null));
  }

  // --- TRANSIENT: C-2, exhaustion at exactly 5, delays for attempts 1–4

  @Test
  void aFirstErrorRetriesAfterTheFirstDelay() {
    Hop hop = decision.decide(TRANSIENT, new RetryCounters(1, 0, null), NOW);

    assertThat(hop)
        .isEqualTo(
            new Hop.Retry(
                NOW.plusSeconds(10), FailureClass.GITHUB_UNAVAILABLE, new RetryCounters(1, 0, null)));
  }

  @Test
  void theFourthErrorWaitsTheLastDelay() {
    Hop hop = decision.decide(TRANSIENT, new RetryCounters(4, 2, null), NOW);

    assertThat(hop)
        .isEqualTo(
            new Hop.Retry(
                NOW.plus(Duration.ofMinutes(15)),
                FailureClass.GITHUB_UNAVAILABLE,
                new RetryCounters(4, 2, null)));
  }

  @Test
  void theFifthErrorDeadLettersAsExhaustedWithTheExceptionInHand() {
    Hop hop = decision.decide(TRANSIENT, new RetryCounters(5, 1, null), NOW);

    assertThat(hop)
        .isEqualTo(
            new Hop.DeadLetter(
                FailureClass.GITHUB_UNAVAILABLE.exhausted(), GITHUB_DOWN, new RetryCounters(5, 1, null)));
  }

  @Test
  void beyondTheBudgetStillDeadLetters() {
    assertThat(decision.decide(TRANSIENT, new RetryCounters(7, 0, null), NOW))
        .isInstanceOf(Hop.DeadLetter.class);
  }

  // --- DEFER: C-3, the clock starts at the first defer, never at receipt

  @Test
  void aFirstDeferStartsTheClockNowAndCountsTheDefer() {
    Hop hop = decision.decide(defer(FailureClass.LOCK_HELD, null), new RetryCounters(1, 0, null), NOW);

    assertThat(hop)
        .isEqualTo(
            new Hop.Retry(NOW.plusSeconds(30), FailureClass.LOCK_HELD, new RetryCounters(1, 1, NOW)));
  }

  @Test
  void aRecordThatWaitedHoursInTheBacklogDoesNotEscalateOnItsFirstDefer() {
    // C-3: first_received_at may be 3 h old; it is not an input at all, so only a null clock counts.
    Hop hop = decision.decide(defer(FailureClass.RATE_LIMIT, null), RetryCounters.NONE, NOW);

    assertThat(hop).isInstanceOf(Hop.Retry.class);
  }

  @Test
  void aLaterDeferKeepsTheFirstClock() {
    Instant first = NOW.minus(Duration.ofMinutes(40));

    Hop hop = decision.decide(defer(FailureClass.RATE_LIMIT, null), new RetryCounters(1, 2, first), NOW);

    assertThat(hop)
        .isEqualTo(
            new Hop.Retry(
                NOW.plus(Duration.ofMinutes(5)), FailureClass.RATE_LIMIT, new RetryCounters(1, 3, first)));
  }

  @Test
  void exactlyTwoHoursDeferredStillRetries() {
    Hop hop =
        decision.decide(
            defer(FailureClass.LOCK_HELD, null), new RetryCounters(1, 9, NOW.minus(Duration.ofHours(2))), NOW);

    assertThat(hop).isInstanceOf(Hop.Retry.class);
  }

  @Test
  void justUnderTwoHoursDeferredRetries() {
    Instant first = NOW.minus(Duration.ofHours(2)).plusMillis(1);

    assertThat(decision.decide(defer(FailureClass.LOCK_HELD, null), new RetryCounters(1, 9, first), NOW))
        .isInstanceOf(Hop.Retry.class);
  }

  @Test
  void justOverTwoHoursDeferredEscalatesToCouldNotSchedule() {
    Instant first = NOW.minus(Duration.ofHours(2)).minusMillis(1);
    Outcome.Defer lockHeld = defer(FailureClass.LOCK_HELD, null);

    Hop hop = decision.decide(lockHeld, new RetryCounters(2, 9, first), NOW);

    assertThat(hop)
        .isEqualTo(
            new Hop.DeadLetter(
                FailureClass.COULD_NOT_SCHEDULE, lockHeld.exception(), new RetryCounters(2, 9, first)));
  }

  @Test
  void aProviderRetryAfterIsTheNotBefore() {
    Instant retryAfter = NOW.plusSeconds(17);

    Hop hop =
        decision.decide(defer(FailureClass.PROVIDER_THROTTLE, retryAfter), RetryCounters.NONE, NOW);

    assertThat(((Hop.Retry) hop).notBefore()).isEqualTo(retryAfter);
  }

  @Test
  void aDeferNeverChangesTheErrorCount() {
    Hop hop = decision.decide(defer(FailureClass.LOCK_HELD, null), new RetryCounters(3, 0, null), NOW);

    assertThat(((Hop.Retry) hop).counters().errorAttempts()).isEqualTo(3);
  }

  // --- TERMINAL and BREAKER_PARKED

  @Test
  void aTerminalDeadLettersWithItsOwnClass() {
    var gone = new TerminalReviewException(FailureClass.PR_NOT_FOUND, "404");
    RetryCounters counted = new RetryCounters(2, 1, null);

    Hop hop = decision.decide(new Outcome.Terminal(FailureClass.PR_NOT_FOUND, gone), counted, NOW);

    assertThat(hop).isEqualTo(new Hop.DeadLetter(FailureClass.PR_NOT_FOUND, gone, counted));
  }

  @Test
  void aBreakerParkRetriesAfterTheCooldownWithNoCounterChange() {
    RetryCounters counted = new RetryCounters(3, 2, NOW.minusSeconds(600));

    Hop hop = decision.decide(new Outcome.BreakerParked(Dependency.ANTHROPIC), counted, NOW);

    assertThat(hop)
        .isEqualTo(new Hop.Retry(NOW.plusSeconds(60), FailureClass.BREAKER_PARKED, counted));
  }

  @Test
  void aBreakerParkNeverEscalatesEvenPastTheDeferSla() {
    RetryCounters counted = new RetryCounters(1, 4, NOW.minus(Duration.ofHours(5)));

    assertThat(decision.decide(new Outcome.BreakerParked(Dependency.REDIS), counted, NOW))
        .isInstanceOf(Hop.Retry.class);
  }

  // --- no hop

  @Test
  void successAndSkipHaveNoHop() {
    assertThatThrownBy(() -> decision.decide(Outcome.SUCCESS, RetryCounters.NONE, NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> decision.decide(Outcome.Skip.NO_CLASS, RetryCounters.NONE, NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
