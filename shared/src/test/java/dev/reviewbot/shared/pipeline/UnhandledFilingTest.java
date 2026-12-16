package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.envelope.EnvelopeSerde;
import dev.reviewbot.shared.envelope.EnvelopeValidationException;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.headers.HeaderCodec;
import dev.reviewbot.shared.keys.RawRecordKey;
import dev.reviewbot.shared.reviews.ReviewKey;

class UnhandledFilingTest {

  private static final Instant NOW = Instant.parse("2026-12-16T15:00:00Z");
  private static final ReviewRequestedEnvelope EVENT =
      new ReviewRequestedEnvelope(
          1, "event-1", "delivery-1", EventType.REVIEW_REQUESTED, NOW, 12345L, "acme/app", 17,
          "abc123", false, false, "alice", null);
  private static final Outcome GATE_DEFER =
      new Outcome.Defer(
          FailureClass.RATE_LIMIT,
          null,
          new DeferReviewException(FailureClass.RATE_LIMIT, "at cap", null, null));

  private final OutcomeActions actions = mock(OutcomeActions.class);
  private final HopProducer producer = mock(HopProducer.class);
  private final UnhandledFiling filing =
      new UnhandledFiling(
          actions,
          new LandingProducer(
              producer, Duration.ofMillis(1), Duration.ofMillis(1), d -> {}, new RecordingOutcomeMetrics()),
          Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void aReadableRecordGoesToTheUnkeyedActionsWithItsHeaderContext() {
    var headers = new RecordHeaders();
    headers.add(HeaderCodec.ERROR_ATTEMPTS.name(), HeaderCodec.ERROR_ATTEMPTS.encode(2));

    filing.file(record(EnvelopeSerde.toBytes(EVENT), headers), GATE_DEFER);

    var ctx = ArgumentCaptor.forClass(AttemptContext.class);
    verify(actions)
        .onUnclaimed(
            eq(GATE_DEFER),
            eq(new ReviewKey(12345L, "acme/app", 17, "abc123", 1)),
            eq(EVENT),
            ctx.capture());
    assertThat(ctx.getValue().headerCounters()).isEqualTo(new RetryCounters(2, 0, null));
    verifyNoInteractions(producer);
  }

  @Test
  void poisonGoesToTheDlqAsRawWithItsOwnException() {
    byte[] garbage = "not json".getBytes(StandardCharsets.UTF_8);
    var poison =
        new Outcome.Terminal(
            FailureClass.POISON_DESERIALIZATION, new EnvelopeValidationException("undecodable"));

    filing.file(record(garbage, new RecordHeaders()), poison);

    HopRecord sent = sent();
    assertThat(sent.topic()).isEqualTo(Topics.REVIEW_DLQ);
    assertThat(sent.key()).isEqualTo("poison:0:7");
    assertThat(new String(sent.value(), StandardCharsets.UTF_8))
        .contains("\"kind\":\"RAW\"", "undecodable");
    verifyNoInteractions(actions);
  }

  // BadKeyTasks: a readable body under a bad key is still POISON, and the standard envelope refuses
  // POISON. The key must survive byte for byte (the consumer decodes keys as ISO-8859-1).
  @Test
  void poisonWithAReadableBodyGoesRawWithItsKeyBytesIntact() throws Exception {
    byte[] keyBytes = {'k', (byte) 0xe9, (byte) 0xff};
    String decodedKey = new String(keyBytes, RawRecordKey.CHARSET);
    var badKey =
        new Outcome.Terminal(
            FailureClass.POISON_DESERIALIZATION, new EnvelopeValidationException("bad key"));
    var record =
        new ConsumerRecord<>(
            Topics.REVIEW_REQUESTED, 0, 7L, NOW.toEpochMilli(), TimestampType.CREATE_TIME, -1, -1,
            decodedKey, EnvelopeSerde.toBytes(EVENT), new RecordHeaders(), Optional.<Integer>empty());

    filing.file(record, badKey);

    JsonNode body = new ObjectMapper().readTree(sent().value());
    assertThat(body.get("kind").asText()).isEqualTo("RAW");
    assertThat(Base64.getDecoder().decode(body.get("original_key_b64").asText())).isEqualTo(keyBytes);
    verifyNoInteractions(actions);
  }

  @Test
  void aDeadLetterThatCannotBeBuiltGoesRawInstead() {
    var terminal =
        new Outcome.Terminal(FailureClass.PR_NOT_FOUND, new IllegalStateException("404"));
    doThrow(new UnbuildableHopException("splice refused", null))
        .when(actions)
        .onUnclaimed(any(), any(), any(), any());

    filing.file(record(EnvelopeSerde.toBytes(EVENT), new RecordHeaders()), terminal);

    assertThat(sent().key()).isEqualTo("poison:0:7");
  }

  // A tombstone-like record (null value) never parses; it must still reach the DLQ, not vanish.
  @Test
  void aRecordWithNoValueGoesToTheDlqAsRaw() {
    var poison =
        new Outcome.Terminal(
            FailureClass.POISON_DESERIALIZATION, new EnvelopeValidationException("empty"));

    filing.file(record(null, new RecordHeaders()), poison);

    assertThat(sent().key()).isEqualTo("poison:0:7");
    verifyNoInteractions(actions);
  }

  // A bad counter header cannot be retried on guessed counters; the record goes RAW instead.
  @Test
  void aRecordWithABadCounterHeaderGoesToTheDlqAsRaw() {
    var headers = new RecordHeaders();
    headers.add(HeaderCodec.ERROR_ATTEMPTS.name(), "two".getBytes(StandardCharsets.UTF_8));

    filing.file(record(EnvelopeSerde.toBytes(EVENT), headers), GATE_DEFER);

    assertThat(sent().topic()).isEqualTo(Topics.REVIEW_DLQ);
    verifyNoInteractions(actions);
  }

  @Test
  void successAndSkipNeedNothing() {
    filing.file(record(EnvelopeSerde.toBytes(EVENT), new RecordHeaders()), Outcome.SUCCESS);
    filing.file(
        record(EnvelopeSerde.toBytes(EVENT), new RecordHeaders()),
        new Outcome.Skip(FailureClass.SUPERSEDED));

    verifyNoInteractions(actions, producer);
  }

  private HopRecord sent() {
    var captor = ArgumentCaptor.forClass(HopRecord.class);
    verify(producer).produce(captor.capture());
    return captor.getValue();
  }

  private static ConsumerRecord<String, byte[]> record(byte[] value, RecordHeaders headers) {
    return new ConsumerRecord<>(
        Topics.REVIEW_REQUESTED, 0, 7L, NOW.toEpochMilli(), TimestampType.CREATE_TIME, -1, -1,
        "12345:acme/app:17", value, headers, Optional.<Integer>empty());
  }
}
