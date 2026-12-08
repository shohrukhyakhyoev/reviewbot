package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/** §7.1 step 12 in v1: post the review blind (no read first) and hand its id to finalize. */
public final class BlindPost implements PostStep {

  private final ReviewBody bodies;
  private final ReviewRepository reviews;
  private final GitHubClient github;
  private final FinalizeStep finalize;

  public BlindPost(
      ReviewBody bodies, ReviewRepository reviews, GitHubClient github, FinalizeStep finalize) {
    this.bodies = Objects.requireNonNull(bodies, "bodies");
    this.reviews = Objects.requireNonNull(reviews, "reviews");
    this.github = Objects.requireNonNull(github, "github");
    this.finalize = Objects.requireNonNull(finalize, "finalize");
  }

  @Override
  public Outcome post(GateResult.Proceed proceed, ClaimResult.Claimed claim, FilteredReview review) {
    ReviewKey key = proceed.key();
    String body = bodies.render(key, review);
    // Stamped before the POST: whatever happens next, the next attempt knows to look first (12b).
    reviews.stampPostAttempt(claim.rowId());
    long githubReviewId = github.createReview(key.prKey(), body);
    return finalize.finish(proceed, claim, githubReviewId);
  }
}
