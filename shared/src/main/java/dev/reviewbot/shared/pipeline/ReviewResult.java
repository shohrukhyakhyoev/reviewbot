package dev.reviewbot.shared.pipeline;

import dev.reviewbot.shared.failure.Outcome;

/**
 * One record's outcome, and whether its §7.2 actions (row write, retry/DLQ produce) already ran.
 * The engine's handler acts only on an {@link UnhandledOutcome}: acting on a handled one again
 * produces a second retry or DLQ record; skipping an unhandled one loses the event.
 */
public sealed interface ReviewResult permits HandledOutcome, UnhandledOutcome {

  Outcome outcome();
}
