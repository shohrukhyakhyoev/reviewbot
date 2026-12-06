package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.redis.DedupService;
import dev.reviewbot.shared.reviews.ClaimRequest;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/** §7.1 step 6: turns every claim answer into exactly one decision (I5, ADR 0005). */
public final class ClaimStep {

  private final ReviewRepository reviews;
  private final DedupService dedup;

  public ClaimStep(ReviewRepository reviews, DedupService dedup) {
    this.reviews = reviews;
    this.dedup = dedup;
  }

  /** Call only while holding the PR lock; {@code liveKey} carries the live head SHA. */
  public ClaimDecision claim(ReviewKey liveKey, ReviewRequestedEnvelope event, AttemptContext ctx) {
    if (event.force()) {
      return stop(PipelineOutcomes.forceRejected());
    }
    ClaimRequest request =
        new ClaimRequest(liveKey, ctx.firstReceivedAt(), event.replay(), event.force());
    return switch (reviews.claim(request)) {
      case ClaimResult.Claimed claimed -> new ClaimDecision.Continue(claimed);
      case ClaimResult.AlreadySucceeded() -> repopulateMarkerThenSkip(liveKey);
      case ClaimResult.AlreadyFailed() -> stop(Outcome.Skip.NO_CLASS);
      case ClaimResult.RaceLost() -> stop(PipelineOutcomes.raceLost());
      case ClaimResult.ExhaustedPoison(var row) ->
          new ClaimDecision.StopOnOwnRow(PipelineOutcomes.exhaustedPoison(), row);
    };
  }

  private ClaimDecision repopulateMarkerThenSkip(ReviewKey liveKey) {
    dedup.markReviewed(liveKey);
    return stop(Outcome.Skip.NO_CLASS);
  }

  private static ClaimDecision stop(Outcome outcome) {
    return new ClaimDecision.Stop(outcome);
  }
}
