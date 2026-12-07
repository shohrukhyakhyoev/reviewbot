package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.review.Diff;

/** A diff and the commit it starts from; a null {@code baseSha} means the whole PR (§7.1 step 8). */
public record ReviewDiff(String baseSha, Diff diff) {

  public ReviewDiff {
    if (baseSha != null && baseSha.isBlank()) {
      throw new IllegalArgumentException("baseSha must be null or non-blank");
    }
    Objects.requireNonNull(diff, "diff");
  }

  public static ReviewDiff wholePr(Diff diff) {
    return new ReviewDiff(null, diff);
  }
}
