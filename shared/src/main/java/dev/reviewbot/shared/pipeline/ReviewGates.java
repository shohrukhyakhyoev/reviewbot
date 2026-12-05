package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.redis.DedupService;
import dev.reviewbot.shared.redis.DedupService.Verdict;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/**
 * §7.1 steps 1–4, cheapest first: an event that is already reviewed, throttled, unauthorized or
 * keyless costs no LLM call and as little GitHub as possible. A gate's own verdict is returned as a
 * Stop; a failure underneath it (GitHub, Postgres, Redis) is thrown, already classified, for the
 * drainer's catch-all (I5).
 */
public final class ReviewGates {

  // v1 has one round per SHA; /rereview rounds are v1.5 (§7.1 step 6, C-4).
  static final int ROUND = 1;

  private final DedupService dedup;
  private final ReviewRepository reviews;
  private final AuthorGate authors;
  private final InstallationRepository installations;
  private final GitHubClient github;
  private final int rateCapPerInstallation;

  public ReviewGates(
      DedupService dedup,
      ReviewRepository reviews,
      AuthorGate authors,
      InstallationRepository installations,
      GitHubClient github,
      int rateCapPerInstallation) {
    this.dedup = dedup;
    this.reviews = reviews;
    this.authors = authors;
    this.installations = installations;
    this.github = github;
    this.rateCapPerInstallation = rateCapPerInstallation;
  }

  public GateResult pass(ReviewRequestedEnvelope event, AttemptContext ctx) {
    PrKey pr = new PrKey(event.installationId(), event.repoFullName(), event.prNumber());
    ReviewKey eventKey = reviewKey(event, event.headSha());

    if (alreadyReviewed(eventKey)) {
      return new GateResult.Stop(Outcome.Skip.NO_CLASS);
    }
    if (reviews.countInFlight(event.installationId()) >= rateCapPerInstallation) {
      return new GateResult.Stop(rateLimited());
    }
    boolean authorInEvent = event.authorLogin() != null && !event.authorLogin().isBlank();
    if (authorInEvent
        && !authorAllowed(pr, event.authorLogin(), event.authorAssociation(), ctx)) {
      return skipWithRow(eventKey, ctx, FailureClass.AUTHOR_NOT_PERMITTED);
    }
    if (!installations.hasApiKey(event.installationId())) {
      return new GateResult.Stop(missingApiKey());
    }

    PullRequest pullRequest = github.getPullRequest(pr);
    if (!pullRequest.isOpen()) {
      return skipWithRow(eventKey, ctx, FailureClass.PR_CLOSED);
    }
    // §3.3: author_login is optional, so an older gateway's event or a replayed DLQ entry lacks it.
    // Its author check waits for the live PR, which names the author at no extra fetch.
    if (!authorInEvent
        && !authorAllowed(pr, pullRequest.authorLogin(), pullRequest.authorAssociation(), ctx)) {
      return skipWithRow(eventKey, ctx, FailureClass.AUTHOR_NOT_PERMITTED);
    }
    ReviewKey liveKey = reviewKey(event, pullRequest.headSha());
    if (!liveKey.equals(eventKey) && alreadyReviewed(liveKey)) {
      return new GateResult.Stop(Outcome.Skip.NO_CLASS);
    }
    return new GateResult.Proceed(liveKey, pullRequest);
  }

  private boolean authorAllowed(PrKey pr, String login, String association, AttemptContext ctx) {
    return authors.isAllowed(pr, login, association, ctx.repoConfig().reviewAuthors());
  }

  private boolean alreadyReviewed(ReviewKey key) {
    return dedup.check(key) == Verdict.ALREADY_REVIEWED;
  }

  // The row is the owner's answer to "why was this PR not reviewed?"; it is never a dedup marker.
  private GateResult skipWithRow(ReviewKey eventKey, AttemptContext ctx, FailureClass reason) {
    reviews.skip(eventKey, ctx.firstReceivedAt(), reason);
    return new GateResult.Stop(new Outcome.Skip(reason));
  }

  private static Outcome rateLimited() {
    return new Outcome.Defer(
        FailureClass.RATE_LIMIT,
        null,
        new DeferReviewException(
            FailureClass.RATE_LIMIT, "installation at its in-flight review cap", null, null));
  }

  private static Outcome missingApiKey() {
    return new Outcome.Terminal(
        FailureClass.MISSING_OR_INVALID_API_KEY,
        new TerminalReviewException(
            FailureClass.MISSING_OR_INVALID_API_KEY, "installation has no API key"));
  }

  private static ReviewKey reviewKey(ReviewRequestedEnvelope event, String sha) {
    return new ReviewKey(
        event.installationId(), event.repoFullName(), event.prNumber(), sha, ROUND);
  }
}
