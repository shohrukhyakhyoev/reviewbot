package dev.reviewbot.shared.github;

/** What the GitHub client reports; E7 replaces the logging implementation. */
public interface GitHubMetrics {

  /** Gauge: the latest {@code x-ratelimit-remaining} GitHub reported for this installation. */
  void rateLimitRemaining(long installationId, long remaining);

  /** Alert: GitHub rejected our App JWT twice, so our app id or private key is wrong. */
  void appCredentialsRejected();
}
