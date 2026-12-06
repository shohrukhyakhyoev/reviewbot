package dev.reviewbot.shared.pipeline;

import java.time.Instant;
import java.util.function.Function;

import dev.reviewbot.shared.headers.HeaderCodec;

/**
 * The counters a retry hop carries in its headers (§3.2). Before step 6 they are all we know; once
 * a row is claimed, the row's counters win on any conflict.
 */
public record RetryCounters(int errorAttempts, int deferAttempts, Instant firstDeferredAt) {

  /** A first delivery: no hop yet, so no headers. */
  public static final RetryCounters NONE = new RetryCounters(0, 0, null);

  public RetryCounters {
    if (errorAttempts < 0 || deferAttempts < 0) {
      throw new IllegalArgumentException(
          "counters must be >= 0: error " + errorAttempts + ", defer " + deferAttempts);
    }
  }

  /**
   * {@code lastHeader} answers a header's last value by name, or {@code null} if absent. A bad
   * header throws {@link dev.reviewbot.shared.headers.HeaderDecodeException}.
   */
  public static RetryCounters fromHeaders(Function<String, byte[]> lastHeader) {
    return new RetryCounters(
        decodeOr(lastHeader, HeaderCodec.ERROR_ATTEMPTS, 0),
        decodeOr(lastHeader, HeaderCodec.DEFER_ATTEMPTS, 0),
        decodeOr(lastHeader, HeaderCodec.FIRST_DEFERRED_AT, null));
  }

  private static <T> T decodeOr(
      Function<String, byte[]> lastHeader, HeaderCodec.Header<T> header, T absent) {
    byte[] value = lastHeader.apply(header.name());
    return value == null ? absent : header.decode(value);
  }
}
