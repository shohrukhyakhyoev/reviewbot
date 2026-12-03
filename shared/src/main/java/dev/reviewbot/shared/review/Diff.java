package dev.reviewbot.shared.review;

import static dev.reviewbot.shared.review.Checks.immutableCopy;

import java.util.List;

/** The code to review; {@code listingCut}: the provider listed only some of the files. */
public record Diff(List<DiffFile> files, boolean listingCut) {

  public Diff {
    files = immutableCopy(files, "files");
  }

  public Diff(List<DiffFile> files) {
    this(files, false);
  }

  /** False when any changed line is missing: a file without its patch, or files not listed. */
  public boolean isComplete() {
    return !listingCut && files.stream().noneMatch(DiffFile::patchOmitted);
  }
}
