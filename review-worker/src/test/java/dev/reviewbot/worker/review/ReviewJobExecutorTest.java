package dev.reviewbot.worker.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.config.RepoConfigSource;
import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.dlq.Origin;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.headers.HeaderCodec;
import dev.reviewbot.shared.headers.HeaderDecodeException;
import dev.reviewbot.shared.pipeline.AttemptContext;
import dev.reviewbot.shared.pipeline.HandledOutcome;
import dev.reviewbot.shared.pipeline.RecordSource;
import dev.reviewbot.shared.pipeline.RetryCounters;
import dev.reviewbot.shared.pipeline.ReviewPipeline;
import dev.reviewbot.worker.engine.CoalescePlan.Job;

class ReviewJobExecutorTest {

  private static final Instant RECEIVED = Instant.parse("2026-12-16T09:00:00Z");
  private static final Instant DEFERRED = Instant.parse("2026-12-16T09:05:00Z");
  private static final long BROKER_TIMESTAMP = Instant.parse("2026-12-16T09:00:03Z").toEpochMilli();
  private static final ReviewRequestedEnvelope EVENT =
      new ReviewRequestedEnvelope(
          1, "event-1", "delivery-1", EventType.REVIEW_REQUESTED, RECEIVED, 12345L, "acme/app", 17,
          "abc123", false, false, "alice", null);

  private static final byte[] BYTES = "{\"event_id\":\"event-1\"}".getBytes(StandardCharsets.UTF_8);
  private static final RecordSource SOURCE =
      new RecordSource(BYTES, new Origin(Topics.REVIEW_REQUESTED, 0, 7L), null);

  private final ReviewPipeline pipeline = mock(ReviewPipeline.class);
  private final ReviewJobExecutor executor =
      new ReviewJobExecutor(pipeline, RepoConfigSource.defaults());

  @Test
  void aRetryHopsHeadersBecomeTheAttemptContext() {
    var headers = new RecordHeaders();
    headers.add(HeaderCodec.FIRST_RECEIVED_AT.name(), HeaderCodec.FIRST_RECEIVED_AT.encode(RECEIVED));
    headers.add(HeaderCodec.ERROR_ATTEMPTS.name(), HeaderCodec.ERROR_ATTEMPTS.encode(2));
    headers.add(HeaderCodec.DEFER_ATTEMPTS.name(), HeaderCodec.DEFER_ATTEMPTS.encode(1));
    headers.add(HeaderCodec.FIRST_DEFERRED_AT.name(), HeaderCodec.FIRST_DEFERRED_AT.encode(DEFERRED));

    executor.execute(job(headers));

    assertThat(contextPassed())
        .isEqualTo(
            new AttemptContext(
                RECEIVED, new RetryCounters(2, 1, DEFERRED), RepoConfig.DEFAULTS, SOURCE));
  }

  @Test
  void aRecordWithoutAReceivedHeaderFallsBackToTheBrokerTimestamp() {
    executor.execute(job(new RecordHeaders()));

    assertThat(contextPassed())
        .isEqualTo(
            new AttemptContext(
                Instant.ofEpochMilli(BROKER_TIMESTAMP),
                RetryCounters.NONE,
                RepoConfig.DEFAULTS,
                SOURCE));
  }

  @Test
  void theTraceHeaderTravelsWithTheSource() {
    var headers = new RecordHeaders();
    headers.add(HeaderCodec.TRACE_ID.name(), HeaderCodec.TRACE_ID.encode("trace-9"));

    executor.execute(job(headers));

    assertThat(contextPassed().source().traceId()).isEqualTo("trace-9");
  }

  // The pipeline's answer says whether it was acted on; rewrapping it would lose that.
  @Test
  void returnsThePipelinesAnswerAsIs() {
    var handled = new HandledOutcome(Outcome.SUCCESS);
    when(pipeline.process(eq(EVENT), any())).thenReturn(handled);

    assertThat(executor.execute(job(new RecordHeaders()))).isSameAs(handled);
  }

  // The drainer classifies the throw; the event never runs on guessed counters.
  @Test
  void aBadHeaderThrowsBeforeThePipelineRuns() {
    var headers = new RecordHeaders();
    headers.add(HeaderCodec.ERROR_ATTEMPTS.name(), "two".getBytes(StandardCharsets.UTF_8));

    Throwable thrown = catchThrowable(() -> executor.execute(job(headers)));

    assertThat(thrown).isInstanceOf(HeaderDecodeException.class);
    verifyNoInteractions(pipeline);
  }

  private AttemptContext contextPassed() {
    var captor = ArgumentCaptor.forClass(AttemptContext.class);
    verify(pipeline).process(eq(EVENT), captor.capture());
    return captor.getValue();
  }

  private static Job job(RecordHeaders headers) {
    var record =
        new ConsumerRecord<>(
            Topics.REVIEW_REQUESTED,
            0,
            7L,
            BROKER_TIMESTAMP,
            TimestampType.CREATE_TIME,
            -1,
            -1,
            "12345:acme/app:17",
            BYTES,
            headers,
            Optional.<Integer>empty());
    return new Job(record, EVENT);
  }
}
