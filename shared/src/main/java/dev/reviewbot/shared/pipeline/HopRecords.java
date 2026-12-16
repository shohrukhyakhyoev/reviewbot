package dev.reviewbot.shared.pipeline;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.dlq.DlqEnvelopeBuilder;
import dev.reviewbot.shared.dlq.DlqException;
import dev.reviewbot.shared.dlq.DlqRecord;
import dev.reviewbot.shared.envelope.EnvelopeValidationException;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.headers.HeaderCodec;
import dev.reviewbot.shared.keys.PrKey;

/**
 * Turns a §7.2 hop into the record it produces. Both carry the record's original bytes, never a
 * re-serialized envelope (§3.3), and the metadata only in headers (§3.2).
 */
public final class HopRecords {

  private HopRecords() {}

  public static HopRecord retry(Hop.Retry hop, ReviewRequestedEnvelope event, AttemptContext ctx) {
    RetryCounters counters = hop.counters();
    Map<String, byte[]> headers = new LinkedHashMap<>();
    put(headers, HeaderCodec.NOT_BEFORE, hop.notBefore());
    put(headers, HeaderCodec.FAILURE_CLASS, hop.failureClass().wire());
    put(headers, HeaderCodec.ERROR_ATTEMPTS, counters.errorAttempts());
    put(headers, HeaderCodec.DEFER_ATTEMPTS, counters.deferAttempts());
    put(headers, HeaderCodec.FIRST_RECEIVED_AT, ctx.firstReceivedAt());
    put(headers, HeaderCodec.FIRST_DEFERRED_AT, counters.firstDeferredAt());
    put(headers, HeaderCodec.TRACE_ID, ctx.source().traceId());
    PrKey pr = new PrKey(event.installationId(), event.repoFullName(), event.prNumber());
    return new HopRecord(Topics.REVIEW_RETRY, pr.render(), headers, ctx.source().originalEvent());
  }

  /** Throws {@link UnbuildableHopException} when the original bytes cannot be spliced in. */
  public static HopRecord deadLetter(Hop.DeadLetter hop, AttemptContext ctx, Instant now) {
    try {
      return standardDeadLetter(hop, ctx, now);
    } catch (IllegalArgumentException | EnvelopeValidationException unbuildable) {
      throw new UnbuildableHopException(
          "no standard DLQ envelope for " + ctx.source() + " as " + hop.failureClass(), unbuildable);
    }
  }

  private static HopRecord standardDeadLetter(Hop.DeadLetter hop, AttemptContext ctx, Instant now) {
    RetryCounters counters = hop.counters();
    DlqRecord dlq =
        DlqEnvelopeBuilder.forEvent(ctx.source().originalEvent())
            .failureClass(hop.failureClass())
            .attempts(counters.errorAttempts(), counters.deferAttempts())
            .exception(DlqException.from(hop.exception()))
            .firstReceivedAt(ctx.firstReceivedAt())
            .dlqAt(now)
            .origin(ctx.source().origin())
            .traceId(ctx.source().traceId())
            .build();
    return new HopRecord(Topics.REVIEW_DLQ, dlq.key(), dlq.headers(), dlq.body());
  }

  private static <T> void put(Map<String, byte[]> headers, HeaderCodec.Header<T> header, T value) {
    if (value != null) {
      headers.put(header.name(), header.encode(value));
    }
  }
}
