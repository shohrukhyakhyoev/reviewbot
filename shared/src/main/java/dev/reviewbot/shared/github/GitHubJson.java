package dev.reviewbot.shared.github;

import java.time.Instant;
import java.time.format.DateTimeParseException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;

/** Reads GitHub's 2xx bodies; an unreadable one is a contract break (UNCLASSIFIED), not an outage. */
final class GitHubJson {

  private static final ObjectMapper MAPPER =
      new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

  private GitHubJson() {}

  static JsonNode read(String body) {
    try {
      return MAPPER.readTree(body);
    } catch (JsonProcessingException e) {
      throw unreadable("is not JSON");
    }
  }

  static JsonNode array(String body) {
    JsonNode node = read(body);
    if (!node.isArray()) {
      throw unreadable("is not a JSON array");
    }
    return node;
  }

  static String write(Object value) {
    try {
      return MAPPER.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("cannot write a GitHub request body", e);
    }
  }

  /** Absent is unreadable, never an empty list: a missing list is not "nothing there". */
  static JsonNode arrayAt(JsonNode node, String pointer) {
    JsonNode field = node.at(pointer);
    if (!field.isArray()) {
      throw unreadable("lacks " + pointer);
    }
    return field;
  }

  static String text(JsonNode node, String pointer) {
    JsonNode field = node.at(pointer);
    if (!field.isTextual() || field.asText().isBlank()) {
      throw unreadable("lacks " + pointer);
    }
    return field.asText();
  }

  static String textOrEmpty(JsonNode node, String pointer) {
    JsonNode field = node.at(pointer);
    return field.isTextual() ? field.asText() : "";
  }

  static String textOrNull(JsonNode node, String pointer) {
    JsonNode field = node.at(pointer);
    return field.isTextual() && !field.asText().isBlank() ? field.asText() : null;
  }

  static boolean bool(JsonNode node, String pointer) {
    JsonNode field = node.at(pointer);
    if (!field.isBoolean()) {
      throw unreadable("lacks " + pointer);
    }
    return field.booleanValue();
  }

  static long number(JsonNode node, String pointer) {
    JsonNode field = node.at(pointer);
    if (!field.isIntegralNumber()) {
      throw unreadable("lacks " + pointer);
    }
    return field.longValue();
  }

  static Instant instant(JsonNode node, String pointer) {
    try {
      return Instant.parse(text(node, pointer));
    } catch (DateTimeParseException e) {
      throw unreadable("has no timestamp at " + pointer);
    }
  }

  private static TerminalReviewException unreadable(String what) {
    return new TerminalReviewException(FailureClass.UNCLASSIFIED, "GitHub response " + what);
  }
}
