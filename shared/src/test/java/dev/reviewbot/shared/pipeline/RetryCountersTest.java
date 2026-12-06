package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.headers.HeaderCodec;
import dev.reviewbot.shared.headers.HeaderDecodeException;

class RetryCountersTest {

  private static final Instant DEFERRED = Instant.parse("2026-07-05T10:00:00Z");

  @Test
  void aFirstDeliveryWithoutHeadersStartsFromNothing() {
    assertThat(RetryCounters.fromHeaders(name -> null)).isEqualTo(RetryCounters.NONE);
  }

  @Test
  void aRetryHopSeedsEveryCounterFromItsHeaders() {
    Map<String, byte[]> headers =
        Map.of(
            HeaderCodec.ERROR_ATTEMPTS.name(), HeaderCodec.ERROR_ATTEMPTS.encode(3),
            HeaderCodec.DEFER_ATTEMPTS.name(), HeaderCodec.DEFER_ATTEMPTS.encode(2),
            HeaderCodec.FIRST_DEFERRED_AT.name(), HeaderCodec.FIRST_DEFERRED_AT.encode(DEFERRED));

    assertThat(RetryCounters.fromHeaders(headers::get))
        .isEqualTo(new RetryCounters(3, 2, DEFERRED));
  }

  @Test
  void aHopThatNeverDeferredHasNoDeferClock() {
    Map<String, byte[]> headers =
        Map.of(HeaderCodec.ERROR_ATTEMPTS.name(), HeaderCodec.ERROR_ATTEMPTS.encode(1));

    assertThat(RetryCounters.fromHeaders(headers::get)).isEqualTo(new RetryCounters(1, 0, null));
  }

  @Test
  void aMalformedHeaderIsAHeaderFailureNotADefault() {
    Map<String, byte[]> headers =
        Map.of(HeaderCodec.ERROR_ATTEMPTS.name(), "three".getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> RetryCounters.fromHeaders(headers::get))
        .isInstanceOf(HeaderDecodeException.class);
  }

  @Test
  void negativeCountersAreRejected() {
    assertThatThrownBy(() -> new RetryCounters(-1, 0, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RetryCounters(0, -1, null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
