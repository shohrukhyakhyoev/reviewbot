package dev.reviewbot.shared.failure;

/** The dependencies an outage can park work on (§11.2; KMS is E5-3's addition, not in the spec). */
public enum Dependency {
  GITHUB,
  ANTHROPIC,
  POSTGRES,
  REDIS,
  KMS
}
