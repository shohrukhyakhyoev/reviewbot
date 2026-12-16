package dev.reviewbot.shared.pipeline;

/** Produces one hop record and returns only once the broker acknowledged it; otherwise throws. */
@FunctionalInterface
public interface HopProducer {

  void produce(HopRecord record);
}
