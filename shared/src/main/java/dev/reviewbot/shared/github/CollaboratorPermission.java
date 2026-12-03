package dev.reviewbot.shared.github;

import java.util.Locale;

/** GitHub's legacy {@code permission} field: maintain reads as WRITE, triage as READ. */
public enum CollaboratorPermission {
  ADMIN,
  WRITE,
  READ,
  NONE;

  /** An unknown value is NONE: step 2.5 must fail closed, never review an unvetted author. */
  static CollaboratorPermission fromGitHub(String value) {
    return switch (value.toLowerCase(Locale.ROOT)) {
      case "admin" -> ADMIN;
      case "write" -> WRITE;
      case "read" -> READ;
      default -> NONE;
    };
  }

  public boolean canWrite() {
    return this == ADMIN || this == WRITE;
  }
}
