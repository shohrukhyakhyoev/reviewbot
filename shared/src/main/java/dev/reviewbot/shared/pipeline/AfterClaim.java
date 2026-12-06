package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;

/**
 * §7.1 steps 7–13 on a claimed row, run inside the PR lock (E5-6 onward). Finalize never unlocks:
 * the lock's owner releases it once this returns, which keeps the marker before the unlock (I8).
 */
@FunctionalInterface
public interface AfterClaim {

  Outcome run(GateResult.Proceed proceed, ClaimResult.Claimed claim, AttemptContext ctx);
}
