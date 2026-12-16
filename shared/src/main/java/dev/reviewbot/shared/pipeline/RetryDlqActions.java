package dev.reviewbot.shared.pipeline;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/** The §7.2 failure rows: decide the hop, land its letter, keep the row in step (best-effort). */
public final class RetryDlqActions implements OutcomeActions {

  private static final Logger LOG = LoggerFactory.getLogger(RetryDlqActions.class);

  private final HopDecision decision;
  private final LandingProducer landing;
  private final ReviewRepository reviews;
  private final Clock clock;

  public RetryDlqActions(
      HopDecision decision, LandingProducer landing, ReviewRepository reviews, Clock clock) {
    this.decision = Objects.requireNonNull(decision, "decision");
    this.landing = Objects.requireNonNull(landing, "landing");
    this.reviews = Objects.requireNonNull(reviews, "reviews");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /**
   * Retry: row, then letter ({@code AWAITING_RETRY} is not final, so a crash between them only
   * redelivers). Dead letter: letter, then row ({@code FAILED} is final, so it waits until the DLQ
   * record exists, C-6).
   */
  @Override
  public void onClaimed(
      Outcome outcome, ClaimResult.Claimed row, ReviewRequestedEnvelope event, AttemptContext ctx) {
    if (OutcomeLabel.needsNoAction(outcome)) {
      return;
    }
    Instant now = clock.instant();
    switch (decision.decide(outcome, countersOf(row), now)) {
      case Hop.Retry retry -> {
        parkRow(row, outcome, retry);
        send(retry, event, ctx, now);
      }
      case Hop.DeadLetter deadLetter -> {
        send(deadLetter, event, ctx, now);
        bestEffort("fail the row", () -> reviews.failClaimed(row.rowId(), deadLetter.failureClass()));
      }
    }
  }

  @Override
  public void onUnclaimed(
      Outcome outcome, ReviewKey key, ReviewRequestedEnvelope event, AttemptContext ctx) {
    if (OutcomeLabel.needsNoAction(outcome)) {
      return;
    }
    if (decideFromHeadersAndSend(outcome, event, ctx) instanceof Hop.DeadLetter deadLetter) {
      bestEffort(
          "insert the FAILED row",
          () -> reviews.failUnclaimed(key, ctx.firstReceivedAt(), deadLetter.failureClass()));
    }
  }

  private void parkRow(ClaimResult.Claimed row, Outcome outcome, Hop.Retry retry) {
    if (outcome instanceof Outcome.Defer) {
      bestEffort("start the defer clock", () -> reviews.startDeferClock(row.rowId()));
    }
    bestEffort("park the row", () -> reviews.parkForRetry(row.rowId(), retry.failureClass()));
  }

  private Hop decideFromHeadersAndSend(
      Outcome outcome, ReviewRequestedEnvelope event, AttemptContext ctx) {
    Instant now = clock.instant();
    Hop hop = decision.decide(outcome, countingThisAttempt(outcome, ctx), now);
    send(hop, event, ctx, now);
    return hop;
  }

  /** The claim already counted this attempt in the row. */
  private static RetryCounters countersOf(ClaimResult.Claimed row) {
    return new RetryCounters(row.errorAttempts(), row.deferAttempts(), row.firstDeferredAt());
  }

  // No claim counted this attempt, so count it here as the claim would (P1-2): a first attempt and
  // one after an error hop cost an attempt; one after a free hop (DEFER, BREAKER_PARKED) reuses the
  // count it carries. Left uncounted, a failure before step 6 would retry forever.
  private static RetryCounters countingThisAttempt(Outcome outcome, AttemptContext ctx) {
    RetryCounters headers = ctx.headerCounters();
    boolean costsAnAttempt =
        outcome instanceof Outcome.Transient
            && (headers.errorAttempts() == 0 || ctx.afterAnErrorHop());
    return costsAnAttempt
        ? new RetryCounters(
            headers.errorAttempts() + 1, headers.deferAttempts(), headers.firstDeferredAt())
        : headers;
  }

  /** Turns the hop into its record and returns once it landed (or throws at shutdown). */
  private void send(Hop hop, ReviewRequestedEnvelope event, AttemptContext ctx, Instant now) {
    HopRecord record =
        switch (hop) {
          case Hop.Retry retry -> HopRecords.retry(retry, event, ctx);
          case Hop.DeadLetter deadLetter -> HopRecords.deadLetter(deadLetter, ctx, now);
        };
    landing.produceUntilLanded(record);
  }

  /** V-2: a row write that fails is logged, never thrown; the next claim reconciles the row. */
  private void bestEffort(String rowWrite, Runnable write) {
    try {
      write.run();
    } catch (RuntimeException e) {
      LOG.warn("§7.2 row write '{}' failed, left to the next claim: {}", rowWrite, e.toString());
    }
  }
}
