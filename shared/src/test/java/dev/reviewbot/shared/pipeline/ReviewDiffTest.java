package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.review.Diff;

class ReviewDiffTest {

  private static final Diff DIFF = new Diff(List.of());

  @Test
  void theWholePrHasNoBase() {
    assertThat(ReviewDiff.wholePr(DIFF)).isEqualTo(new ReviewDiff(null, DIFF));
  }

  @Test
  void aBlankBaseOrAMissingDiffIsRefused() {
    assertThatThrownBy(() -> new ReviewDiff(" ", DIFF)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ReviewDiff("abc", null)).isInstanceOf(NullPointerException.class);
  }
}
