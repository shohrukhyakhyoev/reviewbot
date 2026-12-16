package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.dlq.Origin;
import dev.reviewbot.shared.envelope.EnvelopeSerde;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.headers.HeaderCodec;

class HopRecordsTest {

  private static final Instant RECEIVED = Instant.parse("2026-12-16T09:00:00Z");
  private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");
  private static final ReviewRequestedEnvelope EVENT =
      new ReviewRequestedEnvelope(
          1, "event-1", "delivery-1", EventType.REVIEW_REQUESTED, RECEIVED, 12345L, "acme/app", 17,
          "abc123", false, false, "alice", null);
  private static final byte[] BYTES = EnvelopeSerde.toBytes(EVENT);
  private static final Origin ORIGIN = new Origin(Topics.REVIEW_REQUESTED, 3, 42L);

  @Test
  void aRetryResendsTheOriginalBytesUnderThePrKeyWithCodecHeaders() {
    var ctx = ctx("trace-1");
    var hop =
        new Hop.Retry(
            NOW.plusSeconds(30), FailureClass.LOCK_HELD, new RetryCounters(1, 2, RECEIVED));

    HopRecord record = HopRecords.retry(hop, EVENT, ctx);

    assertThat(record.topic()).isEqualTo(Topics.REVIEW_RETRY);
    assertThat(record.key()).isEqualTo("12345:acme/app:17");
    assertThat(record.value()).isEqualTo(BYTES);
    assertThat(RetryCounters.fromHeaders(record.headers()::get))
        .isEqualTo(new RetryCounters(1, 2, RECEIVED));
    assertThat(decode(record, HeaderCodec.NOT_BEFORE)).isEqualTo(NOW.plusSeconds(30));
    assertThat(decode(record, HeaderCodec.FAILURE_CLASS)).isEqualTo("LOCK_HELD");
    assertThat(decode(record, HeaderCodec.FIRST_RECEIVED_AT)).isEqualTo(RECEIVED);
    assertThat(decode(record, HeaderCodec.TRACE_ID)).isEqualTo("trace-1");
  }

  // An absent header reads back as "never deferred" / "no trace"; an empty one would not decode.
  @Test
  void aRetryLeavesOutTheClockAndTraceItDoesNotHave() {
    var hop = new Hop.Retry(NOW, FailureClass.GITHUB_UNAVAILABLE, new RetryCounters(1, 0, null));

    HopRecord record = HopRecords.retry(hop, EVENT, ctx(null));

    assertThat(record.headers())
        .doesNotContainKeys(HeaderCodec.FIRST_DEFERRED_AT.name(), HeaderCodec.TRACE_ID.name());
  }

  @Test
  void aDeadLetterIsACompleteEnvelopeOnTheDlq() {
    var cause = new IllegalStateException("boom");
    var hop =
        new Hop.DeadLetter(
            FailureClass.GITHUB_UNAVAILABLE.exhausted(), cause, new RetryCounters(5, 1, null));

    HopRecord record = HopRecords.deadLetter(hop, ctx("trace-1"), NOW);

    assertThat(record.topic()).isEqualTo(Topics.REVIEW_DLQ);
    assertThat(record.key()).isEqualTo("12345:acme/app:17");
    assertThat(decode(record, HeaderCodec.FAILURE_CLASS))
        .isEqualTo("EXHAUSTED_GITHUB_UNAVAILABLE");
    String body = new String(record.value(), StandardCharsets.UTF_8);
    assertThat(body)
        .contains("\"error_attempts\":5", "\"defer_attempts\":1")
        .contains("java.lang.IllegalStateException", "boom")
        .contains("\"dlq_at\":\"" + NOW + "\"", "\"first_received_at\":\"" + RECEIVED + "\"")
        .contains("\"partition\":3", "\"offset\":42", "\"trace_id\":\"trace-1\"")
        .contains("\"original_event\":" + new String(BYTES, StandardCharsets.UTF_8));
  }

  @Test
  void bytesTheDlqSpliceRefusesAreUnbuildable() {
    byte[] trailing = (new String(BYTES, StandardCharsets.UTF_8) + " {}").getBytes(StandardCharsets.UTF_8);
    var ctx =
        new AttemptContext(
            RECEIVED, RetryCounters.NONE, RepoConfig.DEFAULTS, new RecordSource(trailing, ORIGIN, null));
    var hop =
        new Hop.DeadLetter(
            FailureClass.PR_NOT_FOUND, new IllegalStateException("404"), RetryCounters.NONE);

    assertThatThrownBy(() -> HopRecords.deadLetter(hop, ctx, NOW))
        .isInstanceOf(UnbuildableHopException.class);
  }

  private static AttemptContext ctx(String traceId) {
    return new AttemptContext(
        RECEIVED, RetryCounters.NONE, RepoConfig.DEFAULTS, new RecordSource(BYTES, ORIGIN, traceId));
  }

  private static <T> T decode(HopRecord record, HeaderCodec.Header<T> header) {
    return header.decode(record.headers().get(header.name()));
  }
}
