package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.redis.DedupService;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewRepository;

/**
 * §7.1 step 13: the row first, then the dedup marker; the lock's owner unlocks after (I8).
 */
public final class ReviewFinalize implements FinalizeStep {

  private final ReviewRepository reviews;
  private final DedupService dedup;

  public ReviewFinalize(ReviewRepository reviews, DedupService dedup) {
    this.reviews = Objects.requireNonNull(reviews, "reviews");
    this.dedup = Objects.requireNonNull(dedup, "dedup");
  }

  @Override
  public Outcome finish(
      GateResult.Proceed proceed, ClaimResult.Claimed claim, long githubReviewId) {
    reviews.finalizeSucceeded(claim.rowId(), githubReviewId);
    dedup.markReviewed(proceed.key());
    return Outcome.SUCCESS;
  }
}
