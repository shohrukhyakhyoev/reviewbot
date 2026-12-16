package dev.reviewbot.shared.kafka;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;

import dev.reviewbot.shared.pipeline.HopProduceException;
import dev.reviewbot.shared.pipeline.HopProducer;
import dev.reviewbot.shared.pipeline.HopRecord;

/** {@link HopProducer} on a shared Kafka producer: one record, waited for until acked. */
public final class KafkaHopProducer implements HopProducer {

  private final Producer<String, byte[]> producer;
  private final Duration ackTimeout;

  public KafkaHopProducer(Producer<String, byte[]> producer, Duration ackTimeout) {
    this.producer = Objects.requireNonNull(producer, "producer");
    this.ackTimeout = Objects.requireNonNull(ackTimeout, "ackTimeout");
  }

  @Override
  public void produce(HopRecord record) {
    var kafkaRecord = new ProducerRecord<>(record.topic(), record.key(), record.value());
    record.headers().forEach((name, value) -> kafkaRecord.headers().add(name, value));
    // One deadline for send() (it may block up to max.block.ms) and the ack together (ADR 0001).
    long deadline = System.nanoTime() + ackTimeout.toNanos();
    try {
      var ack = producer.send(kafkaRecord);
      ack.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
    } catch (ExecutionException e) {
      throw new HopProduceException("not acked: " + record, e.getCause());
    } catch (TimeoutException e) {
      throw new HopProduceException("no ack within " + ackTimeout + ": " + record, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new HopProduceException("interrupted waiting for the ack: " + record, e);
    } catch (RuntimeException e) {
      // send() itself throws for some failures (serialization, buffer full past max.block.ms).
      throw new HopProduceException("send failed: " + record, e);
    }
  }
}
