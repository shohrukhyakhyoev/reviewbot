package dev.reviewbot.worker.review;

import java.util.Objects;

import org.apache.kafka.clients.consumer.ConsumerRecord;

import dev.reviewbot.shared.pipeline.HandledOutcome;
import dev.reviewbot.shared.pipeline.OutcomeLabel;
import dev.reviewbot.shared.pipeline.OutcomeMetrics;
import dev.reviewbot.shared.pipeline.ReviewResult;
import dev.reviewbot.shared.pipeline.UnhandledFiling;
import dev.reviewbot.shared.pipeline.UnhandledOutcome;
import dev.reviewbot.worker.engine.OutcomeHandler;

/** §7.2 at the engine: meters every outcome, and files only those nothing has acted on yet. */
public final class CompletionHandler implements OutcomeHandler {

  private final OutcomeMetrics metrics;
  private final UnhandledFiling filing;

  public CompletionHandler(OutcomeMetrics metrics, UnhandledFiling filing) {
    this.metrics = Objects.requireNonNull(metrics, "metrics");
    this.filing = Objects.requireNonNull(filing, "filing");
  }

  @Override
  public void handle(ConsumerRecord<String, byte[]> record, ReviewResult result) {
    metrics.outcome(OutcomeLabel.of(result.outcome()));
    switch (result) {
      case HandledOutcome handled -> {}
      case UnhandledOutcome unhandled -> filing.file(record, unhandled.outcome());
    }
  }
}
