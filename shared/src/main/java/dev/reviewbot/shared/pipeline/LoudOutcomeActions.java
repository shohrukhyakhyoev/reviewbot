package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;

/**
 * E5-9a's stand-in for the §7.2 actions: SUCCESS and SKIP need none; every other outcome is reported
 * as an error and a {@code handler_unimplemented} metric, never dropped silently. E5-9b replaces it.
 * Until then such a record completes with no retry or DLQ hop, so its review is lost (loudly).
 */
public final class LoudOutcomeActions implements OutcomeActions {

  private static final Logger LOG = LoggerFactory.getLogger(LoudOutcomeActions.class);

  private final OutcomeMetrics metrics;

  public LoudOutcomeActions(OutcomeMetrics metrics) {
    this.metrics = Objects.requireNonNull(metrics, "metrics");
  }

  @Override
  public void onClaimed(
      Outcome outcome, ClaimResult.Claimed row, ReviewRequestedEnvelope event, AttemptContext ctx) {
    if (OutcomeLabel.needsNoAction(outcome)) {
      return;
    }
    var label = OutcomeLabel.of(outcome);
    LOG.error(
        "§7.2 {}({}) not implemented until E5-9b: row {} left as is, nothing produced (event {})",
        label.outcome(),
        label.failureClass(),
        row.rowId(),
        event.eventId());
    metrics.handlerUnimplemented(label);
  }

  @Override
  public void onUnclaimed(
      Outcome outcome, ReviewKey key, ReviewRequestedEnvelope event, AttemptContext ctx) {
    if (OutcomeLabel.needsNoAction(outcome)) {
      return;
    }
    var label = OutcomeLabel.of(outcome);
    LOG.error(
        "§7.2 {}({}) not implemented until E5-9b: nothing produced for {} (event {})",
        label.outcome(),
        label.failureClass(),
        key,
        event.eventId());
    metrics.handlerUnimplemented(label);
  }
}
