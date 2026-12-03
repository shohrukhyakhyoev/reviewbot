package dev.reviewbot.shared.github;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Metrics as log lines until E7 brings Micrometer. */
public final class LoggingGitHubMetrics implements GitHubMetrics {

  private static final Logger LOG = LoggerFactory.getLogger(LoggingGitHubMetrics.class);

  @Override
  public void rateLimitRemaining(long installationId, long remaining) {
    LOG.debug("github rate limit installation={} remaining={}", installationId, remaining);
  }

  @Override
  public void appCredentialsRejected() {
    LOG.error("github rejected the App JWT twice: check the configured app id and private key");
  }
}
