package dev.reviewbot.shared.pipeline;

import java.util.Map;
import java.util.Objects;

/** One record a §7.2 hop produces: to the retry topic or the DLQ. */
public record HopRecord(String topic, String key, Map<String, byte[]> headers, byte[] value) {

  public HopRecord {
    Objects.requireNonNull(topic, "topic");
    Objects.requireNonNull(key, "key");
    headers = Map.copyOf(headers);
    Objects.requireNonNull(value, "value");
  }

  @Override
  public String toString() {
    return "HopRecord[" + topic + ", key=" + key + ", bytes=" + value.length + "]";
  }
}
