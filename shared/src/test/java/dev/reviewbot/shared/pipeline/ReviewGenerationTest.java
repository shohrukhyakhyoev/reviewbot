package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.config.ReviewAuthors;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.review.Diff;
import dev.reviewbot.shared.review.DiffFile;
import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.Review;
import dev.reviewbot.shared.review.ReviewContext;
import dev.reviewbot.shared.review.ReviewGenerator;
import dev.reviewbot.shared.review.ReviewGeneratorFactory;
import dev.reviewbot.shared.review.Severity;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReviewGenerationTest {

  private static final long INSTALLATION = 12345L;
  private static final ReviewKey LIVE_KEY = new ReviewKey(INSTALLATION, "acme/app", 17, "def456", 2);
  private static final GateResult.Proceed PROCEED =
      new GateResult.Proceed(
          LIVE_KEY, new PullRequest("open", false, false, "def456", "base000", Instant.EPOCH, "alice", "CONTRIBUTOR"));
  private static final ClaimResult.Claimed CLAIM = new ClaimResult.Claimed(42L, 1, 0, null, null);
  private static final Diff DIFF = new Diff(List.of(new DiffFile("src/Pay.java", "+x", "modified")));

  private static final Finding NIT = finding(Severity.NIT);
  private static final Finding MINOR = finding(Severity.MINOR);
  private static final Finding MAJOR = finding(Severity.MAJOR);
  private static final Finding CRITICAL = finding(Severity.CRITICAL);

  // Not SUCCESS on purpose: run must return whatever post decided, not an outcome of its own.
  private static final Outcome POSTS_OUTCOME =
      new Outcome.Transient(FailureClass.AMBIGUOUS_POST, new RuntimeException("post timed out"));

  @Mock private ReviewGeneratorFactory generators;
  @Mock private ReviewGenerator generator;
  @Mock private DiffSource diffs;
  @Mock private PostStep post;

  @Test
  void theDiffIsFetchedThenReviewedThenPostedAndPostsOutcomeComesBack() {
    given(ReviewDiff.wholePr(DIFF), null, MAJOR);

    Outcome outcome = generation().run(PROCEED, CLAIM, ctx(null, Severity.NIT));

    assertThat(outcome).isSameAs(POSTS_OUTCOME);
    InOrder order = inOrder(diffs, generator, post);
    order.verify(diffs).diffFor(PROCEED);
    order.verify(generator).generate(any(), any(), any());
    order.verify(post).post(any(), any(), any());
  }

  // E9-3 will hand back a base; the context must take it from the diff, not assume a first review.
  @Test
  void generateGetsTheLiveHeadTheDiffsBaseAndTheRound() {
    given(new ReviewDiff("abc111", DIFF), null, MAJOR);

    generation().run(PROCEED, CLAIM, ctx(null, Severity.NIT));

    verify(generator)
        .generate(DIFF, new ReviewContext(LIVE_KEY.prKey(), "abc111", "def456", 2), new ModelRef("claude-sonnet-4-6"));
  }

  @Test
  void theRepoOverrideDecidesTheModelForThisInstallation() {
    given(ReviewDiff.wholePr(DIFF), "claude-haiku-4-5", MAJOR);

    generation().run(PROCEED, CLAIM, ctx("claude-haiku-4-5", Severity.NIT));

    verify(generators).modelFor(INSTALLATION, "claude-haiku-4-5");
    verify(generator).generate(any(), any(), eq(new ModelRef("claude-haiku-4-5")));
  }

  static Stream<Arguments> minimums() {
    return Stream.of(
        Arguments.of(Severity.NIT, List.of(MINOR, CRITICAL, NIT, MAJOR)),
        Arguments.of(Severity.MINOR, List.of(MINOR, CRITICAL, MAJOR)),
        Arguments.of(Severity.MAJOR, List.of(CRITICAL, MAJOR)),
        Arguments.of(Severity.CRITICAL, List.of(CRITICAL)));
  }

  @ParameterizedTest
  @MethodSource("minimums")
  void findingsBelowTheMinimumAreDroppedAndOnesAtItAreKept(Severity min, List<Finding> kept) {
    given(ReviewDiff.wholePr(DIFF), null, MINOR, CRITICAL, NIT, MAJOR);

    generation().run(PROCEED, CLAIM, ctx(null, min));

    assertThat(posted().findings()).containsExactlyElementsOf(kept);
  }

  @Test
  void nothingLeftAfterTheFilterStillPosts() {
    given(ReviewDiff.wholePr(DIFF), null, NIT, MINOR);

    Outcome outcome = generation().run(PROCEED, CLAIM, ctx(null, Severity.MAJOR));

    assertThat(posted()).isEqualTo(new FilteredReview(List.of(), true));
    assertThat(outcome).isSameAs(POSTS_OUTCOME);
  }

  @Test
  void aPartialDiffIsPostedAsIncomplete() {
    given(ReviewDiff.wholePr(new Diff(DIFF.files(), true)), null, MAJOR);

    generation().run(PROCEED, CLAIM, ctx(null, Severity.NIT));

    assertThat(posted().diffComplete()).isFalse();
  }

  @Test
  void aDatabaseOutageWhilePickingTheModelStopsBeforeAnythingElse() {
    given(ReviewDiff.wholePr(DIFF), null, MAJOR);
    DependencyUnavailableException outage =
        new DependencyUnavailableException(Dependency.POSTGRES, new RuntimeException("connection refused"));
    when(generators.modelFor(INSTALLATION, null)).thenThrow(outage);

    assertThatThrownBy(() -> generation().run(PROCEED, CLAIM, ctx(null, Severity.NIT))).isSameAs(outage);
    verifyNoInteractions(diffs, generator, post);
  }

  @Test
  void aGitHubOutageWhileFetchingTheDiffStopsBeforeTheModel() {
    given(ReviewDiff.wholePr(DIFF), null, MAJOR);
    TransientReviewException outage = new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "503");
    when(diffs.diffFor(PROCEED)).thenThrow(outage);

    assertThatThrownBy(() -> generation().run(PROCEED, CLAIM, ctx(null, Severity.NIT))).isSameAs(outage);
    verifyNoInteractions(generator, post);
  }

  @Test
  void aRefusedDiffReachesTheCallerAndNothingIsPosted() {
    given(ReviewDiff.wholePr(DIFF), null, MAJOR);
    TerminalReviewException tooLarge =
        new TerminalReviewException(FailureClass.DIFF_TOO_LARGE, "estimated 600000 tokens");
    when(generator.generate(any(), any(), any())).thenThrow(tooLarge);

    assertThatThrownBy(() -> generation().run(PROCEED, CLAIM, ctx(null, Severity.NIT))).isSameAs(tooLarge);
    verifyNoInteractions(post);
  }

  private ReviewGeneration generation() {
    return new ReviewGeneration(generators, diffs, post);
  }

  /** The factory resolves like the real one: the override if any, else the installation's default. */
  private void given(ReviewDiff reviewDiff, String override, Finding... modelFindings) {
    ModelRef model = new ModelRef(override == null ? "claude-sonnet-4-6" : override);
    when(generators.modelFor(INSTALLATION, override)).thenReturn(model);
    when(generators.generatorFor(INSTALLATION)).thenReturn(generator);
    when(diffs.diffFor(PROCEED)).thenReturn(reviewDiff);
    when(generator.generate(eq(reviewDiff.diff()), any(), eq(model))).thenReturn(new Review(List.of(modelFindings)));
    when(post.post(eq(PROCEED), eq(CLAIM), any())).thenReturn(POSTS_OUTCOME);
  }

  private FilteredReview posted() {
    ArgumentCaptor<FilteredReview> review = ArgumentCaptor.forClass(FilteredReview.class);
    verify(post).post(eq(PROCEED), eq(CLAIM), review.capture());
    return review.getValue();
  }

  private static AttemptContext ctx(String modelOverride, Severity min) {
    return new AttemptContext(
        Instant.EPOCH, RetryCounters.NONE, new RepoConfig(modelOverride, min, ReviewAuthors.WRITE), RecordSources.ANY);
  }

  private static Finding finding(Severity severity) {
    return new Finding("src/Pay.java", severity + " problem", severity, "fix it");
  }
}
