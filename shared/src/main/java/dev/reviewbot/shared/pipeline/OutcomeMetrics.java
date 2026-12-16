package dev.reviewbot.shared.pipeline;

/** Outcome counters (§15); logging until E7 swaps in Micrometer. */
public interface OutcomeMetrics {

  /** Every record's one outcome, acted on or not. */
  void outcome(OutcomeLabel label);

  /** V-2's alert: a §7.2 hop's produce failed and will be retried; the record has not completed. */
  void handlerProduceFailure(String topic);
}
