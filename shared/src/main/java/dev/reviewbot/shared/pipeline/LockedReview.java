package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.FailureClassifier;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.redis.LockAttempt;
import dev.reviewbot.shared.redis.ReviewLockService;
import dev.reviewbot.shared.reviews.ClaimResult;

/**
 * §7.1 steps 5–13 for a PR that passed the gates, all inside the cross-instance PR lock (I2),
 * including the §7.2 actions on the outcome.
 */
public final class LockedReview {

  private final ReviewLockService locks;
  private final ClaimStep claims;
  private final AfterClaim afterClaim;
  private final OutcomeActions actions;

  public LockedReview(
      ReviewLockService locks, ClaimStep claims, AfterClaim afterClaim, OutcomeActions actions) {
    this.locks = locks;
    this.claims = claims;
    this.afterClaim = afterClaim;
    this.actions = actions;
  }

  public HandledOutcome run(
      GateResult.Proceed proceed, ReviewRequestedEnvelope event, AttemptContext ctx) {
    return switch (locks.tryAcquire(proceed.key().prKey())) {
      case LockAttempt.Held held -> actOnUnclaimed(PipelineOutcomes.lockHeld(), proceed, event, ctx);
      case LockAttempt.RedisDown redisDown ->
          actOnUnclaimed(PipelineOutcomes.redisDown(), proceed, event, ctx);
      case LockAttempt.Acquired acquired -> runUnderLock(acquired, proceed, event, ctx);
    };
  }

  // §7.2 unlocks last: every row write and produce runs before the finally releases.
  private HandledOutcome runUnderLock(
      LockAttempt.Acquired acquired,
      GateResult.Proceed proceed,
      ReviewRequestedEnvelope event,
      AttemptContext ctx) {
    try {
      return switch (claimOrClassify(proceed, event, ctx)) {
        case ClaimDecision.Stop(var outcome) -> actOnUnclaimed(outcome, proceed, event, ctx);
        case ClaimDecision.StopOnOwnRow(var outcome, var row) ->
            actOnClaimed(outcome, row, event, ctx);
        case ClaimDecision.Continue(var claim) ->
            actOnClaimed(laterStepsOrClassify(proceed, claim, ctx), claim, event, ctx);
      };
    } finally {
      locks.release(acquired);
    }
  }

  /** A claim that throws claimed nothing: it stops like any other unclaimed answer. */
  private ClaimDecision claimOrClassify(
      GateResult.Proceed proceed, ReviewRequestedEnvelope event, AttemptContext ctx) {
    try {
      return claims.claim(proceed.key(), event, ctx);
    } catch (RuntimeException e) {
      return new ClaimDecision.Stop(FailureClassifier.classify(e));
    }
  }

  private Outcome laterStepsOrClassify(
      GateResult.Proceed proceed, ClaimResult.Claimed claim, AttemptContext ctx) {
    try {
      return afterClaim.run(proceed, claim, ctx);
    } catch (RuntimeException e) {
      return FailureClassifier.classify(e);
    }
  }

  private HandledOutcome actOnClaimed(
      Outcome outcome,
      ClaimResult.Claimed row,
      ReviewRequestedEnvelope event,
      AttemptContext ctx) {
    actions.onClaimed(outcome, row, event, ctx);
    return new HandledOutcome(outcome);
  }

  private HandledOutcome actOnUnclaimed(
      Outcome outcome,
      GateResult.Proceed proceed,
      ReviewRequestedEnvelope event,
      AttemptContext ctx) {
    actions.onUnclaimed(outcome, proceed.key(), event, ctx);
    return new HandledOutcome(outcome);
  }
}
