package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;

/**
 * §7.1 steps 12–13 (E5-7 to E5-9a): post the review, then finalize. A review with no findings still
 * posts "no significant issues", so a clean PR never looks like a bot that did not run (step 11).
 */
@FunctionalInterface
public interface PostStep {

  Outcome post(GateResult.Proceed proceed, ClaimResult.Claimed claim, FilteredReview review);
}
