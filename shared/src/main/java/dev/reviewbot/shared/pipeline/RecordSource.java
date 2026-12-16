package dev.reviewbot.shared.pipeline;

import java.util.Arrays;
import java.util.Objects;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

import dev.reviewbot.shared.dlq.Origin;
import dev.reviewbot.shared.headers.HeaderCodec;

/**
 * The Kafka record an attempt came from: the retry hop re-sends {@code originalEvent} as is and the
 * DLQ envelope embeds it (§3.3: never a re-serialized envelope). {@code traceId} may be absent.
 */
public record RecordSource(byte[] originalEvent, Origin origin, String traceId) {

  public RecordSource {
    Objects.requireNonNull(originalEvent, "originalEvent");
    Objects.requireNonNull(origin, "origin");
  }

  public static RecordSource from(ConsumerRecord<?, byte[]> record) {
    Header trace = record.headers().lastHeader(HeaderCodec.TRACE_ID.name());
    return new RecordSource(
        record.value(),
        new Origin(record.topic(), record.partition(), record.offset()),
        trace == null ? null : HeaderCodec.TRACE_ID.decode(trace.value()));
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof RecordSource other
        && Arrays.equals(originalEvent, other.originalEvent)
        && origin.equals(other.origin)
        && Objects.equals(traceId, other.traceId);
  }

  @Override
  public int hashCode() {
    return Objects.hash(Arrays.hashCode(originalEvent), origin, traceId);
  }

  @Override
  public String toString() {
    return "RecordSource[" + origin + ", bytes=" + originalEvent.length + ", trace=" + traceId + "]";
  }
}
