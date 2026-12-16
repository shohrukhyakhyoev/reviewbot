package dev.reviewbot.worker.review;

import java.util.Objects;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.reviewbot.shared.pipeline.HandledOutcome;
import dev.reviewbot.shared.pipeline.OutcomeLabel;
import dev.reviewbot.shared.pipeline.OutcomeMetrics;
import dev.reviewbot.shared.pipeline.ReviewResult;
import dev.reviewbot.shared.pipeline.UnhandledOutcome;
import dev.reviewbot.worker.engine.OutcomeHandler;

/**
 * §7.2 at the engine: meters every outcome, and runs the actions only for one nothing has acted on
 * yet. E5-9a completes SUCCESS/SKIP; the failure rows are E5-9b's and report loudly until then.
 */
public final class CompletionHandler implements OutcomeHandler {

  private static final Logger LOG = LoggerFactory.getLogger(CompletionHandler.class);

  private final OutcomeMetrics metrics;

  public CompletionHandler(OutcomeMetrics metrics) {
    this.metrics = Objects.requireNonNull(metrics, "metrics");
  }

  @Override
  public void handle(ConsumerRecord<String, byte[]> record, ReviewResult result) {
    var label = OutcomeLabel.of(result.outcome());
    metrics.outcome(label);
    switch (result) {
      case HandledOutcome handled -> {}
      case UnhandledOutcome unhandled -> {
        if (!OutcomeLabel.needsNoAction(unhandled.outcome())) {
          reportUnimplemented(record, label);
        }
      }
    }
  }

  private void reportUnimplemented(ConsumerRecord<String, byte[]> record, OutcomeLabel label) {
    LOG.error(
        "§7.2 {}({}) not implemented until E5-9b: {}-{}@{} completes with nothing produced",
        label.outcome(),
        label.failureClass(),
        record.topic(),
        record.partition(),
        record.offset());
    metrics.handlerUnimplemented(label);
  }
}
