package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.review.Diff;
import dev.reviewbot.shared.review.DiffFile;
import dev.reviewbot.shared.reviews.ReviewKey;

// The comparison call itself is GitHubClientTest.aComparisonIsAskedForByBothShasAndKeepsItsGaps.
@ExtendWith(MockitoExtension.class)
class FullPrDiffSourceTest {

  private static final ReviewKey LIVE_KEY = new ReviewKey(12345L, "acme/app", 17, "def456", 1);
  private static final GateResult.Proceed PROCEED =
      new GateResult.Proceed(
          LIVE_KEY,
          new PullRequest("open", false, false, "def456", "base000", Instant.EPOCH, "alice", "CONTRIBUTOR"));
  private static final Diff PARTIAL = new Diff(List.of(new DiffFile("big.lock", "", "modified", true)), true);

  @Mock private GitHubClient github;

  @Test
  void theWholePrIsComparedFromItsBaseToTheLiveHeadWithItsGapsKept() {
    when(github.compareFiles(LIVE_KEY.prKey(), "base000", "def456")).thenReturn(PARTIAL);

    ReviewDiff reviewDiff = new FullPrDiffSource(github).diffFor(PROCEED);

    assertThat(reviewDiff.baseSha()).isNull();
    assertThat(reviewDiff.diff()).isSameAs(PARTIAL);
  }

  // The PR's own file list follows every push; only a SHA-pinned read is the live head's code.
  @Test
  void theDiffIsReadByShaNeverByPrNumber() {
    when(github.compareFiles(LIVE_KEY.prKey(), "base000", "def456")).thenReturn(PARTIAL);

    new FullPrDiffSource(github).diffFor(PROCEED);

    verify(github).compareFiles(LIVE_KEY.prKey(), "base000", "def456");
    verifyNoMoreInteractions(github);
  }
}
