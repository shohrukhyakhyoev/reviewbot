package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.reviews.ReviewKey;

/** The v1 diff: the whole PR at the live head; partial listings stay flagged (ADR 0011). */
public final class FullPrDiffSource implements DiffSource {

  private final GitHubClient github;

  public FullPrDiffSource(GitHubClient github) {
    this.github = Objects.requireNonNull(github, "github");
  }

  // By SHA, not by PR number: the PR's file list follows every push, so a push during the review
  // would be reviewed and recorded under the live head's SHA.
  @Override
  public ReviewDiff diffFor(GateResult.Proceed proceed) {
    ReviewKey key = proceed.key();
    return ReviewDiff.wholePr(
        github.compareFiles(key.prKey(), proceed.pullRequest().baseSha(), key.headSha()));
  }
}
