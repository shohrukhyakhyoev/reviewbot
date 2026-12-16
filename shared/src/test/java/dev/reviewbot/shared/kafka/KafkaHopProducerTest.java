package dev.reviewbot.shared.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.pipeline.HopProduceException;
import dev.reviewbot.shared.pipeline.HopRecord;

class KafkaHopProducerTest {

  private static final HopRecord RECORD =
      new HopRecord(
          "pr.review.retry",
          "12345:acme/app:17",
          Map.of("failure_class", "LOCK_HELD".getBytes(StandardCharsets.UTF_8)),
          "{}".getBytes(StandardCharsets.UTF_8));

  @Test
  void anAckedRecordCarriesTopicKeyHeadersAndBytes() {
    var mock = new MockProducer<>(true, new StringSerializer(), new ByteArraySerializer());

    new KafkaHopProducer(mock, Duration.ofSeconds(1)).produce(RECORD);

    var sent = mock.history().getFirst();
    assertThat(sent.topic()).isEqualTo("pr.review.retry");
    assertThat(sent.key()).isEqualTo("12345:acme/app:17");
    assertThat(sent.value()).isEqualTo(RECORD.value());
    assertThat(sent.headers().lastHeader("failure_class").value())
        .isEqualTo("LOCK_HELD".getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void aRejectedRecordThrows() {
    var mock = new MockProducer<>(false, new StringSerializer(), new ByteArraySerializer());
    var producer = new KafkaHopProducer(mock, Duration.ofSeconds(1));
    Thread.ofVirtual().start(() -> {
      while (!mock.errorNext(new RuntimeException("broker said no"))) {
        Thread.onSpinWait();
      }
    });

    assertThatThrownBy(() -> producer.produce(RECORD)).isInstanceOf(HopProduceException.class);
  }

  @Test
  void noAckInTimeThrows() {
    var mock = new MockProducer<>(false, new StringSerializer(), new ByteArraySerializer());

    assertThatThrownBy(() -> new KafkaHopProducer(mock, Duration.ofMillis(50)).produce(RECORD))
        .isInstanceOf(HopProduceException.class)
        .hasMessageContaining("no ack");
  }

  @Test
  void anInterruptKeepsTheFlagAndThrows() {
    var mock = new MockProducer<>(false, new StringSerializer(), new ByteArraySerializer());
    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> new KafkaHopProducer(mock, Duration.ofSeconds(5)).produce(RECORD))
          .isInstanceOf(HopProduceException.class);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }
}
