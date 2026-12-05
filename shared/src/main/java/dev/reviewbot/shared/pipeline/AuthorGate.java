package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.config.ReviewAuthors;
import dev.reviewbot.shared.keys.PrKey;

/** §7.1 step 2.5 (S-1): may this PR's author make the installation owner pay for a review? */
public final class AuthorGate {

  // GitHub's author_association for "has had commits merged here before" (unverified, §19.10).
  static final String PRIOR_CONTRIBUTOR = "CONTRIBUTOR";

  private final AuthorPermissionCache permissions;

  public AuthorGate(AuthorPermissionCache permissions) {
    this.permissions = permissions;
  }

  /** {@code authorAssociation} may be null when GitHub sent none. */
  public boolean isAllowed(
      PrKey pr, String authorLogin, String authorAssociation, ReviewAuthors policy) {
    return switch (policy) {
      case ALL -> true;
      case WRITE -> hasWritePermission(pr, authorLogin);
      case CONTRIBUTORS -> isPriorContributor(authorAssociation) || hasWritePermission(pr, authorLogin);
    };
  }

  private boolean hasWritePermission(PrKey pr, String authorLogin) {
    return permissions.permission(pr, authorLogin).canWrite();
  }

  private static boolean isPriorContributor(String authorAssociation) {
    return PRIOR_CONTRIBUTOR.equals(authorAssociation);
  }
}
