package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.github.PullRequest;
import dev.reviewbot.shared.reviews.ReviewKey;

@ExtendWith(MockitoExtension.class)
class ReviewPipelineTest {

  private static final Instant FIRST_RECEIVED = Instant.parse("2026-07-05T10:00:00Z");
  private static final ReviewRequestedEnvelope EVENT =
      new ReviewRequestedEnvelope(
          1,
          "event-1",
          "delivery-1",
          EventType.REVIEW_REQUESTED,
          FIRST_RECEIVED,
          12345L,
          "acme/app",
          17,
          "abc123",
          false,
          false,
          "alice",
          "CONTRIBUTOR");
  private static final AttemptContext CTX =
      new AttemptContext(FIRST_RECEIVED, RetryCounters.NONE, RepoConfig.DEFAULTS, RecordSources.ANY);
  // The gates proceed with the live head SHA, newer than the event's abc123.
  private static final GateResult.Proceed PROCEED =
      new GateResult.Proceed(
          new ReviewKey(12345L, "acme/app", 17, "def456", 1),
          new PullRequest("open", false, false, "def456", "base000", FIRST_RECEIVED, "alice", null));
  private static final Outcome RATE_LIMITED =
      new Outcome.Defer(
          FailureClass.RATE_LIMIT,
          null,
          new DeferReviewException(FailureClass.RATE_LIMIT, "at cap", null, null));

  @Mock private ReviewGates gates;
  @Mock private LockedReview locked;

  // Nobody wrote a retry record for a gate's DEFER: the engine must, or the event is lost.
  @Test
  void aGateStopIsReturnedNotYetActedOn() {
    when(gates.pass(EVENT, CTX)).thenReturn(new GateResult.Stop(RATE_LIMITED));

    ReviewResult result = pipeline().process(EVENT, CTX);

    assertThat(result).isEqualTo(new UnhandledOutcome(RATE_LIMITED));
    verifyNoInteractions(locked);
  }

  @Test
  void aGateSkipIsNotYetActedOnEither() {
    var closed = new Outcome.Skip(FailureClass.PR_CLOSED);
    when(gates.pass(EVENT, CTX)).thenReturn(new GateResult.Stop(closed));

    ReviewResult result = pipeline().process(EVENT, CTX);

    assertThat(result).isEqualTo(new UnhandledOutcome(closed));
    verifyNoInteractions(locked);
  }

  // The locked review already parked the row and produced the retry: a second produce duplicates.
  @Test
  void aProceedRunsTheLockedReviewAndReturnsItsActedOnOutcomeAsIs() {
    var handled = new HandledOutcome(RATE_LIMITED);
    when(gates.pass(EVENT, CTX)).thenReturn(PROCEED);
    when(locked.run(PROCEED, EVENT, CTX)).thenReturn(handled);

    ReviewResult result = pipeline().process(EVENT, CTX);

    assertThat(result).isSameAs(handled);
  }

  @Test
  void aSuccessComesBackActedOn() {
    var success = new HandledOutcome(Outcome.SUCCESS);
    when(gates.pass(EVENT, CTX)).thenReturn(PROCEED);
    when(locked.run(PROCEED, EVENT, CTX)).thenReturn(success);

    assertThat(pipeline().process(EVENT, CTX)).isSameAs(success);
  }

  // The drainer's catch-all classifies a throw as not acted on; a catch here would duplicate it.
  @Test
  void aGateThatThrowsGoesUpUnchangedAndNeverLocks() {
    var outage = new DependencyUnavailableException(Dependency.POSTGRES, new RuntimeException());
    when(gates.pass(EVENT, CTX)).thenThrow(outage);

    Throwable thrown = catchThrowable(() -> pipeline().process(EVENT, CTX));

    assertThat(thrown).isSameAs(outage);
    verifyNoInteractions(locked);
  }

  // OutcomeActions throws only when nothing was produced, so the throw must reach the engine.
  @Test
  void aLockedReviewThatThrowsGoesUpUnchanged() {
    var unproduced = new IllegalStateException("retry produce failed before the ack");
    when(gates.pass(EVENT, CTX)).thenReturn(PROCEED);
    when(locked.run(any(), any(), any())).thenThrow(unproduced);

    Throwable thrown = catchThrowable(() -> pipeline().process(EVENT, CTX));

    assertThat(thrown).isSameAs(unproduced);
    verify(locked).run(PROCEED, EVENT, CTX);
  }

  private ReviewPipeline pipeline() {
    return new ReviewPipeline(gates, locked);
  }
}
