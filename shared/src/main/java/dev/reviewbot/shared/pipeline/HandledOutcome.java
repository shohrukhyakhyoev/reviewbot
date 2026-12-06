package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.failure.Outcome;

/**
 * An outcome whose §7.2 actions (row write, retry/DLQ produce) already ran inside the PR lock: the
 * caller only meters and completes it. A gate's {@link GateResult.Stop} is not one; its actions
 * still have to run. Acting on a handled outcome again writes a second retry hop or DLQ record.
 */
public record HandledOutcome(Outcome outcome) {

  public HandledOutcome {
    Objects.requireNonNull(outcome, "outcome");
  }
}
