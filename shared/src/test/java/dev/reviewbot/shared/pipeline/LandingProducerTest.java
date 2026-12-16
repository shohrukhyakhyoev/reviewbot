package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.config.Topics;

class LandingProducerTest {

  private static final HopRecord RECORD =
      new HopRecord(
          Topics.REVIEW_RETRY, "12345:acme/app:17", Map.of(), "{}".getBytes(StandardCharsets.UTF_8));
  private static final Duration FIRST = Duration.ofMillis(100);
  private static final Duration MAX = Duration.ofMillis(300);

  private final RecordingOutcomeMetrics metrics = new RecordingOutcomeMetrics();
  private final List<Duration> waits = new ArrayList<>();
  private final AtomicInteger tries = new AtomicInteger();

  @AfterEach
  void clearInterrupt() {
    Thread.interrupted();
  }

  @Test
  void aFirstTryThatLandsNeitherWaitsNorAlerts() {
    landing(failingTimes(0)).produceUntilLanded(RECORD);

    assertThat(tries).hasValue(1);
    assertThat(waits).isEmpty();
    assertThat(metrics.produceFailures).isEmpty();
  }

  @Test
  void itKeepsTryingUntilTheRecordLandsAndAlertsOnEveryFailure() {
    landing(failingTimes(3)).produceUntilLanded(RECORD);

    assertThat(tries).hasValue(4);
    assertThat(metrics.produceFailures)
        .containsExactly(Topics.REVIEW_RETRY, Topics.REVIEW_RETRY, Topics.REVIEW_RETRY);
  }

  @Test
  void theWaitDoublesFromTheFirstDelay() {
    landing(failingTimes(2)).produceUntilLanded(RECORD);

    assertThat(waits).containsExactly(Duration.ofMillis(100), Duration.ofMillis(200));
  }

  // A fixed short wait hammers a sick broker; an uncapped one sleeps long after it is back.
  @Test
  void theWaitStopsGrowingAtTheCap() {
    landing(failingTimes(5)).produceUntilLanded(RECORD);

    assertThat(waits)
        .containsExactly(
            Duration.ofMillis(100),
            Duration.ofMillis(200),
            Duration.ofMillis(300),
            Duration.ofMillis(300),
            Duration.ofMillis(300));
  }

  // Not only the broker's own errors: returning on any failure would complete an unsent record.
  @Test
  void anyFailureOfTheSendIsRetried() {
    HopProducer buggyOnce =
        record -> {
          if (tries.incrementAndGet() == 1) {
            throw new IllegalStateException("producer closed");
          }
        };

    landing(buggyOnce).produceUntilLanded(RECORD);

    assertThat(tries).hasValue(2);
  }

  // Shutdown: stop trying, never return as if sent, and keep the flag for whoever stops the thread.
  @Test
  void anInterruptWhileWaitingStopsTryingAndThrowsWithTheFlagKept() {
    var producer =
        new LandingProducer(
            failingTimes(Integer.MAX_VALUE),
            FIRST,
            MAX,
            delay -> {
              throw new InterruptedException("shutting down");
            },
            metrics);

    assertThatThrownBy(() -> producer.produceUntilLanded(RECORD))
        .isInstanceOf(HopProduceException.class);
    assertThat(tries).hasValue(1);
    assertThat(Thread.currentThread().isInterrupted()).isTrue();
  }

  private LandingProducer landing(HopProducer producer) {
    return new LandingProducer(producer, FIRST, MAX, waits::add, metrics);
  }

  private HopProducer failingTimes(int failures) {
    return record -> {
      if (tries.incrementAndGet() <= failures) {
        throw new HopProduceException("broker down", null);
      }
    };
  }
}
