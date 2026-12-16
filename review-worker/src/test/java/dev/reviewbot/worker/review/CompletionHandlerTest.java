package dev.reviewbot.worker.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.pipeline.HandledOutcome;
import dev.reviewbot.shared.pipeline.OutcomeLabel;
import dev.reviewbot.shared.pipeline.RecordingOutcomeMetrics;
import dev.reviewbot.shared.pipeline.UnhandledFiling;
import dev.reviewbot.shared.pipeline.UnhandledOutcome;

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
  private final UnhandledFiling filing = mock(UnhandledFiling.class);
  private final CompletionHandler handler = new CompletionHandler(metrics, filing);

  @Test
  void aSuccessIsMeteredAndNeedsNothingElse() {
    handler.handle(RECORD, new HandledOutcome(Outcome.SUCCESS));

    assertThat(metrics.outcomes).containsExactly(new OutcomeLabel("SUCCESS", "none"));
    verifyNoInteractions(filing);
  }

  // Acting on it again would produce a second retry record (ADR 0019).
  @Test
  void aFailureAlreadyActedOnInsideTheLockIsOnlyMetered() {
    handler.handle(RECORD, new HandledOutcome(RATE_LIMITED));

    assertThat(metrics.outcomes).containsExactly(DEFER_RATE_LIMIT);
    verifyNoInteractions(filing);
  }

  @Test
  void aFailureNobodyActedOnIsMeteredAndFiled() {
    handler.handle(RECORD, new UnhandledOutcome(RATE_LIMITED));

    assertThat(metrics.outcomes).containsExactly(DEFER_RATE_LIMIT);
    verify(filing).file(RECORD, RATE_LIMITED);
  }
}
