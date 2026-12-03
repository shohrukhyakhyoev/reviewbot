package dev.reviewbot.shared.github;

import java.time.Instant;
import java.util.Objects;

/** An installation access token (bearer secret, ~1 h). Prints without its value. */
record InstallationToken(String value, Instant expiresAt) {

  InstallationToken {
    Objects.requireNonNull(value, "value");
    Objects.requireNonNull(expiresAt, "expiresAt");
  }

  @Override
  public String toString() {
    return "InstallationToken[expiresAt=" + expiresAt + "]";
  }
}
