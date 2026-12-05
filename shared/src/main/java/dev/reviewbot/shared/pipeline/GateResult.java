package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.reviews.ReviewKey;

/**
 * How §7.1 steps 1–4 end without throwing: go on to the lock, or stop with a gate's own verdict. A
 * Stop may be DEFER or TERMINAL: the caller routes it through the outcome handler like a classified
 * failure, retry or DLQ produce included (I9), never as "done".
 */
public sealed interface GateResult {

  /** {@code key} carries the PR's live head SHA, which may be newer than the event's. */
  record Proceed(ReviewKey key, PullRequest pullRequest) implements GateResult {
    public Proceed {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(pullRequest, "pullRequest");
    }
  }

  record Stop(Outcome outcome) implements GateResult {
    public Stop {
      Objects.requireNonNull(outcome, "outcome");
      if (outcome instanceof Outcome.Success) {
        throw new IllegalArgumentException("a gate cannot succeed; only step 13 does");
      }
    }
  }
}
