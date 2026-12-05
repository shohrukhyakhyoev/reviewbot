package dev.reviewbot.shared.pipeline;

import java.time.Instant;
import java.util.Objects;

import dev.reviewbot.shared.config.RepoConfig;

/**
 * What one attempt knows beyond the event: when the event first arrived (§3.2 header) and the repo's
 * {@code .reviewbot.yml}, defaults until E9-2 loads the file.
 */
public record AttemptContext(Instant firstReceivedAt, RepoConfig repoConfig) {

  public AttemptContext {
    Objects.requireNonNull(firstReceivedAt, "firstReceivedAt");
    Objects.requireNonNull(repoConfig, "repoConfig");
  }
}
