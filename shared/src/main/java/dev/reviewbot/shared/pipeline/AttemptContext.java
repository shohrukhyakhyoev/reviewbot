package dev.reviewbot.shared.pipeline;

import java.time.Instant;
import java.util.Objects;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.headers.HeaderCodec;

/**
 * What one attempt knows beyond the event: when the event first arrived (§3.2 header), the
 * counters its retry headers carried, and the repo's {@code .reviewbot.yml} (defaults until E9-2
 * loads the file). The header counters are a seed for before step 6; once a row is claimed, read
 * the counters from {@link dev.reviewbot.shared.reviews.ClaimResult.Claimed} instead. {@code
 * source} is the record itself, which the §7.2 retry and DLQ hops carry on; {@code
 * afterAnErrorHop} says the record came back from a TRANSIENT retry hop.
 */
public record AttemptContext(
    Instant firstReceivedAt,
    RetryCounters headerCounters,
    RepoConfig repoConfig,
    RecordSource source,
    boolean afterAnErrorHop) {

  public AttemptContext {
    Objects.requireNonNull(firstReceivedAt, "firstReceivedAt");
    Objects.requireNonNull(headerCounters, "headerCounters");
    Objects.requireNonNull(repoConfig, "repoConfig");
    Objects.requireNonNull(source, "source");
  }

  /** A first delivery, or a hop whose class does not matter to the caller. */
  public AttemptContext(
      Instant firstReceivedAt, RetryCounters headerCounters, RepoConfig repoConfig, RecordSource source) {
    this(firstReceivedAt, headerCounters, repoConfig, source, false);
  }

  /** A bad counter header throws {@link dev.reviewbot.shared.headers.HeaderDecodeException}. */
  public static AttemptContext fromRecord(ConsumerRecord<?, byte[]> record, RepoConfig repoConfig) {
    return new AttemptContext(
        firstReceivedAt(record),
        RetryCounters.fromHeaders(name -> lastValue(record, name)),
        repoConfig,
        RecordSource.from(record),
        afterAnErrorHop(record));
  }

  // The claim's rule (FailureClass.costsAnErrorAttempt). Unlike the row's class, a header can be
  // garbled: an unknown class counts, so it can only bring exhaustion closer, never postpone it.
  private static boolean afterAnErrorHop(ConsumerRecord<?, byte[]> record) {
    byte[] value = lastValue(record, HeaderCodec.FAILURE_CLASS.name());
    if (value == null) {
      return false;
    }
    try {
      return FailureClass.parse(HeaderCodec.FAILURE_CLASS.decode(value)).costsAnErrorAttempt();
    } catch (IllegalArgumentException unknownClass) {
      return true;
    }
  }

  // The gateway always stamps the header (§3.2); the broker timestamp only covers a record without
  // one, which can then at worst start its defer clock a little late. A record with neither (-1, no
  // timestamp) gets the epoch: a negative instant cannot be encoded, and a retry hop that cannot be
  // built would complete the record unsent (I9). Nothing times against it (C-3).
  private static Instant firstReceivedAt(ConsumerRecord<?, byte[]> record) {
    byte[] value = lastValue(record, HeaderCodec.FIRST_RECEIVED_AT.name());
    if (value != null) {
      return HeaderCodec.FIRST_RECEIVED_AT.decode(value);
    }
    return record.timestamp() < 0 ? Instant.EPOCH : Instant.ofEpochMilli(record.timestamp());
  }

  private static byte[] lastValue(ConsumerRecord<?, byte[]> record, String name) {
    Header header = record.headers().lastHeader(name);
    return header == null ? null : header.value();
  }
}
