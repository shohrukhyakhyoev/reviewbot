package dev.reviewbot.worker.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class WorkerPropertiesTest {

  private static final String REDIS_URL = "redis://localhost:6379";

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "  "})
  void aMissingBootstrapServerListFailsStartupNamingTheEnvVariable(String servers) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new WorkerProperties(servers, REDIS_URL, true))
        .withMessageContaining("KAFKA_BOOTSTRAP_SERVERS");
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "  "})
  void aMissingRedisUrlFailsStartupNamingTheEnvVariable(String redisUrl) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new WorkerProperties("localhost:9092", redisUrl, true))
        .withMessageContaining("REDIS_URL");
  }

  /** The client connects lazily, so a bad address would only surface with the first event. */
  @ParameterizedTest
  @ValueSource(strings = {"localhost:6379", "http://localhost:6379", "redis"})
  void aRedisUrlWithoutItsSchemeFailsStartup(String redisUrl) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new WorkerProperties("localhost:9092", redisUrl, true))
        .withMessageContaining("redis://");
  }

  @Test
  void theRedisUrlIsNeverPrintedBecauseItMayCarryAPassword() {
    WorkerProperties properties =
        new WorkerProperties("localhost:9092", "redis://:s3cret@redis:6379", true);

    assertThat(properties.toString()).doesNotContain("s3cret").contains("localhost:9092");
  }
}
