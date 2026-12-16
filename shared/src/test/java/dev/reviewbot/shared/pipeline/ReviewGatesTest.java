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
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.config.ReviewAuthors;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.FailureClassifier;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.redis.DedupService;
import dev.reviewbot.shared.redis.DedupService.Verdict;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReviewGatesTest {

  private static final int CAP = 5;
  private static final String EVENT_SHA = "abc123";
  private static final String LIVE_SHA = "def456";
  private static final Instant FIRST_RECEIVED = Instant.parse("2026-07-05T10:00:00Z");
  private static final PrKey PR = new PrKey(12345L, "acme/app", 17);
  private static final ReviewKey EVENT_KEY = new ReviewKey(12345L, "acme/app", 17, EVENT_SHA, 1);
  private static final ReviewKey LIVE_KEY = new ReviewKey(12345L, "acme/app", 17, LIVE_SHA, 1);
  private static final ReviewRequestedEnvelope EVENT =
      new ReviewRequestedEnvelope(
          1,
          "event-1",
          "delivery-1",
          EventType.REVIEW_REQUESTED,
          FIRST_RECEIVED,
          12345L,
          "acme/app",
          17,
          EVENT_SHA,
          false,
          false,
          "alice",
          "CONTRIBUTOR");
  private static final AttemptContext CTX =
      new AttemptContext(
          FIRST_RECEIVED,
          RetryCounters.NONE,
          new RepoConfig(null, RepoConfig.DEFAULTS.minSeverity(), ReviewAuthors.CONTRIBUTORS), RecordSources.ANY);

  @Mock private DedupService dedup;
  @Mock private ReviewRepository reviews;
  @Mock private AuthorGate authors;
  @Mock private InstallationRepository installations;
  @Mock private GitHubClient github;

  private ReviewGates gates;

  // Baseline: every gate passes and the PR is still at the event's SHA; each test changes one thing.
  @BeforeEach
  void everyGatePasses() {
    gates = new ReviewGates(dedup, reviews, authors, installations, github, CAP);
    when(dedup.check(any())).thenReturn(Verdict.PROCEED);
    when(reviews.countInFlight(anyLong())).thenReturn(0L);
    when(authors.isAllowed(any(), anyString(), any(), any())).thenReturn(true);
    when(installations.hasApiKey(anyLong())).thenReturn(true);
    when(github.getPullRequest(PR)).thenReturn(openPr(EVENT_SHA));
  }

  @Test
  void anEventWhosePrIsUnchangedProceedsWithItsOwnSha() {
    GateResult result = gates.pass(EVENT, CTX);

    assertThat(result).isEqualTo(new GateResult.Proceed(EVENT_KEY, openPr(EVENT_SHA)));
  }

  @Test
  void theGatesRunCheapestFirstInSpecOrder() {
    when(github.getPullRequest(PR)).thenReturn(openPr(LIVE_SHA));

    gates.pass(EVENT, CTX);

    InOrder order = inOrder(dedup, reviews, authors, installations, github);
    order.verify(dedup).check(EVENT_KEY);
    order.verify(reviews).countInFlight(12345L);
    order.verify(authors).isAllowed(PR, "alice", "CONTRIBUTOR", ReviewAuthors.CONTRIBUTORS);
    order.verify(installations).hasApiKey(12345L);
    order.verify(github).getPullRequest(PR);
    order.verify(dedup).check(LIVE_KEY);
  }

  @Test
  void anAlreadyReviewedEventShaSkipsBeforeAnyOtherWork() {
    when(dedup.check(EVENT_KEY)).thenReturn(Verdict.ALREADY_REVIEWED);

    GateResult result = gates.pass(EVENT, CTX);

    assertThat(result).isEqualTo(new GateResult.Stop(Outcome.Skip.NO_CLASS));
    verifyNoInteractions(reviews, authors, installations, github);
  }

  @ParameterizedTest
  @ValueSource(longs = {CAP, CAP + 1, 40})
  void atOrOverTheCapTheEventDefersWithoutCallingGitHub(long inFlight) {
    when(reviews.countInFlight(12345L)).thenReturn(inFlight);

    GateResult result = gates.pass(EVENT, CTX);

    assertThat(stopped(result)).isInstanceOfSatisfying(
        Outcome.Defer.class,
        defer -> assertThat(defer.failureClass()).isEqualTo(FailureClass.RATE_LIMIT));
    verifyNoInteractions(authors, installations, github);
  }

  @Test
  void oneUnderTheCapGoesOn() {
    when(reviews.countInFlight(12345L)).thenReturn((long) CAP - 1);

    assertThat(gates.pass(EVENT, CTX)).isInstanceOf(GateResult.Proceed.class);
  }

  @Test
  void anUnauthorizedAuthorIsSkippedWithARowAndNoPrFetch() {
    when(authors.isAllowed(PR, "alice", "CONTRIBUTOR", ReviewAuthors.CONTRIBUTORS)).thenReturn(false);

    GateResult result = gates.pass(EVENT, CTX);

    assertThat(result)
        .isEqualTo(new GateResult.Stop(new Outcome.Skip(FailureClass.AUTHOR_NOT_PERMITTED)));
    verify(reviews).skip(EVENT_KEY, FIRST_RECEIVED, FailureClass.AUTHOR_NOT_PERMITTED);
    verifyNoInteractions(installations, github);
    verify(dedup, never()).markReviewed(any());
  }

  // §3.3: author_login is optional; an older gateway's event or a replayed DLQ entry lacks it.
  private static final ReviewRequestedEnvelope OLDER_SHAPE =
      new ReviewRequestedEnvelope(
          1, "event-1", "delivery-1", EventType.REVIEW_REQUESTED, FIRST_RECEIVED, 12345L,
          "acme/app", 17, EVENT_SHA, false, false, null, null);

  @Test
  void anEventWithoutTheAuthorChecksTheLivePrsAuthorWithOneFetch() {
    when(github.getPullRequest(PR))
        .thenReturn(
            new PullRequest("open", false, false, EVENT_SHA, "base000", FIRST_RECEIVED, "bob", "MEMBER"));

    GateResult result = gates.pass(OLDER_SHAPE, CTX);

    assertThat(result).isInstanceOf(GateResult.Proceed.class);
    InOrder order = inOrder(installations, github, authors);
    order.verify(installations).hasApiKey(12345L);
    order.verify(github).getPullRequest(PR);
    order.verify(authors).isAllowed(PR, "bob", "MEMBER", ReviewAuthors.CONTRIBUTORS);
    verify(github, times(1)).getPullRequest(PR);
  }

  @Test
  void anEventWithoutTheAuthorFromAKeylessInstallationCostsNoGitHubCall() {
    when(installations.hasApiKey(12345L)).thenReturn(false);

    assertThat(stopped(gates.pass(OLDER_SHAPE, CTX))).isInstanceOf(Outcome.Terminal.class);
    verifyNoInteractions(github, authors);
  }

  @Test
  void anEventWithoutTheAuthorWhoseLiveAuthorIsNotPermittedIsSkippedWithARow() {
    when(authors.isAllowed(any(), anyString(), any(), any())).thenReturn(false);

    GateResult result = gates.pass(OLDER_SHAPE, CTX);

    assertThat(result)
        .isEqualTo(new GateResult.Stop(new Outcome.Skip(FailureClass.AUTHOR_NOT_PERMITTED)));
    verify(reviews).skip(EVENT_KEY, FIRST_RECEIVED, FailureClass.AUTHOR_NOT_PERMITTED);
    verify(dedup, never()).markReviewed(any());
  }

  @Test
  void theAuthorCheckGetsTheRepoPolicyFromTheContext() {
    AttemptContext allAuthors =
        new AttemptContext(
            FIRST_RECEIVED,
            RetryCounters.NONE,
            new RepoConfig(null, RepoConfig.DEFAULTS.minSeverity(), ReviewAuthors.ALL), RecordSources.ANY);

    gates.pass(EVENT, allAuthors);

    verify(authors).isAllowed(PR, "alice", "CONTRIBUTOR", ReviewAuthors.ALL);
  }

  // A GitHub blip while checking the author must retry, not read as "not permitted" and drop the PR.
  @Test
  void aFailingAuthorCheckIsThrownNotTurnedIntoASkip() {
    TransientReviewException blip =
        new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "GITHUB 502");
    when(authors.isAllowed(any(), anyString(), any(), any())).thenThrow(blip);

    assertThat(catchThrowable(() -> gates.pass(EVENT, CTX))).isSameAs(blip);
    verify(reviews, never()).skip(any(), any(), any());
    verifyNoInteractions(installations, github);
  }

  @Test
  void aKeylessInstallationIsTerminalWithoutFetchingThePr() {
    when(installations.hasApiKey(12345L)).thenReturn(false);

    GateResult result = gates.pass(EVENT, CTX);

    assertThat(stopped(result)).isInstanceOfSatisfying(
        Outcome.Terminal.class,
        terminal ->
            assertThat(terminal.failureClass()).isEqualTo(FailureClass.MISSING_OR_INVALID_API_KEY));
    verifyNoInteractions(github);
    // The FAILED row is the TERMINAL handler's write (§7.2, C-6), not a gate's.
    verify(reviews, never()).skip(any(), any(), any());
  }

  @ParameterizedTest
  @MethodSource("closedPrs")
  void aClosedOrMergedPrIsSkippedWithARowAndNoMarker(PullRequest closed) {
    when(github.getPullRequest(PR)).thenReturn(closed);

    GateResult result = gates.pass(EVENT, CTX);

    assertThat(result).isEqualTo(new GateResult.Stop(new Outcome.Skip(FailureClass.PR_CLOSED)));
    verify(reviews).skip(EVENT_KEY, FIRST_RECEIVED, FailureClass.PR_CLOSED);
    verify(dedup, never()).markReviewed(any());
  }

  static Stream<PullRequest> closedPrs() {
    return Stream.of(
        new PullRequest("closed", false, false, EVENT_SHA, "base000", FIRST_RECEIVED, "alice", "CONTRIBUTOR"),
        new PullRequest("closed", true, false, EVENT_SHA, "base000", FIRST_RECEIVED, "alice", "CONTRIBUTOR"),
        new PullRequest("closed", false, false, LIVE_SHA, "base000", FIRST_RECEIVED, "alice", "CONTRIBUTOR"));
  }

  @Test
  void aNewerHeadIsReviewedInsteadAndTheOldShaGetsNoMarker() {
    when(github.getPullRequest(PR)).thenReturn(openPr(LIVE_SHA));

    GateResult result = gates.pass(EVENT, CTX);

    assertThat(result).isEqualTo(new GateResult.Proceed(LIVE_KEY, openPr(LIVE_SHA)));
    verify(dedup, never()).markReviewed(any());
    verify(reviews, never()).skip(any(), any(), any());
  }

  @Test
  void aNewerHeadThatWasAlreadyReviewedSkips() {
    when(github.getPullRequest(PR)).thenReturn(openPr(LIVE_SHA));
    when(dedup.check(LIVE_KEY)).thenReturn(Verdict.ALREADY_REVIEWED);

    GateResult result = gates.pass(EVENT, CTX);

    assertThat(result).isEqualTo(new GateResult.Stop(Outcome.Skip.NO_CLASS));
    verify(dedup, never()).markReviewed(any());
  }

  @ParameterizedTest
  @MethodSource("fetchFailures")
  void aFailedPrFetchLeavesClassifiedAndWritesNothing(RuntimeException failure, Outcome expected) {
    when(github.getPullRequest(PR)).thenThrow(failure);

    Throwable thrown = catchThrowable(() -> gates.pass(EVENT, CTX));

    assertThat(thrown).isSameAs(failure);
    assertThat(FailureClassifier.classify(thrown)).usingRecursiveComparison().isEqualTo(expected);
    verify(reviews, never()).skip(any(), any(), any());
    verify(dedup, never()).markReviewed(any());
  }

  static Stream<Arguments> fetchFailures() {
    TerminalReviewException notFound = new TerminalReviewException(FailureClass.PR_NOT_FOUND, "404");
    TerminalReviewException revoked =
        new TerminalReviewException(FailureClass.INSTALLATION_REVOKED, "403");
    Instant notBefore = Instant.parse("2026-07-05T10:10:00Z");
    DeferReviewException throttled =
        new DeferReviewException(FailureClass.PROVIDER_THROTTLE, "429", notBefore, null);
    TransientReviewException down = new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "503");
    DependencyUnavailableException breakerOpen =
        new DependencyUnavailableException(Dependency.GITHUB, new IllegalStateException("open"));
    return Stream.of(
        Arguments.of(notFound, new Outcome.Terminal(FailureClass.PR_NOT_FOUND, notFound)),
        Arguments.of(revoked, new Outcome.Terminal(FailureClass.INSTALLATION_REVOKED, revoked)),
        Arguments.of(
            throttled, new Outcome.Defer(FailureClass.PROVIDER_THROTTLE, notBefore, throttled)),
        Arguments.of(down, new Outcome.Transient(FailureClass.GITHUB_UNAVAILABLE, down)),
        Arguments.of(breakerOpen, new Outcome.BreakerParked(Dependency.GITHUB)));
  }

  @ParameterizedTest
  @MethodSource("storeOutages")
  void aPostgresOrRedisOutageAtAnyStepParksAndWritesNothing(
      String step, Consumer<ReviewGatesTest> breakIt, Dependency down) {
    breakIt.accept(this);

    Throwable thrown = catchThrowable(() -> gates.pass(EVENT, CTX));

    assertThat(thrown).as(step + ": the outage was never hit").isNotNull();
    assertThat(FailureClassifier.classify(thrown)).as(step).isEqualTo(new Outcome.BreakerParked(down));
    verify(dedup, never()).markReviewed(any());
  }

  static Stream<Arguments> storeOutages() {
    return Stream.of(
        Arguments.of("1 dedup", (Consumer<ReviewGatesTest>) t -> t.failDedup(EVENT_KEY, Dependency.POSTGRES), Dependency.POSTGRES),
        Arguments.of("1 dedup", (Consumer<ReviewGatesTest>) t -> t.failDedup(EVENT_KEY, Dependency.REDIS), Dependency.REDIS),
        Arguments.of("2 rate", (Consumer<ReviewGatesTest>) ReviewGatesTest::failRateCount, Dependency.POSTGRES),
        Arguments.of("2.5 skip row", (Consumer<ReviewGatesTest>) ReviewGatesTest::failAuthorSkipRow, Dependency.POSTGRES),
        Arguments.of("2.6 key", (Consumer<ReviewGatesTest>) ReviewGatesTest::failKeyLookup, Dependency.POSTGRES),
        Arguments.of("3 skip row", (Consumer<ReviewGatesTest>) ReviewGatesTest::failClosedSkipRow, Dependency.POSTGRES),
        Arguments.of("4 dedup", (Consumer<ReviewGatesTest>) t -> t.failDedupOnNewerHead(Dependency.POSTGRES), Dependency.POSTGRES));
  }

  @Test
  void aStoreOutageBeforeStepThreeCostsNoGitHubCall() {
    failRateCount();

    Throwable thrown = catchThrowable(() -> gates.pass(EVENT, CTX));

    assertThat(thrown).isInstanceOf(DependencyUnavailableException.class);
    verifyNoInteractions(authors, github);
  }

  // Steps 1–4 run before the step-5 lock, so another instance can move the row between the
  // repository's read and its guarded write; that must retry, not drop or dead-letter the event.
  @Test
  void aSkipRowThatChangedUnderneathIsRetried() {
    when(authors.isAllowed(any(), anyString(), any(), any())).thenReturn(false);
    doThrow(new IllegalStateException("row 7 changed since it was read"))
        .when(reviews)
        .skip(any(), any(), any());

    Throwable thrown = catchThrowable(() -> gates.pass(EVENT, CTX));

    assertThat(FailureClassifier.classify(thrown)).isInstanceOfSatisfying(
        Outcome.Transient.class,
        retry -> assertThat(retry.failureClass()).isEqualTo(FailureClass.UNEXPECTED));
  }

  private void failDedup(ReviewKey key, Dependency dependency) {
    when(dedup.check(key)).thenThrow(outage(dependency));
  }

  private void failRateCount() {
    when(reviews.countInFlight(anyLong())).thenThrow(outage(Dependency.POSTGRES));
  }

  private void failAuthorSkipRow() {
    when(authors.isAllowed(any(), anyString(), any(), any())).thenReturn(false);
    doThrow(outage(Dependency.POSTGRES)).when(reviews).skip(any(), any(), any());
  }

  private void failKeyLookup() {
    when(installations.hasApiKey(anyLong())).thenThrow(outage(Dependency.POSTGRES));
  }

  private void failClosedSkipRow() {
    when(github.getPullRequest(PR))
        .thenReturn(new PullRequest("closed", false, false, EVENT_SHA, "base000", FIRST_RECEIVED, "alice", "CONTRIBUTOR"));
    doThrow(outage(Dependency.POSTGRES)).when(reviews).skip(any(), any(), any());
  }

  private void failDedupOnNewerHead(Dependency dependency) {
    when(github.getPullRequest(PR)).thenReturn(openPr(LIVE_SHA));
    when(dedup.check(LIVE_KEY)).thenThrow(outage(dependency));
  }

  private static DependencyUnavailableException outage(Dependency dependency) {
    return new DependencyUnavailableException(dependency, new IllegalStateException("down"));
  }

  private static Outcome stopped(GateResult result) {
    assertThat(result).isInstanceOf(GateResult.Stop.class);
    return ((GateResult.Stop) result).outcome();
  }

  private static PullRequest openPr(String headSha) {
    return new PullRequest("open", false, false, headSha, "base000", FIRST_RECEIVED, "alice", "CONTRIBUTOR");
  }
}
