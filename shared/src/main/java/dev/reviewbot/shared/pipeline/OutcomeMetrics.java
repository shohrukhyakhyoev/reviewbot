package dev.reviewbot.shared.pipeline;

/** Outcome counters (§15); logging until E7 swaps in Micrometer. */
public interface OutcomeMetrics {

  /** Every record's one outcome, acted on or not. */
  void outcome(OutcomeLabel label);

  /** A §7.2 row E5-9b has not built yet: the record completes without its retry/DLQ hop. */
  void handlerUnimplemented(OutcomeLabel label);
}
