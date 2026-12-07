package dev.reviewbot.shared.pipeline;

import java.util.List;
import java.util.Objects;

import dev.reviewbot.shared.review.Finding;

/**
 * What step 12 posts: the findings at or above {@code min_severity}, possibly none, and whether the
 * model saw the whole diff (if not, the comment says so).
 */
public record FilteredReview(List<Finding> findings, boolean diffComplete) {

  public FilteredReview {
    Objects.requireNonNull(findings, "findings");
    findings = List.copyOf(findings);
  }
}
