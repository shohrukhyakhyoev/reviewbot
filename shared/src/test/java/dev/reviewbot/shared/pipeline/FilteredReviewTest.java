package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.review.Severity;

class FilteredReviewTest {

  @Test
  void laterChangesToTheCallersListDoNotLeakIn() {
    List<Finding> findings = new ArrayList<>();
    FilteredReview review = new FilteredReview(findings, true);

    findings.add(new Finding("A.java", "npe", Severity.MAJOR, "x is null"));

    assertThat(review.findings()).isEmpty();
  }

  @Test
  void missingFindingsAreRefused() {
    assertThatThrownBy(() -> new FilteredReview(null, true)).isInstanceOf(NullPointerException.class);
  }
}
