package dev.reviewbot.shared.review;

/** Resolves the generator and the model for one installation (§14.2); the pipeline sees only this. */
public interface ReviewGeneratorFactory {

  ReviewGenerator generatorFor(long installationId);

  /** {@code repoOverride} is null or blank when the repo config names no model. */
  ModelRef modelFor(long installationId, String repoOverride);
}
