package dev.reviewbot.shared.pipeline;

import java.util.Objects;
import java.util.OptionalLong;

import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.marker.MarkerSearch;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/**
 * §7.1 step 12 in v1: post the review and hand its id to finalize. Blind on a first attempt; after
 * a post attempt (12b) it looks for the review on GitHub first.
 */
public final class BlindPost implements PostStep {

  private final ReviewBody bodies;
  private final ReviewRepository reviews;
  private final GitHubClient github;
  private final MarkerSearch search;
  private final FinalizeStep finalize;

  public BlindPost(
      ReviewBody bodies,
      ReviewRepository reviews,
      GitHubClient github,
      MarkerSearch search,
      FinalizeStep finalize) {
    this.bodies = Objects.requireNonNull(bodies, "bodies");
    this.reviews = Objects.requireNonNull(reviews, "reviews");
    this.github = Objects.requireNonNull(github, "github");
    this.search = Objects.requireNonNull(search, "search");
    this.finalize = Objects.requireNonNull(finalize, "finalize");
  }

  @Override
  public Outcome post(GateResult.Proceed proceed, ClaimResult.Claimed claim, FilteredReview review) {
    ReviewKey key = proceed.key();
    long githubReviewId = alreadyPostedId(claim, key).orElseGet(() -> postNow(claim, key, review));
    return finalize.finish(proceed, claim, githubReviewId);
  }

  // 12b: only a stamped row can have a review on GitHub already; a first attempt never reads.
  private OptionalLong alreadyPostedId(ClaimResult.Claimed claim, ReviewKey key) {
    return claim.postAttemptedAt() == null ? OptionalLong.empty() : search.find(key);
  }

  private long postNow(ClaimResult.Claimed claim, ReviewKey key, FilteredReview review) {
    String body = bodies.render(key, review);
    // Stamped before the POST: whatever happens next, the next attempt knows to look first (12b).
    reviews.stampPostAttempt(claim.rowId());
    return github.createReview(key.prKey(), body);
  }
}
