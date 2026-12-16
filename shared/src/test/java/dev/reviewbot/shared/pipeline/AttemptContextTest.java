package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.headers.HeaderCodec;

class AttemptContextTest {

  // NO_HEADER = a first delivery; an unknown class counts so a garbled header never buys retries.
  @ParameterizedTest
  @CsvSource({
    "NO_HEADER, false",
    "GITHUB_UNAVAILABLE, true",
    "LOCK_HELD, false",
    "BREAKER_PARKED, false",
    "NOT_A_CLASS, true"
  })
  void anErrorHopIsReadFromTheLastHopsClass(String failureClass, boolean afterAnErrorHop) {
    var headers = new RecordHeaders();
    if (!failureClass.equals("NO_HEADER")) {
      headers.add(HeaderCodec.FAILURE_CLASS.name(), HeaderCodec.FAILURE_CLASS.encode(failureClass));
    }
    var record =
        new ConsumerRecord<>(
            Topics.REVIEW_RETRY, 0, 3L, 0L, TimestampType.CREATE_TIME, -1, -1, "k",
            "{}".getBytes(StandardCharsets.UTF_8), headers, Optional.<Integer>empty());

    assertThat(AttemptContext.fromRecord(record, RepoConfig.DEFAULTS).afterAnErrorHop())
        .isEqualTo(afterAnErrorHop);
  }

  // A record with no header and no broker timestamp (-1) must still yield an encodable instant.
  @Test
  void aRecordWithNoTimestampAnywhereStartsAtTheEpoch() {
    var record =
        new ConsumerRecord<>(Topics.REVIEW_REQUESTED, 0, 3L, "k", "{}".getBytes(StandardCharsets.UTF_8));

    AttemptContext ctx = AttemptContext.fromRecord(record, RepoConfig.DEFAULTS);

    assertThat(ctx.firstReceivedAt()).isEqualTo(Instant.EPOCH);
    assertThat(HeaderCodec.FIRST_RECEIVED_AT.encode(ctx.firstReceivedAt())).isNotEmpty();
  }
}
