package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.redis.DedupService;
import dev.reviewbot.shared.reviews.ClaimRequest;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ClaimStepTest {

  private static final String EVENT_SHA = "abc123";
  private static final String LIVE_SHA = "def456";
  private static final ReviewKey EVENT_KEY = new ReviewKey(12345L, "acme/app", 17, EVENT_SHA, 1);
  private static final ReviewKey LIVE_KEY = new ReviewKey(12345L, "acme/app", 17, LIVE_SHA, 1);
  // Deliberately different instants: the claim must stamp the header's first receipt, not occurred_at.
  private static final Instant OCCURRED_AT = Instant.parse("2026-07-05T09:59:00Z");
  private static final Instant FIRST_RECEIVED = Instant.parse("2026-07-05T10:00:00Z");
  private static final AttemptContext CTX =
      new AttemptContext(FIRST_RECEIVED, RetryCounters.NONE, RepoConfig.DEFAULTS, RecordSources.ANY);
  private static final ClaimResult.Claimed CLAIMED = new ClaimResult.Claimed(42L, 1, 0, null, null);

  @Mock private ReviewRepository reviews;
  @Mock private DedupService dedup;

  private ClaimStep step;

  @BeforeEach
  void setUp() {
    step = new ClaimStep(reviews, dedup);
    when(reviews.claim(any())).thenReturn(CLAIMED);
    // As the real repository does (E5-0): v1 has no force claims.
    when(reviews.claim(argThat(request -> request != null && request.force())))
        .thenThrow(new UnsupportedOperationException("/rereview force claims are v1.5"));
  }

  @Test
  void aClaimedRowContinuesWithThatRow() {
    ClaimDecision decision = step.claim(LIVE_KEY, event(false, false), CTX);

    assertThat(decision).isEqualTo(new ClaimDecision.Continue(CLAIMED));
    verifyNoInteractions(dedup);
  }

  @Test
  void theRequestClaimsTheLiveShaStampedWithTheHeadersFirstReceipt() {
    step.claim(LIVE_KEY, event(false, false), CTX);

    assertThat(sentRequest())
        .isEqualTo(new ClaimRequest(LIVE_KEY, FIRST_RECEIVED, false, false));
  }

  @Test
  void aDlqReplayReachesTheClaimAsAReplay() {
    step.claim(LIVE_KEY, event(false, true), CTX);

    assertThat(sentRequest().replay()).isTrue();
  }

  @Test
  void aSucceededRaceWritesTheMarkerForTheLiveShaThenSkips() {
    when(reviews.claim(any())).thenReturn(new ClaimResult.AlreadySucceeded());

    ClaimDecision decision = step.claim(LIVE_KEY, event(false, false), CTX);

    assertThat(decision).isEqualTo(new ClaimDecision.Stop(Outcome.Skip.NO_CLASS));
    verify(dedup).markReviewed(LIVE_KEY);
    verify(dedup, never()).markReviewed(EVENT_KEY);
  }

  @Test
  void aDeadLetteredDuplicateSkipsWithoutWritingAnything() {
    when(reviews.claim(any())).thenReturn(new ClaimResult.AlreadyFailed());

    ClaimDecision decision = step.claim(LIVE_KEY, event(false, false), CTX);

    assertThat(decision).isEqualTo(new ClaimDecision.Stop(Outcome.Skip.NO_CLASS));
    verifyNoInteractions(dedup);
  }

  @Test
  void aLostRaceDefersAsLockHeld() {
    when(reviews.claim(any())).thenReturn(new ClaimResult.RaceLost());

    ClaimDecision decision = step.claim(LIVE_KEY, event(false, false), CTX);

    assertThat(stopOutcome(decision))
        .isInstanceOfSatisfying(
            Outcome.Defer.class, d -> assertThat(d.failureClass()).isEqualTo(FailureClass.LOCK_HELD));
  }

  @Test
  void anExhaustedPoisonEventIsTerminal() {
    when(reviews.claim(any())).thenReturn(new ClaimResult.ExhaustedPoison(CLAIMED));

    ClaimDecision decision = step.claim(LIVE_KEY, event(false, false), CTX);

    assertThat(decision)
        .isInstanceOfSatisfying(
            ClaimDecision.StopOnOwnRow.class,
            stop -> {
              assertThat(stop.row()).isSameAs(CLAIMED);
              assertThat(stop.outcome())
                  .isInstanceOfSatisfying(
                      Outcome.Terminal.class,
                      t -> assertThat(t.failureClass()).isEqualTo(FailureClass.EXHAUSTED_POISON));
            });
  }

  static Stream<ClaimResult> answersThatAreNotARace() {
    return Stream.of(
        CLAIMED,
        new ClaimResult.AlreadyFailed(),
        new ClaimResult.RaceLost(),
        new ClaimResult.ExhaustedPoison(CLAIMED));
  }

  // P1-1: a marker means reviewed-and-posted; written anywhere else it suppresses a real review.
  @ParameterizedTest
  @MethodSource("answersThatAreNotARace")
  void onlyTheSucceededRaceWritesAMarker(ClaimResult answer) {
    when(reviews.claim(any())).thenReturn(answer);

    step.claim(LIVE_KEY, event(false, false), CTX);

    verifyNoInteractions(dedup);
  }

  @Test
  void forceIsRejectedTerminallyBeforeTheClaim() {
    Throwable thrown = catchThrowable(() -> step.claim(LIVE_KEY, event(true, false), CTX));

    assertThat(thrown).as("a force event must not reach the repository").isNull();
    verifyNoInteractions(reviews, dedup);
  }

  @Test
  void forceEndsAsTerminalUnclassified() {
    ClaimDecision decision = step.claim(LIVE_KEY, event(true, false), CTX);

    assertThat(stopOutcome(decision))
        .isInstanceOfSatisfying(
            Outcome.Terminal.class,
            t -> assertThat(t.failureClass()).isEqualTo(FailureClass.UNCLASSIFIED));
  }

  @Test
  void aPostgresOutageInTheClaimReachesTheCallerUnchanged() {
    DependencyUnavailableException outage =
        new DependencyUnavailableException(Dependency.POSTGRES, new RuntimeException("refused"));
    when(reviews.claim(any())).thenThrow(outage);

    Throwable thrown = catchThrowable(() -> step.claim(LIVE_KEY, event(false, false), CTX));

    assertThat(thrown).isSameAs(outage);
    verifyNoInteractions(dedup);
  }

  private ClaimRequest sentRequest() {
    ArgumentCaptor<ClaimRequest> request = ArgumentCaptor.forClass(ClaimRequest.class);
    verify(reviews).claim(request.capture());
    return request.getValue();
  }

  private static Outcome stopOutcome(ClaimDecision decision) {
    assertThat(decision).isInstanceOf(ClaimDecision.Stop.class);
    return ((ClaimDecision.Stop) decision).outcome();
  }

  private static ReviewRequestedEnvelope event(boolean force, boolean replay) {
    return new ReviewRequestedEnvelope(
        1,
        "event-1",
        "delivery-1",
        EventType.REVIEW_REQUESTED,
        OCCURRED_AT,
        12345L,
        "acme/app",
        17,
        EVENT_SHA,
        force,
        replay,
        "alice",
        "CONTRIBUTOR");
  }
}
