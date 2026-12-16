package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.failure.Outcome;

/** Its §7.2 actions already ran inside the PR lock: the caller only meters and completes it. */
public record HandledOutcome(Outcome outcome) implements ReviewResult {

  public HandledOutcome {
    Objects.requireNonNull(outcome, "outcome");
  }
}
