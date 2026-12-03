package dev.reviewbot.shared.review;

import static dev.reviewbot.shared.review.Checks.requireText;

/** One changed file; {@code patchOmitted}: it has changes the provider did not send. */
public record DiffFile(String path, String patch, String status, boolean patchOmitted) {

  public DiffFile {
    requireText(path, "path");
    requireText(status, "status");
    if (patch == null) {
      throw new IllegalArgumentException("patch must not be null (use \"\" for no patch)");
    }
    if (patchOmitted && !patch.isEmpty()) {
      throw new IllegalArgumentException("an omitted patch must be \"\"");
    }
  }

  public DiffFile(String path, String patch, String status) {
    this(path, patch, status, false);
  }
}
