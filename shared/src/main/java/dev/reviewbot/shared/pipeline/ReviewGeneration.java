package dev.reviewbot.shared.pipeline;

import java.util.List;
import java.util.Objects;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.Review;
import dev.reviewbot.shared.review.ReviewContext;
import dev.reviewbot.shared.review.ReviewGeneratorFactory;
import dev.reviewbot.shared.review.Severity;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;

/** §7.1 steps 7–11 on a claimed row: model, diff, size-guarded generate, filter, then post. */
public final class ReviewGeneration implements AfterClaim {

  private final ReviewGeneratorFactory generators;
  private final DiffSource diffs;
  private final PostStep post;

  public ReviewGeneration(ReviewGeneratorFactory generators, DiffSource diffs, PostStep post) {
    this.generators = Objects.requireNonNull(generators, "generators");
    this.diffs = Objects.requireNonNull(diffs, "diffs");
    this.post = Objects.requireNonNull(post, "post");
  }

  @Override
  public Outcome run(GateResult.Proceed proceed, ClaimResult.Claimed claim, AttemptContext ctx) {
    ReviewKey key = proceed.key();
    RepoConfig config = ctx.repoConfig();
    ModelRef model = generators.modelFor(key.installationId(), config.model());
    ReviewDiff reviewDiff = diffs.diffFor(proceed);
    ReviewContext context = new ReviewContext(key.prKey(), reviewDiff.baseSha(), key.headSha(), key.round());
    Review review = generators.generatorFor(key.installationId()).generate(reviewDiff.diff(), context, model);
    List<Finding> kept = atOrAbove(config.minSeverity(), review.findings());
    return post.post(proceed, claim, new FilteredReview(kept, reviewDiff.diff().isComplete()));
  }

  private static List<Finding> atOrAbove(Severity min, List<Finding> findings) {
    return findings.stream().filter(finding -> finding.severity().atOrAbove(min)).toList();
  }
}
