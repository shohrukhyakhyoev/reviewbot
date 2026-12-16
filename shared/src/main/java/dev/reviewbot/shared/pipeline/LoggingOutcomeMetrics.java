package dev.reviewbot.shared.pipeline;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The outcome counters as log lines, one per event; E7 replaces it with Micrometer. */
public final class LoggingOutcomeMetrics implements OutcomeMetrics {

  private static final Logger LOG = LoggerFactory.getLogger(LoggingOutcomeMetrics.class);

  @Override
  public void outcome(OutcomeLabel label) {
    LOG.info("metric outcomes outcome={} class={}", label.outcome(), label.failureClass());
  }

  @Override
  public void handlerUnimplemented(OutcomeLabel label) {
    LOG.error(
        "metric handler_unimplemented outcome={} class={}", label.outcome(), label.failureClass());
  }
}
