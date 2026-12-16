package dev.reviewbot.shared.pipeline;

import java.util.Objects;

import dev.reviewbot.shared.failure.Outcome;

/**
 * Nothing has acted on it yet (a gate's Stop, a classified throw, poison, a superseded record): the
 * engine's handler runs its §7.2 actions.
 */
public record UnhandledOutcome(Outcome outcome) implements ReviewResult {

  public UnhandledOutcome {
    Objects.requireNonNull(outcome, "outcome");
  }
}
