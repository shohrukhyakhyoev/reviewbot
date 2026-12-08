package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;

/**
 * §7.1 step 13 (E5-9a) for a review that is on GitHub: posted now, or adopted by E5-8's guard. It
 * runs the I8 order up to the marker; the lock's owner unlocks afterwards (ADR 0015).
 */
@FunctionalInterface
public interface FinalizeStep {

  Outcome finish(GateResult.Proceed proceed, ClaimResult.Claimed claim, long githubReviewId);
}
