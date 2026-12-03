package dev.reviewbot.shared.github;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

final class RecordingGitHubMetrics implements GitHubMetrics {

  final Map<Long, Long> rateLimitRemaining = new ConcurrentHashMap<>();
  final AtomicInteger credentialAlerts = new AtomicInteger();

  @Override
  public void rateLimitRemaining(long installationId, long remaining) {
    rateLimitRemaining.put(installationId, remaining);
  }

  @Override
  public void appCredentialsRejected() {
    credentialAlerts.incrementAndGet();
  }
}
