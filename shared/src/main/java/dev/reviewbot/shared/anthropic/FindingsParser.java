package dev.reviewbot.shared.anthropic;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.review.Review;
import dev.reviewbot.shared.review.Severity;

/** Turns the model's answer into a {@link Review}; anything unusable is {@code LLM_REQUEST}. */
final class FindingsParser {

  private static final Logger log = LoggerFactory.getLogger(FindingsParser.class);

  private static final ObjectMapper MAPPER =
      new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  Review parse(Completion completion) {
    if (!completion.stopReason().equals("end_turn")) {
      throw unusable("stop reason " + completion.stopReason());
    }
    JsonNode findings = readTree(completion.text()).path("findings");
    if (!findings.isArray()) {
      throw unusable("no findings array");
    }
    return new Review(usableFindings(findings));
  }

  private static List<Finding> usableFindings(JsonNode findings) {
    List<Finding> usable = new ArrayList<>();
    findings.forEach(node -> toFinding(node).ifPresent(usable::add));
    int dropped = findings.size() - usable.size();
    // Posting "no significant issues" when the model did report some would be a false all-clear.
    if (usable.isEmpty() && dropped > 0) {
      throw unusable("none of " + dropped + " findings is usable");
    }
    if (dropped > 0) {
      log.warn("dropped {} of {} findings with missing or invalid fields", dropped, findings.size());
    }
    return usable;
  }

  private static Optional<Finding> toFinding(JsonNode node) {
    try {
      return Optional.of(
          new Finding(
              node.path("file").textValue(),
              node.path("summary").textValue(),
              Severity.valueOf(node.path("severity").asText()),
              node.path("detail").textValue()));
    } catch (IllegalArgumentException invalidField) {
      return Optional.empty();
    }
  }

  // No cause: Jackson's message quotes the text it failed on (S-4).
  private static JsonNode readTree(String text) {
    try {
      return MAPPER.readTree(text);
    } catch (JsonProcessingException e) {
      throw unusable("not JSON");
    }
  }

  private static TerminalReviewException unusable(String reason) {
    return new TerminalReviewException(
        FailureClass.LLM_REQUEST, "unusable Anthropic answer: " + reason);
  }
}
