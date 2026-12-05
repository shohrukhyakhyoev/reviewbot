package dev.reviewbot.shared.github;

import java.time.Instant;

/**
 * What steps 2.5 and 3 need from {@code GET /repos/{r}/pulls/{p}}; {@code authorAssociation} is
 * null when GitHub sends none.
 */
public record PullRequest(
    String state,
    boolean merged,
    boolean draft,
    String headSha,
    Instant updatedAt,
    String authorLogin,
    String authorAssociation) {

  public boolean isOpen() {
    return "open".equals(state);
  }
}
