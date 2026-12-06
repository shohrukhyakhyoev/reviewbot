package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.TerminalReviewException;

/** The outcomes steps 5–6 decide themselves; failures underneath them are thrown instead. */
final class PipelineOutcomes {

  private PipelineOutcomes() {}

  static Outcome lockHeld() {
    return lockHeldDefer("another worker holds this PR's lock");
  }

  /** Someone without the lock changed the row under the claim; re-read later, never skip. */
  static Outcome raceLost() {
    return lockHeldDefer("the review row changed during the claim");
  }

  static Outcome redisDown() {
    return new Outcome.BreakerParked(Dependency.REDIS);
  }

  static Outcome exhaustedPoison() {
    return terminal(FailureClass.EXHAUSTED_POISON, "error attempts exceeded at claim");
  }

  /** v1 has no /rereview, so a force flag is a bug or a forged event: dead-letter it, loudly. */
  static Outcome forceRejected() {
    return terminal(FailureClass.UNCLASSIFIED, "force=true is /rereview, which is v1.5");
  }

  private static Outcome lockHeldDefer(String why) {
    return new Outcome.Defer(
        FailureClass.LOCK_HELD, null, new DeferReviewException(FailureClass.LOCK_HELD, why, null, null));
  }

  private static Outcome terminal(FailureClass failureClass, String why) {
    return new Outcome.Terminal(failureClass, new TerminalReviewException(failureClass, why));
  }
}
