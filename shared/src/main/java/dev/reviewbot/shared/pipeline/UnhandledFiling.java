package dev.reviewbot.shared.pipeline;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.dlq.DlqException;
import dev.reviewbot.shared.dlq.DlqRecord;
import dev.reviewbot.shared.dlq.RawDlqEnvelopeBuilder;
import dev.reviewbot.shared.envelope.EnvelopeSerde;
import dev.reviewbot.shared.envelope.EnvelopeValidationException;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.headers.HeaderDecodeException;
import dev.reviewbot.shared.keys.RawRecordKey;
import dev.reviewbot.shared.reviews.ReviewKey;

/**
 * §7.2 at the engine, for an outcome nothing acted on yet (ADR 0019): a gate's Stop, a classified
 * throw, poison. Both workers use it. A record that cannot be read back goes to the DLQ as RAW.
 */
public final class UnhandledFiling {

  private final OutcomeActions actions;
  private final LandingProducer landing;
  private final Clock clock;

  public UnhandledFiling(OutcomeActions actions, LandingProducer landing, Clock clock) {
    this.actions = Objects.requireNonNull(actions, "actions");
    this.landing = Objects.requireNonNull(landing, "landing");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public void file(ConsumerRecord<String, byte[]> record, Outcome outcome) {
    if (OutcomeLabel.needsNoAction(outcome)) {
      return;
    }
    // Poison may still have a readable body (a bad key): the standard envelope refuses POISON.
    if (isPoison(outcome)) {
      deadLetterRaw(record, ((Outcome.Terminal) outcome).exception());
      return;
    }
    ReviewRequestedEnvelope event;
    AttemptContext ctx;
    try {
      event = EnvelopeSerde.fromBytes(record.value());
      ctx = AttemptContext.fromRecord(record, RepoConfig.DEFAULTS);
    } catch (EnvelopeValidationException | HeaderDecodeException unreadable) {
      deadLetterRaw(record, outcome instanceof Outcome.Terminal t ? t.exception() : unreadable);
      return;
    }
    try {
      actions.onUnclaimed(outcome, eventKey(event), event, ctx);
    } catch (UnbuildableHopException unbuildable) {
      deadLetterRaw(record, unbuildable);
    }
  }

  private static boolean isPoison(Outcome outcome) {
    return outcome instanceof Outcome.Terminal terminal
        && terminal.failureClass().equals(FailureClass.POISON_DESERIALIZATION);
  }

  // Before step 3 only the event's SHA is known; ReviewGates keys its SKIPPED rows the same way.
  private static ReviewKey eventKey(ReviewRequestedEnvelope event) {
    return new ReviewKey(
        event.installationId(),
        event.repoFullName(),
        event.prNumber(),
        event.headSha(),
        ReviewGates.ROUND);
  }

  private void deadLetterRaw(ConsumerRecord<String, byte[]> record, Throwable cause) {
    DlqRecord dlq =
        RawDlqEnvelopeBuilder.forPoison(
                RawRecordKey.toBytes(record.key()),
                record.value(),
                lastValues(record),
                record.partition(),
                record.offset())
            .exception(DlqException.from(cause))
            .dlqAt(clock.instant())
            .build();
    landing.produceUntilLanded(
        new HopRecord(Topics.REVIEW_DLQ, dlq.key(), dlq.headers(), dlq.body()));
  }

  private static Map<String, byte[]> lastValues(ConsumerRecord<String, byte[]> record) {
    Map<String, byte[]> headers = new LinkedHashMap<>();
    for (Header header : record.headers()) {
      headers.put(header.key(), header.value());
    }
    return headers;
  }
}
