package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;

/** How §7.1 step 6 ends: the review goes on with our row, or the job stops, with or without one. */
public sealed interface ClaimDecision {

  record Continue(ClaimResult.Claimed claim) implements ClaimDecision {
    public Continue {
      Objects.requireNonNull(claim, "claim");
    }
  }

  /** The job ends with a row this attempt claimed: its §7.2 actions act on that row. */
  record StopOnOwnRow(Outcome outcome, ClaimResult.Claimed row) implements ClaimDecision {
    public StopOnOwnRow {
      Objects.requireNonNull(outcome, "outcome");
      Objects.requireNonNull(row, "row");
      rejectSuccess(outcome);
    }
  }

  /** The job ends without a row of this attempt's. */
  record Stop(Outcome outcome) implements ClaimDecision {
    public Stop {
      Objects.requireNonNull(outcome, "outcome");
      rejectSuccess(outcome);
    }
  }

  private static void rejectSuccess(Outcome outcome) {
    if (outcome instanceof Outcome.Success) {
      throw new IllegalArgumentException("a claim cannot succeed; only step 13 does");
    }
  }
}
