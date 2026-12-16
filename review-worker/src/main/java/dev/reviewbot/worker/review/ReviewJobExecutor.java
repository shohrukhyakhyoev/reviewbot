package dev.reviewbot.worker.review;

import java.util.Objects;

import dev.reviewbot.shared.config.RepoConfigSource;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.pipeline.AttemptContext;
import dev.reviewbot.shared.pipeline.ReviewPipeline;
import dev.reviewbot.shared.pipeline.ReviewResult;
import dev.reviewbot.worker.engine.CoalescePlan.Job;
import dev.reviewbot.worker.engine.JobExecutor;

/** The engine's job: one coalesced event through {@code processReview} with its header context. */
public final class ReviewJobExecutor implements JobExecutor {

  private final ReviewPipeline pipeline;
  private final RepoConfigSource repoConfigs;

  public ReviewJobExecutor(ReviewPipeline pipeline, RepoConfigSource repoConfigs) {
    this.pipeline = Objects.requireNonNull(pipeline, "pipeline");
    this.repoConfigs = Objects.requireNonNull(repoConfigs, "repoConfigs");
  }

  @Override
  public ReviewResult execute(Job job) {
    ReviewRequestedEnvelope event = job.envelope();
    var pr = new PrKey(event.installationId(), event.repoFullName(), event.prNumber());
    return pipeline.process(event, AttemptContext.fromRecord(job.record(), repoConfigs.load(pr)));
  }
}
