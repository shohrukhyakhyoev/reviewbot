package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.marker.MarkerSearch;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BlindPostTest {

  private static final ReviewKey KEY = new ReviewKey(12345L, "acme/app", 17, "def456", 2);
  private static final PrKey PR = KEY.prKey();
  private static final GateResult.Proceed PROCEED =
      new GateResult.Proceed(
          KEY, new PullRequest("open", false, false, "def456", "base000", Instant.EPOCH, "alice", null));
  private static final ClaimResult.Claimed CLAIM = new ClaimResult.Claimed(42L, 1, 0, null, null);
  // A retry after an attempt that may have posted: the row carries the 12a stamp.
  private static final ClaimResult.Claimed STAMPED =
      new ClaimResult.Claimed(42L, 2, 0, null, Instant.parse("2026-12-08T10:02:00Z"));
  private static final FilteredReview REVIEW = new FilteredReview(List.of(), true);
  private static final String BODY = "**reviewbot** reviewed `def456`: no significant issues.";
  // Not SUCCESS on purpose: post must return whatever finalize decided.
  private static final Outcome FINALIZED = new Outcome.Skip(FailureClass.PR_CLOSED);

  @Mock private ReviewBody bodies;
  @Mock private ReviewRepository reviews;
  @Mock private GitHubClient github;
  @Mock private MarkerSearch search;
  @Mock private FinalizeStep finalize;

  @Test
  void rendersThenStampsThenPostsThenFinalizesWithGitHubsId() {
    givenBody();
    when(github.createReview(PR, BODY)).thenReturn(991L);
    when(finalize.finish(PROCEED, CLAIM, 991L)).thenReturn(FINALIZED);

    Outcome outcome = post().post(PROCEED, CLAIM, REVIEW);

    assertThat(outcome).isSameAs(FINALIZED);
    InOrder order = inOrder(bodies, reviews, github, finalize);
    order.verify(bodies).render(KEY, REVIEW);
    order.verify(reviews).stampPostAttempt(42L);
    order.verify(github).createReview(PR, BODY);
    order.verify(finalize).finish(PROCEED, CLAIM, 991L);
    verifyNoInteractions(search);
  }

  @Test
  void aStampThatCannotBeWrittenMeansNoPost() {
    givenBody();
    DependencyUnavailableException down = new DependencyUnavailableException(Dependency.POSTGRES, null);
    doThrow(down).when(reviews).stampPostAttempt(42L);

    assertThat(catchThrowable(() -> post().post(PROCEED, CLAIM, REVIEW))).isSameAs(down);
    verifyNoInteractions(github, finalize);
  }

  @Test
  void aBodyThatCannotBeRenderedStampsNothingAndPostsNothing() {
    IllegalArgumentException bad = new IllegalArgumentException("headSha must be lowercase hex");
    when(bodies.render(KEY, REVIEW)).thenThrow(bad);

    assertThat(catchThrowable(() -> post().post(PROCEED, CLAIM, REVIEW))).isSameAs(bad);
    verifyNoInteractions(reviews, github, finalize);
  }

  @Test
  void anAnswerLostAfterTheSendGoesUpUnchangedWithTheStampKept() {
    givenBody();
    TransientReviewException lost = new TransientReviewException(FailureClass.AMBIGUOUS_POST, "GitHub POST sent, answer lost");
    when(github.createReview(PR, BODY)).thenThrow(lost);

    assertThat(catchThrowable(() -> post().post(PROCEED, CLAIM, REVIEW))).isSameAs(lost);
    verify(reviews).stampPostAttempt(42L);
    verify(reviews, never()).finalizeSucceeded(anyLong(), anyLong());
    verifyNoInteractions(finalize);
  }

  @Test
  void aThrottledPostGoesUpUnchangedAndIsNotFinalized() {
    givenBody();
    DeferReviewException throttled =
        new DeferReviewException(FailureClass.PROVIDER_THROTTLE, "GITHUB 429", null, null);
    when(github.createReview(PR, BODY)).thenThrow(throttled);

    assertThat(catchThrowable(() -> post().post(PROCEED, CLAIM, REVIEW))).isSameAs(throttled);
    verifyNoInteractions(finalize);
  }

  @Test
  void anOpenBreakerOnThePostGoesUpUnchangedAndIsNotFinalized() {
    givenBody();
    DependencyUnavailableException open = new DependencyUnavailableException(Dependency.GITHUB, null);
    when(github.createReview(any(), anyString())).thenThrow(open);

    assertThat(catchThrowable(() -> post().post(PROCEED, CLAIM, REVIEW))).isSameAs(open);
    verifyNoInteractions(finalize);
  }

  @Test
  void aFinalizeFailureGoesUpUnchanged() {
    givenBody();
    when(github.createReview(PR, BODY)).thenReturn(991L);
    DependencyUnavailableException down = new DependencyUnavailableException(Dependency.POSTGRES, null);
    when(finalize.finish(PROCEED, CLAIM, 991L)).thenThrow(down);

    assertThat(catchThrowable(() -> post().post(PROCEED, CLAIM, REVIEW))).isSameAs(down);
  }

  @Test
  void aStampedRetryWhoseReviewIsOnGitHubAdoptsItsIdAndPostsNothing() {
    givenBody();
    when(search.find(KEY)).thenReturn(OptionalLong.of(9001L));
    when(finalize.finish(PROCEED, STAMPED, 9001L)).thenReturn(FINALIZED);

    Outcome outcome = post().post(PROCEED, STAMPED, REVIEW);

    assertThat(outcome).isSameAs(FINALIZED);
    verify(github, never()).createReview(any(), anyString());
    verify(reviews, never()).stampPostAttempt(anyLong());
    verify(bodies, never()).render(any(), any());
  }

  @Test
  void aStampedRetryWithNothingOnGitHubLooksFirstThenStampsAndPosts() {
    givenBody();
    when(search.find(KEY)).thenReturn(OptionalLong.empty());
    when(github.createReview(PR, BODY)).thenReturn(992L);
    when(finalize.finish(PROCEED, STAMPED, 992L)).thenReturn(FINALIZED);

    Outcome outcome = post().post(PROCEED, STAMPED, REVIEW);

    assertThat(outcome).isSameAs(FINALIZED);
    InOrder order = inOrder(search, reviews, github, finalize);
    order.verify(search).find(KEY);
    order.verify(reviews).stampPostAttempt(42L);
    order.verify(github).createReview(PR, BODY);
    order.verify(finalize).finish(PROCEED, STAMPED, 992L);
    verify(search, times(1)).find(KEY);
  }

  @Test
  void aFirstAttemptNeverLooks() {
    givenBody();
    when(github.createReview(PR, BODY)).thenReturn(991L);

    post().post(PROCEED, CLAIM, REVIEW);

    verifyNoInteractions(search);
  }

  // A failed look says nothing about GitHub: posting anyway could double-post, so it goes up as is.
  @ParameterizedTest
  @MethodSource("failedLooks")
  void aLookThatFailsGoesUpUnchangedAndNothingIsStampedOrPosted(RuntimeException failure) {
    givenBody();
    when(search.find(KEY)).thenThrow(failure);

    assertThat(catchThrowable(() -> post().post(PROCEED, STAMPED, REVIEW))).isSameAs(failure);
    verify(reviews, never()).stampPostAttempt(anyLong());
    verify(github, never()).createReview(any(), anyString());
    verifyNoInteractions(finalize);
  }

  static Stream<RuntimeException> failedLooks() {
    return Stream.of(
        new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "GITHUB 502"),
        new DeferReviewException(FailureClass.PROVIDER_THROTTLE, "GITHUB 429", null, null),
        new DependencyUnavailableException(Dependency.GITHUB, null));
  }

  // The next retry still has the stamp, so it looks again and adopts the same review.
  @Test
  void aFinalizeFailureAfterAdoptionGoesUpUnchangedAndPostsNothing() {
    givenBody();
    when(search.find(KEY)).thenReturn(OptionalLong.of(9001L));
    DependencyUnavailableException down = new DependencyUnavailableException(Dependency.POSTGRES, null);
    when(finalize.finish(PROCEED, STAMPED, 9001L)).thenThrow(down);

    assertThat(catchThrowable(() -> post().post(PROCEED, STAMPED, REVIEW))).isSameAs(down);
    verify(github, never()).createReview(any(), anyString());
    verify(reviews, never()).stampPostAttempt(anyLong());
    verify(bodies, never()).render(any(), any());
  }

  private void givenBody() {
    when(bodies.render(KEY, REVIEW)).thenReturn(BODY);
  }

  private BlindPost post() {
    return new BlindPost(bodies, reviews, github, search, finalize);
  }
}
