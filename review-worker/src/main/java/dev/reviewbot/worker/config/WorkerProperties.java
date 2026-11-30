package dev.reviewbot.worker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Deployment settings of the review worker ({@code reviewbot.worker.*}). */
@ConfigurationProperties("reviewbot.worker")
public record WorkerProperties(
    @DefaultValue("localhost:9092") String kafkaBootstrapServers,
    @DefaultValue("redis://localhost:6379") String redisUrl,
    @DefaultValue("true") boolean engineAutostart) {

  public WorkerProperties {
    if (kafkaBootstrapServers == null || kafkaBootstrapServers.isBlank()) {
      throw new IllegalArgumentException(
          "reviewbot.worker.kafka-bootstrap-servers must be set (env KAFKA_BOOTSTRAP_SERVERS)");
    }
    if (redisUrl == null || redisUrl.isBlank()) {
      throw new IllegalArgumentException("reviewbot.worker.redis-url must be set (env REDIS_URL)");
    }
    if (!redisUrl.startsWith("redis://") && !redisUrl.startsWith("rediss://")) {
      throw new IllegalArgumentException(
          "reviewbot.worker.redis-url must start with redis:// or rediss:// (env REDIS_URL)");
    }
  }

  // redisUrl is left out: it may carry a password (redis://:pw@host).
  @Override
  public String toString() {
    return "WorkerProperties[kafkaBootstrapServers="
        + kafkaBootstrapServers
        + ", engineAutostart="
        + engineAutostart
        + "]";
  }
}
