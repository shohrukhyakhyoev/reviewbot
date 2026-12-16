package dev.reviewbot.worker.review;

import static org.assertj.core.api.Assertions.assertThat;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.pipeline.HandledOutcome;
import dev.reviewbot.shared.pipeline.OutcomeLabel;
import dev.reviewbot.shared.pipeline.RecordingOutcomeMetrics;
import dev.reviewbot.shared.pipeline.UnhandledOutcome;
import dev.reviewbot.worker.support.CapturedLogs;

class CompletionHandlerTest {

  private static final ConsumerRecord<String, byte[]> RECORD =
      new ConsumerRecord<>(Topics.REVIEW_REQUESTED, 0, 7L, "12345:acme/app:17", new byte[0]);
  private static final Outcome RATE_LIMITED =
      new Outcome.Defer(
          FailureClass.RATE_LIMIT,
          null,
          new DeferReviewException(FailureClass.RATE_LIMIT, "at cap", null, null));
  private static final OutcomeLabel DEFER_RATE_LIMIT = new OutcomeLabel("DEFER", "RATE_LIMIT");

  private final RecordingOutcomeMetrics metrics = new RecordingOutcomeMetrics();
  private final CompletionHandler handler = new CompletionHandler(metrics);

  @Test
  void aSuccessIsMeteredAndNeedsNothingElse() {
    handler.handle(RECORD, new HandledOutcome(Outcome.SUCCESS));

    assertThat(metrics.outcomes).containsExactly(new OutcomeLabel("SUCCESS", "none"));
    assertThat(metrics.unimplemented).isEmpty();
  }

  @Test
  void aSkipNobodyActedOnStillNeedsNothing() {
    handler.handle(RECORD, new UnhandledOutcome(new Outcome.Skip(FailureClass.SUPERSEDED)));

    assertThat(metrics.outcomes).containsExactly(new OutcomeLabel("SKIP", "SUPERSEDED"));
    assertThat(metrics.unimplemented).isEmpty();
  }

  // Acting on it again would produce a second retry record (Q2).
  @Test
  void aFailureAlreadyActedOnInsideTheLockIsOnlyMetered() {
    handler.handle(RECORD, new HandledOutcome(RATE_LIMITED));

    assertThat(metrics.outcomes).containsExactly(DEFER_RATE_LIMIT);
    assertThat(metrics.unimplemented).isEmpty();
  }

  // E5-9a's temporary loud path: the record still completes, but never silently. The error line is
  // the only per-record trace once E7 replaces the logging metrics.
  @Test
  void aFailureNobodyActedOnIsReportedAsUnimplemented() {
    try (var logs = new CapturedLogs(CompletionHandler.class)) {
      handler.handle(RECORD, new UnhandledOutcome(RATE_LIMITED));

      assertThat(logs.errors())
          .singleElement()
          .asString()
          .contains("DEFER(RATE_LIMIT)")
          .contains("pr.review.requested-0@7");
    }
    assertThat(metrics.outcomes).containsExactly(DEFER_RATE_LIMIT);
    assertThat(metrics.unimplemented).containsExactly(DEFER_RATE_LIMIT);
  }

  @Test
  void nothingIsLoggedAsAnErrorForAnOutcomeAlreadyActedOn() {
    try (var logs = new CapturedLogs(CompletionHandler.class)) {
      handler.handle(RECORD, new HandledOutcome(RATE_LIMITED));

      assertThat(logs.errors()).isEmpty();
    }
  }
}
