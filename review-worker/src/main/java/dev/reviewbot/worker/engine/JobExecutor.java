package dev.reviewbot.worker.engine;

import dev.reviewbot.shared.pipeline.ReviewResult;
import dev.reviewbot.worker.engine.CoalescePlan.Job;

/**
 * Runs one coalesced job to its outcome, saying whether its §7.2 actions already ran; a throw is
 * classified by the drainer as not acted on.
 */
@FunctionalInterface
public interface JobExecutor {

  ReviewResult execute(Job job);
}
