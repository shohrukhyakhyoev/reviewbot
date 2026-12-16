package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.redisson.client.RedisConnectionException;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.FailureClassifier;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.redis.LockAttempt;
import dev.reviewbot.shared.redis.LockAttemptFixtures;
import dev.reviewbot.shared.redis.ReviewLockService;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LockedReviewTest {

  private static final Instant FIRST_RECEIVED = Instant.parse("2026-07-05T10:00:00Z");
  private static final ReviewKey LIVE_KEY = new ReviewKey(12345L, "acme/app", 17, "def456", 1);
  private static final GateResult.Proceed PROCEED =
      new GateResult.Proceed(
          LIVE_KEY,
          new PullRequest("open", false, false, "def456", "base000", FIRST_RECEIVED, "alice", "CONTRIBUTOR"));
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
          "abc123",
          false,
          false,
          "alice",
          "CONTRIBUTOR");
  private static final AttemptContext CTX =
      new AttemptContext(FIRST_RECEIVED, RetryCounters.NONE, RepoConfig.DEFAULTS, RecordSources.ANY);
  private static final ClaimResult.Claimed CLAIMED = new ClaimResult.Claimed(42L, 1, 0, null, null);

  @Mock private ReviewLockService locks;
  @Mock private ClaimStep claims;
  @Mock private AfterClaim afterClaim;
  @Mock private OutcomeActions actions;

  private final LockAttempt.Acquired acquired = LockAttemptFixtures.acquired();
  private LockedReview review;

  @BeforeEach
  void setUp() {
    review = new LockedReview(locks, claims, afterClaim, actions);
    when(locks.tryAcquire(LIVE_KEY.prKey())).thenReturn(acquired);
    when(claims.claim(LIVE_KEY, EVENT, CTX)).thenReturn(new ClaimDecision.Continue(CLAIMED));
    when(afterClaim.run(PROCEED, CLAIMED, CTX)).thenReturn(new Outcome.Success());
  }

  @Test
  void aHeldLockDefersActsAsUnclaimedAndNeverClaims() {
    when(locks.tryAcquire(LIVE_KEY.prKey())).thenReturn(new LockAttempt.Held());

    Outcome outcome = review.run(PROCEED, EVENT, CTX).outcome();

    assertThat(outcome)
        .isInstanceOfSatisfying(
            Outcome.Defer.class, d -> assertThat(d.failureClass()).isEqualTo(FailureClass.LOCK_HELD));
    verify(actions).onUnclaimed(outcome, LIVE_KEY, EVENT, CTX);
    verify(actions, never()).onClaimed(any(), any(), any(), any());
    verifyNoInteractions(claims, afterClaim);
    verify(locks, never()).release(any());
  }

  @Test
  void redisDownParksOnRedisActsAsUnclaimedAndNeverClaims() {
    when(locks.tryAcquire(LIVE_KEY.prKey()))
        .thenReturn(new LockAttempt.RedisDown(new RedisConnectionException("refused")));

    Outcome outcome = review.run(PROCEED, EVENT, CTX).outcome();

    assertThat(outcome).isEqualTo(new Outcome.BreakerParked(Dependency.REDIS));
    verify(actions).onUnclaimed(outcome, LIVE_KEY, EVENT, CTX);
    verifyNoInteractions(claims, afterClaim);
    verify(locks, never()).release(any());
  }

  @Test
  void anAcquiredLockClaimsTheLiveKeyAndReturnsTheLaterStepsOutcome() {
    Outcome outcome = review.run(PROCEED, EVENT, CTX).outcome();

    assertThat(outcome).isEqualTo(new Outcome.Success());
    verify(claims).claim(LIVE_KEY, EVENT, CTX);
    verify(afterClaim).run(PROCEED, CLAIMED, CTX);
  }

  // §7.2: row → produce → unlock. The actions are the row and the produce, so they come first.
  @Test
  void onSuccessTheOwnRowIsActedOnOnceAndOnlyThenTheLockIsReleased() {
    review.run(PROCEED, EVENT, CTX);

    InOrder order = inOrder(locks, claims, afterClaim, actions);
    order.verify(locks).tryAcquire(LIVE_KEY.prKey());
    order.verify(claims).claim(LIVE_KEY, EVENT, CTX);
    order.verify(afterClaim).run(PROCEED, CLAIMED, CTX);
    order.verify(actions).onClaimed(new Outcome.Success(), CLAIMED, EVENT, CTX);
    order.verify(locks).release(acquired);
    verify(actions, times(1)).onClaimed(any(), any(), any(), any());
    verify(actions, never()).onUnclaimed(any(), any(), any(), any());
    verify(locks, times(1)).release(any());
  }

  @Test
  void aDeferFromTheLaterStepsParksTheOwnRowBeforeTheRelease() {
    Outcome throttled = PipelineOutcomes.lockHeld();
    when(afterClaim.run(PROCEED, CLAIMED, CTX)).thenReturn(throttled);

    Outcome outcome = review.run(PROCEED, EVENT, CTX).outcome();

    assertThat(outcome).isSameAs(throttled);
    InOrder order = inOrder(actions, locks);
    order.verify(actions).onClaimed(throttled, CLAIMED, EVENT, CTX);
    order.verify(locks).release(acquired);
  }

  @Test
  void aClaimStopIsActedOnAsUnclaimedBeforeTheRelease() {
    Outcome raceLost = PipelineOutcomes.raceLost();
    when(claims.claim(LIVE_KEY, EVENT, CTX)).thenReturn(new ClaimDecision.Stop(raceLost));

    Outcome outcome = review.run(PROCEED, EVENT, CTX).outcome();

    assertThat(outcome).isSameAs(raceLost);
    InOrder order = inOrder(actions, locks);
    order.verify(actions).onUnclaimed(raceLost, LIVE_KEY, EVENT, CTX);
    order.verify(locks).release(acquired);
    verify(actions, never()).onClaimed(any(), any(), any(), any());
    verifyNoInteractions(afterClaim);
    verify(locks, times(1)).release(any());
  }

  @Test
  void aPostgresOutageMidClaimParksActsAsUnclaimedAndReleases() {
    DependencyUnavailableException outage =
        new DependencyUnavailableException(Dependency.POSTGRES, new RuntimeException("refused"));
    when(claims.claim(LIVE_KEY, EVENT, CTX)).thenThrow(outage);

    Outcome outcome = review.run(PROCEED, EVENT, CTX).outcome();

    assertThat(outcome).isEqualTo(new Outcome.BreakerParked(Dependency.POSTGRES));
    InOrder order = inOrder(actions, locks);
    order.verify(actions).onUnclaimed(outcome, LIVE_KEY, EVENT, CTX);
    order.verify(locks).release(acquired);
    verify(actions, never()).onClaimed(any(), any(), any(), any());
    verifyNoInteractions(afterClaim);
    verify(locks, times(1)).release(any());
  }

  @Test
  void aFailureInTheLaterStepsIsClassifiedAndActedOnAsClaimedBeforeTheRelease() {
    IllegalStateException failure = new IllegalStateException("step 10 blew up");
    when(afterClaim.run(PROCEED, CLAIMED, CTX)).thenThrow(failure);

    Outcome outcome = review.run(PROCEED, EVENT, CTX).outcome();

    assertThat(outcome).isEqualTo(FailureClassifier.classify(failure));
    InOrder order = inOrder(actions, locks);
    order.verify(actions).onClaimed(outcome, CLAIMED, EVENT, CTX);
    order.verify(locks).release(acquired);
    verify(actions, never()).onUnclaimed(any(), any(), any(), any());
    verify(locks, times(1)).release(any());
  }

  @Test
  void anExhaustedPoisonClaimFailsTheOwnRowBeforeTheRelease() {
    ClaimResult.Claimed poisoned = new ClaimResult.Claimed(42L, 6, 0, null, null);
    Outcome poison = PipelineOutcomes.exhaustedPoison();
    when(claims.claim(LIVE_KEY, EVENT, CTX))
        .thenReturn(new ClaimDecision.StopOnOwnRow(poison, poisoned));

    Outcome outcome = review.run(PROCEED, EVENT, CTX).outcome();

    assertThat(outcome).isSameAs(poison);
    InOrder order = inOrder(actions, locks);
    order.verify(actions).onClaimed(poison, poisoned, EVENT, CTX);
    order.verify(locks).release(acquired);
    verify(actions, never()).onUnclaimed(any(), any(), any(), any());
    verifyNoInteractions(afterClaim);
  }

  @Test
  void aFailingUnclaimedActionUnderTheLockReachesTheCallerActsOnceAndStillReleases() {
    when(claims.claim(LIVE_KEY, EVENT, CTX))
        .thenReturn(new ClaimDecision.Stop(PipelineOutcomes.raceLost()));
    IllegalStateException produceFailed = new IllegalStateException("retry produce failed");
    doThrow(produceFailed).when(actions).onUnclaimed(any(), any(), any(), any());

    Throwable thrown = catchThrowable(() -> review.run(PROCEED, EVENT, CTX));

    assertThat(thrown).isSameAs(produceFailed);
    verify(actions, times(1)).onUnclaimed(any(), any(), any(), any());
    verify(actions, never()).onClaimed(any(), any(), any(), any());
    verify(locks, times(1)).release(acquired);
  }

  @Test
  void aFailingUnclaimedActionWithoutTheLockReachesTheCallerAndReleasesNothing() {
    when(locks.tryAcquire(LIVE_KEY.prKey())).thenReturn(new LockAttempt.Held());
    IllegalStateException produceFailed = new IllegalStateException("retry produce failed");
    doThrow(produceFailed).when(actions).onUnclaimed(any(), any(), any(), any());

    Throwable thrown = catchThrowable(() -> review.run(PROCEED, EVENT, CTX));

    assertThat(thrown).isSameAs(produceFailed);
    verify(locks, never()).release(any());
  }

  // I9: a failed produce must reach the caller, never be swallowed or acted on a second time.
  @Test
  void aFailingActionReachesTheCallerUnchangedActsOnceAndStillReleases() {
    IllegalStateException produceFailed = new IllegalStateException("retry produce failed");
    doThrow(produceFailed).when(actions).onClaimed(any(), any(), any(), any());

    Throwable thrown = catchThrowable(() -> review.run(PROCEED, EVENT, CTX));

    assertThat(thrown).isSameAs(produceFailed);
    verify(actions, times(1)).onClaimed(any(), any(), any(), any());
    verify(actions, never()).onUnclaimed(any(), any(), any(), any());
    verify(locks, times(1)).release(acquired);
  }

  // An Error is not an Exception: only a finally releases on it. The engine's catch-all routes it.
  @Test
  void anErrorAfterAcquisitionStillReleasesAndIsNotActedOnHere() {
    StackOverflowError error = new StackOverflowError();
    when(afterClaim.run(PROCEED, CLAIMED, CTX)).thenThrow(error);

    Throwable thrown = catchThrowable(() -> review.run(PROCEED, EVENT, CTX));

    assertThat(thrown).isSameAs(error);
    verifyNoInteractions(actions);
    verify(locks, times(1)).release(acquired);
  }

  @Test
  void theHeaderSeededCountersReachTheClaimTheLaterStepsAndTheActionsUnchanged() {
    AttemptContext retried =
        new AttemptContext(
            FIRST_RECEIVED, new RetryCounters(3, 1, FIRST_RECEIVED), RepoConfig.DEFAULTS, RecordSources.ANY);
    when(claims.claim(LIVE_KEY, EVENT, retried)).thenReturn(new ClaimDecision.Continue(CLAIMED));
    when(afterClaim.run(PROCEED, CLAIMED, retried)).thenReturn(new Outcome.Success());

    review.run(PROCEED, EVENT, retried);

    verify(claims).claim(LIVE_KEY, EVENT, retried);
    verify(afterClaim).run(PROCEED, CLAIMED, retried);
    verify(actions).onClaimed(new Outcome.Success(), CLAIMED, EVENT, retried);
  }
}
