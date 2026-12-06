package dev.reviewbot.shared.pipeline;

import java.time.Instant;
import java.util.Objects;

import dev.reviewbot.shared.config.RepoConfig;

/**
 * What one attempt knows beyond the event: when the event first arrived (§3.2 header), the
 * counters its retry headers carried, and the repo's {@code .reviewbot.yml} (defaults until E9-2
 * loads the file). The header counters are a seed for before step 6; once a row is claimed, read
 * the counters from {@link dev.reviewbot.shared.reviews.ClaimResult.Claimed} instead.
 */
public record AttemptContext(
    Instant firstReceivedAt, RetryCounters headerCounters, RepoConfig repoConfig) {

  public AttemptContext {
    Objects.requireNonNull(firstReceivedAt, "firstReceivedAt");
    Objects.requireNonNull(headerCounters, "headerCounters");
    Objects.requireNonNull(repoConfig, "repoConfig");
  }
}
