package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.dlq.Origin;
import dev.reviewbot.shared.envelope.EnvelopeSerde;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.headers.HeaderCodec;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

class RetryDlqActionsTest {

  private static final Instant NOW = Instant.parse("2026-12-16T15:00:00Z");
  private static final Instant RECEIVED = NOW.minus(Duration.ofHours(3));
  private static final long ROW = 42L;
  private static final ReviewRequestedEnvelope EVENT =
      new ReviewRequestedEnvelope(
          1, "event-1", "delivery-1", EventType.REVIEW_REQUESTED, RECEIVED, 12345L, "acme/app", 17,
          "abc123", false, false, "alice", null);
  private static final ReviewKey KEY = new ReviewKey(12345L, "acme/app", 17, "abc123", 1);
  private static final ReviewbotProperties.Backoff BACKOFF =
      new ReviewbotProperties.Backoff(
          List.of(
              Duration.ofSeconds(10), Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15)),
          Duration.ofSeconds(30),
          List.of(Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofMinutes(5)),
          Duration.ofHours(2),
          Duration.ofSeconds(60));

  private static final Outcome LOCK_HELD =
      new Outcome.Defer(
          FailureClass.LOCK_HELD,
          null,
          new DeferReviewException(FailureClass.LOCK_HELD, "held", null, null));
  private static final Outcome GITHUB_DOWN =
      new Outcome.Transient(
          FailureClass.GITHUB_UNAVAILABLE,
          new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "503"));
  private static final Outcome PR_GONE =
      new Outcome.Terminal(
          FailureClass.PR_NOT_FOUND,
          new TerminalReviewException(FailureClass.PR_NOT_FOUND, "404"));
  private static final Outcome ANTHROPIC_PARKED = new Outcome.BreakerParked(Dependency.ANTHROPIC);

  private final ReviewRepository reviews = mock(ReviewRepository.class);
  private final HopProducer producer = mock(HopProducer.class);
  private final RecordingOutcomeMetrics metrics = new RecordingOutcomeMetrics();
  private final RetryDlqActions actions = actionsSleeping(delay -> {});

  @AfterEach
  void clearInterrupt() {
    Thread.interrupted();
  }

  // --- claimed: the row is ours; its counters already include this attempt

  @Test
  void aClaimedDeferParksTheRowThenSendsTheRetryWithTheNextDeferCount() {
    actions.onClaimed(LOCK_HELD, row(1, 2, NOW.minusSeconds(600)), EVENT, ctx(RetryCounters.NONE));

    var order = inOrder(reviews, producer);
    order.verify(reviews).parkForRetry(ROW, FailureClass.LOCK_HELD);
    order.verify(producer).produce(any());
    HopRecord sent = sent();
    assertThat(sent.topic()).isEqualTo(Topics.REVIEW_RETRY);
    assertThat(counters(sent)).isEqualTo(new RetryCounters(1, 3, NOW.minusSeconds(600)));
    assertThat(header(sent, HeaderCodec.NOT_BEFORE)).isEqualTo(NOW.plusSeconds(30));
    assertThat(header(sent, HeaderCodec.FAILURE_CLASS)).isEqualTo("LOCK_HELD");
  }

  @Test
  void aClaimedFirstDeferStartsTheRowsClock() {
    actions.onClaimed(LOCK_HELD, row(1, 0, null), EVENT, ctx(RetryCounters.NONE));

    verify(reviews).startDeferClock(ROW);
    assertThat(counters(sent())).isEqualTo(new RetryCounters(1, 1, NOW));
  }

  @Test
  void aClaimedTransientParksTheRowThenRetriesAfterItsAttemptsDelay() {
    actions.onClaimed(GITHUB_DOWN, row(2, 0, null), EVENT, ctx(RetryCounters.NONE));

    var order = inOrder(reviews, producer);
    order.verify(reviews).parkForRetry(ROW, FailureClass.GITHUB_UNAVAILABLE);
    order.verify(producer).produce(any());
    assertThat(header(sent(), HeaderCodec.NOT_BEFORE)).isEqualTo(NOW.plus(Duration.ofMinutes(1)));
    assertThat(counters(sent())).isEqualTo(new RetryCounters(2, 0, null));
  }

  // C-6 order: DLQ first, so a failed produce leaves a row the next attempt can still dead-letter.
  @Test
  void aClaimedFifthErrorDeadLettersFirstThenFailsTheRowAsExhausted() {
    actions.onClaimed(GITHUB_DOWN, row(5, 1, null), EVENT, ctx(RetryCounters.NONE));

    var order = inOrder(producer, reviews);
    order.verify(producer).produce(any());
    order.verify(reviews).failClaimed(ROW, FailureClass.GITHUB_UNAVAILABLE.exhausted());
    verify(reviews, never()).parkForRetry(anyLong(), any());
    assertThat(sent().topic()).isEqualTo(Topics.REVIEW_DLQ);
  }

  @Test
  void aClaimedTerminalDeadLettersFirstThenFailsTheRow() {
    actions.onClaimed(PR_GONE, row(1, 0, null), EVENT, ctx(RetryCounters.NONE));

    var order = inOrder(producer, reviews);
    order.verify(producer).produce(any());
    order.verify(reviews).failClaimed(ROW, FailureClass.PR_NOT_FOUND);
    assertThat(header(sent(), HeaderCodec.FAILURE_CLASS)).isEqualTo("PR_NOT_FOUND");
  }

  @Test
  void aClaimedDeferPastTheSlaDeadLettersAsCouldNotSchedule() {
    actions.onClaimed(
        LOCK_HELD, row(1, 9, NOW.minus(Duration.ofHours(3))), EVENT, ctx(RetryCounters.NONE));

    verify(reviews).failClaimed(ROW, FailureClass.COULD_NOT_SCHEDULE);
    assertThat(sent().topic()).isEqualTo(Topics.REVIEW_DLQ);
  }

  @Test
  void aClaimedBreakerParkParksTheRowAndRetriesAfterTheCooldownWithCountersAsTheyWere() {
    actions.onClaimed(ANTHROPIC_PARKED, row(3, 2, null), EVENT, ctx(RetryCounters.NONE));

    verify(reviews).parkForRetry(ROW, FailureClass.BREAKER_PARKED);
    assertThat(header(sent(), HeaderCodec.NOT_BEFORE)).isEqualTo(NOW.plusSeconds(60));
    assertThat(counters(sent())).isEqualTo(new RetryCounters(3, 2, null));
  }

  // Q2(b): a row write failure is paperwork; it never rewrites the verdict or stops the letter.
  @Test
  void postgresDownAtTheParkStillSendsTheDeferRetryAndDoesNotThrow() {
    doThrow(new DependencyUnavailableException(Dependency.POSTGRES, null))
        .when(reviews)
        .parkForRetry(anyLong(), any());

    assertThatCode(
            () -> actions.onClaimed(LOCK_HELD, row(1, 0, null), EVENT, ctx(RetryCounters.NONE)))
        .doesNotThrowAnyException();
    assertThat(header(sent(), HeaderCodec.FAILURE_CLASS)).isEqualTo("LOCK_HELD");
  }

  @Test
  void postgresDownAtTheDeferClockStillSendsTheRetry() {
    doThrow(new DependencyUnavailableException(Dependency.POSTGRES, null))
        .when(reviews)
        .startDeferClock(anyLong());

    actions.onClaimed(LOCK_HELD, row(1, 0, null), EVENT, ctx(RetryCounters.NONE));

    assertThat(sent().topic()).isEqualTo(Topics.REVIEW_RETRY);
  }

  // Once the DLQ record landed, a throw would route the record a second time.
  @Test
  void postgresDownAfterTheDeadLetterLandedDoesNotThrow() {
    doThrow(new DependencyUnavailableException(Dependency.POSTGRES, null))
        .when(reviews)
        .failClaimed(anyLong(), any());

    assertThatCode(
            () -> actions.onClaimed(PR_GONE, row(1, 0, null), EVENT, ctx(RetryCounters.NONE)))
        .doesNotThrowAnyException();
    verify(producer).produce(any());
  }

  @Test
  void aDeadLetterThatNeverLandedLeavesTheRowUntouchedAndThrows() {
    doThrow(new HopProduceException("broker down", null)).when(producer).produce(any());
    RetryDlqActions shuttingDown =
        actionsSleeping(
            delay -> {
              throw new InterruptedException("shutdown");
            });

    assertThatThrownBy(
            () -> shuttingDown.onClaimed(PR_GONE, row(1, 0, null), EVENT, ctx(RetryCounters.NONE)))
        .isInstanceOf(HopProduceException.class);
    verify(reviews, never()).failClaimed(anyLong(), any());
  }

  @Test
  void successAndSkipOnAClaimedRowDoNothing() {
    actions.onClaimed(Outcome.SUCCESS, row(1, 0, null), EVENT, ctx(RetryCounters.NONE));
    actions.onClaimed(Outcome.Skip.NO_CLASS, row(1, 0, null), EVENT, ctx(RetryCounters.NONE));

    verifyNoInteractions(reviews, producer);
  }

  // --- unclaimed: no row of ours; the counters come from the headers

  // Another worker may own the row (it holds the lock): touching it would corrupt its attempt.
  @Test
  void anUnclaimedDeferSendsTheRetryAndNeverTouchesARow() {
    actions.onUnclaimed(LOCK_HELD, KEY, EVENT, ctx(new RetryCounters(1, 2, NOW.minusSeconds(60))));

    verifyNoInteractions(reviews);
    assertThat(counters(sent())).isEqualTo(new RetryCounters(1, 3, NOW.minusSeconds(60)));
  }

  // No claim counted this attempt, so the handler does; else a pre-claim failure retries forever.
  @Test
  void anUnclaimedTransientCountsThisAttemptItself() {
    actions.onUnclaimed(GITHUB_DOWN, KEY, EVENT, afterAnErrorHop(new RetryCounters(1, 0, null)));

    verifyNoInteractions(reviews);
    assertThat(counters(sent())).isEqualTo(new RetryCounters(2, 0, null));
    assertThat(header(sent(), HeaderCodec.NOT_BEFORE)).isEqualTo(NOW.plus(Duration.ofMinutes(1)));
  }

  @Test
  void aFirstDeliveryTransientBeforeTheClaimIsTheFirstError() {
    actions.onUnclaimed(GITHUB_DOWN, KEY, EVENT, ctx(RetryCounters.NONE));

    assertThat(counters(sent())).isEqualTo(new RetryCounters(1, 0, null));
    assertThat(header(sent(), HeaderCodec.NOT_BEFORE)).isEqualTo(NOW.plusSeconds(10));
  }

  // The claim counts the same attempt for free after a DEFER park (P1-2); counting it here would
  // exhaust one attempt early whenever the error happens before the claim.
  @Test
  void aTransientAfterAFreeHopReusesTheCountItCarries() {
    Instant deferred = NOW.minusSeconds(60);

    actions.onUnclaimed(GITHUB_DOWN, KEY, EVENT, ctx(new RetryCounters(1, 1, deferred)));

    assertThat(counters(sent())).isEqualTo(new RetryCounters(1, 1, deferred));
    assertThat(header(sent(), HeaderCodec.NOT_BEFORE)).isEqualTo(NOW.plusSeconds(10));
  }

  @Test
  void anUnclaimedTransientOnItsFifthAttemptDeadLettersThenUpsertsFailed() {
    actions.onUnclaimed(GITHUB_DOWN, KEY, EVENT, afterAnErrorHop(new RetryCounters(4, 0, null)));

    var order = inOrder(producer, reviews);
    order.verify(producer).produce(any());
    order.verify(reviews)
        .failUnclaimed(KEY, RECEIVED, FailureClass.GITHUB_UNAVAILABLE.exhausted());
  }

  @Test
  void anUnclaimedTerminalDeadLettersThenUpsertsFailed() {
    actions.onUnclaimed(PR_GONE, KEY, EVENT, ctx(RetryCounters.NONE));

    var order = inOrder(producer, reviews);
    order.verify(producer).produce(any());
    order.verify(reviews).failUnclaimed(KEY, RECEIVED, FailureClass.PR_NOT_FOUND);
  }

  @Test
  void anUnclaimedBreakerParkSendsTheRetryAndNeverTouchesARow() {
    actions.onUnclaimed(ANTHROPIC_PARKED, KEY, EVENT, ctx(new RetryCounters(2, 1, null)));

    verifyNoInteractions(reviews);
    assertThat(counters(sent())).isEqualTo(new RetryCounters(2, 1, null));
  }

  @Test
  void postgresDownAtTheUnclaimedUpsertDoesNotThrow() {
    doThrow(new DependencyUnavailableException(Dependency.POSTGRES, null))
        .when(reviews)
        .failUnclaimed(any(), any(), any());

    assertThatCode(() -> actions.onUnclaimed(PR_GONE, KEY, EVENT, ctx(RetryCounters.NONE)))
        .doesNotThrowAnyException();
  }

  @Test
  void successAndSkipUnclaimedDoNothing() {
    actions.onUnclaimed(Outcome.SUCCESS, KEY, EVENT, ctx(RetryCounters.NONE));
    actions.onUnclaimed(Outcome.Skip.NO_CLASS, KEY, EVENT, ctx(RetryCounters.NONE));

    verifyNoInteractions(reviews, producer);
  }

  @Test
  void anUnclaimedDeferPastTheSlaDeadLettersThenUpsertsCouldNotSchedule() {
    actions.onUnclaimed(
        LOCK_HELD, KEY, EVENT, ctx(new RetryCounters(0, 9, NOW.minus(Duration.ofHours(3)))));

    var order = inOrder(producer, reviews);
    order.verify(producer).produce(any());
    order.verify(reviews).failUnclaimed(KEY, RECEIVED, FailureClass.COULD_NOT_SCHEDULE);
  }

  // Bytes Jackson reads but the DLQ splice refuses: nothing landed, so it throws and writes no row.
  @Test
  void aDeadLetterThatCannotBeBuiltThrowsBeforeAnyRowWrite() {
    var ctx =
        new AttemptContext(
            RECEIVED,
            RetryCounters.NONE,
            RepoConfig.DEFAULTS,
            new RecordSource(trailingGarbage(), new Origin(Topics.REVIEW_REQUESTED, 0, 7L), null));

    assertThatThrownBy(() -> actions.onClaimed(PR_GONE, row(1, 0, null), EVENT, ctx))
        .isInstanceOf(UnbuildableHopException.class);
    verifyNoInteractions(reviews, producer);
  }

  static byte[] trailingGarbage() {
    return (new String(EnvelopeSerde.toBytes(EVENT), java.nio.charset.StandardCharsets.UTF_8) + " {}")
        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
  }

  private RetryDlqActions actionsSleeping(LandingProducer.Sleeper sleeper) {
    return new RetryDlqActions(
        new HopDecision(BACKOFF),
        new LandingProducer(producer, Duration.ofMillis(1), Duration.ofMillis(1), sleeper, metrics),
        reviews,
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static ClaimResult.Claimed row(int errors, int defers, Instant firstDeferredAt) {
    return new ClaimResult.Claimed(ROW, errors, defers, firstDeferredAt, null);
  }

  private static AttemptContext ctx(RetryCounters headers) {
    return ctx(headers, false);
  }

  private static AttemptContext afterAnErrorHop(RetryCounters headers) {
    return ctx(headers, true);
  }

  private static AttemptContext ctx(RetryCounters headers, boolean afterAnErrorHop) {
    return new AttemptContext(
        RECEIVED,
        headers,
        RepoConfig.DEFAULTS,
        new RecordSource(
            EnvelopeSerde.toBytes(EVENT), new Origin(Topics.REVIEW_REQUESTED, 0, 7L), null),
        afterAnErrorHop);
  }

  private HopRecord sent() {
    var captor = ArgumentCaptor.forClass(HopRecord.class);
    verify(producer).produce(captor.capture());
    return captor.getValue();
  }

  private static RetryCounters counters(HopRecord record) {
    return RetryCounters.fromHeaders(record.headers()::get);
  }

  private static <T> T header(HopRecord record, HeaderCodec.Header<T> header) {
    return header.decode(record.headers().get(header.name()));
  }
}
