package dev.reviewbot.shared.pipeline;

import java.time.Duration;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * V-2 (§17 row 37): a §7.2 hop must land before its record completes (I9). The drainer completes a
 * record whether its handler returns or throws, so giving up here would lose the event.
 */
public final class LandingProducer {

  private static final Logger LOG = LoggerFactory.getLogger(LandingProducer.class);

  /**
   * Waits between attempts; replaceable so tests do not wait in real time.
   */
  @FunctionalInterface
  public interface Sleeper {
    void sleep(Duration duration) throws InterruptedException;
  }

  private final HopProducer producer;
  private final Duration firstDelay;
  private final Duration maxDelay;
  private final Sleeper sleeper;
  private final OutcomeMetrics metrics;

  public LandingProducer(
      HopProducer producer,
      Duration firstDelay,
      Duration maxDelay,
      Sleeper sleeper,
      OutcomeMetrics metrics) {
    this.producer = Objects.requireNonNull(producer, "producer");
    this.firstDelay = Objects.requireNonNull(firstDelay, "firstDelay");
    this.maxDelay = Objects.requireNonNull(maxDelay, "maxDelay");
    this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    this.metrics = Objects.requireNonNull(metrics, "metrics");
  }

  /** Returns only once the broker acked {@code record}; throws only when interrupted (shutdown). */
  public void produceUntilLanded(HopRecord record) {
    Duration wait = firstDelay;
    while (true) {
      try {
        producer.produce(record);
        return;
      } catch (RuntimeException notLanded) {
        metrics.handlerProduceFailure(record.topic());
        LOG.warn("hop not landed, retrying in {}: {}", wait, record, notLanded);
      }
      pause(wait, record);
      wait = doubledUpTo(maxDelay, wait);
    }
  }

  private void pause(Duration wait, HopRecord record) {
    try {
      sleeper.sleep(wait);
    } catch (InterruptedException shutdown) {
      Thread.currentThread().interrupt();
      throw new HopProduceException("gave up on an unsent hop at shutdown: " + record, shutdown);
    }
  }

  private static Duration doubledUpTo(Duration cap, Duration wait) {
    Duration doubled = wait.multipliedBy(2);
    return doubled.compareTo(cap) > 0 ? cap : doubled;
  }
}
