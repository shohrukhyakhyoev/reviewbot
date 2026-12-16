package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;

/**
 * {@code processReview} (§2): §7.1 steps 1–13 for one event, shared by both workers.
 */
public final class ReviewPipeline {

  private final ReviewGates gates;
  private final LockedReview locked;

  public ReviewPipeline(ReviewGates gates, LockedReview locked) {
    this.gates = Objects.requireNonNull(gates, "gates");
    this.locked = Objects.requireNonNull(locked, "locked");
  }

  public ReviewResult process(ReviewRequestedEnvelope event, AttemptContext ctx) {
    return switch (gates.pass(event, ctx)) {
      case GateResult.Stop stop -> new UnhandledOutcome(stop.outcome());
      case GateResult.Proceed proceed -> locked.run(proceed, event, ctx);
    };
  }
}
