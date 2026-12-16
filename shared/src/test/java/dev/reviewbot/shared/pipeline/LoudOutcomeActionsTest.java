package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;

// Pins E5-9a's temporary loud path: an unbuilt §7.2 row is never silent. E5-9b replaces it.
class LoudOutcomeActionsTest {

  private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");
  private static final ReviewKey KEY = new ReviewKey(12345L, "acme/app", 17, "def456", 1);
  private static final ClaimResult.Claimed ROW = new ClaimResult.Claimed(42L, 1, 0, null, null);
  private static final AttemptContext CTX =
      new AttemptContext(NOW, RetryCounters.NONE, RepoConfig.DEFAULTS);
  private static final ReviewRequestedEnvelope EVENT =
      new ReviewRequestedEnvelope(
          1, "event-1", "delivery-1", EventType.REVIEW_REQUESTED, NOW, 12345L, "acme/app", 17,
          "abc123", false, false, "alice", null);
  private static final Outcome LOCK_HELD =
      new Outcome.Defer(
          FailureClass.LOCK_HELD,
          null,
          new DeferReviewException(FailureClass.LOCK_HELD, "held", null, null));

  private final RecordingOutcomeMetrics metrics = new RecordingOutcomeMetrics();
  private final LoudOutcomeActions actions = new LoudOutcomeActions(metrics);

  @Test
  void aSuccessOnItsRowNeedsNothing() {
    actions.onClaimed(Outcome.SUCCESS, ROW, EVENT, CTX);

    assertThat(metrics.unimplemented).isEmpty();
  }

  @Test
  void aSkipNeedsNothingEitherWay() {
    actions.onClaimed(Outcome.Skip.NO_CLASS, ROW, EVENT, CTX);
    actions.onUnclaimed(Outcome.Skip.NO_CLASS, KEY, EVENT, CTX);

    assertThat(metrics.unimplemented).isEmpty();
  }

  @Test
  void aFailureOnAClaimedRowIsReportedAsUnimplemented() {
    actions.onClaimed(new Outcome.BreakerParked(Dependency.GITHUB), ROW, EVENT, CTX);

    assertThat(metrics.unimplemented).containsExactly(new OutcomeLabel("BREAKER_PARKED", "github"));
    assertThat(errors()).singleElement().asString().contains("BREAKER_PARKED(github)").contains("row 42").contains("event-1");
  }

  @Test
  void aFailureWithoutARowIsReportedAsUnimplemented() {
    actions.onUnclaimed(LOCK_HELD, KEY, EVENT, CTX);

    assertThat(metrics.unimplemented).containsExactly(new OutcomeLabel("DEFER", "LOCK_HELD"));
    assertThat(errors()).singleElement().asString().contains("DEFER(LOCK_HELD)").contains("event-1");
  }

  @Test
  void nothingNeededLogsNoError() {
    actions.onClaimed(Outcome.SUCCESS, ROW, EVENT, CTX);
    actions.onUnclaimed(Outcome.Skip.NO_CLASS, KEY, EVENT, CTX);

    assertThat(errors()).isEmpty();
  }

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger logger = (Logger) LoggerFactory.getLogger(LoudOutcomeActions.class);

  @BeforeEach
  void captureLogs() {
    logs.start();
    logger.addAppender(logs);
  }

  @AfterEach
  void releaseLogs() {
    logger.detachAppender(logs);
  }

  private List<String> errors() {
    return logs.list.stream()
        .filter(event -> event.getLevel() == Level.ERROR)
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }
}
