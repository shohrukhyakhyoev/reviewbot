package dev.reviewbot.shared.github;

import java.time.Instant;

/** What step 3 needs from {@code GET /repos/{r}/pulls/{p}}. */
public record PullRequest(String state, boolean merged, boolean draft, String headSha, Instant updatedAt) {

  public boolean isOpen() {
    return "open".equals(state);
  }
}
