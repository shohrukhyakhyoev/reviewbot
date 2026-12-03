package dev.reviewbot.shared.anthropic;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.LogLevel;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.*;
import com.fasterxml.jackson.core.JsonProcessingException;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.ProviderError;
import dev.reviewbot.shared.failure.ProviderError.Provider;
import dev.reviewbot.shared.failure.ProviderErrorClassifier;
import dev.reviewbot.shared.failure.ReviewFailureException;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.review.ModelRef;

/** One Messages API call; every failure leaves here as a classified exception without the key. */
public final class AnthropicMessagesClient {

  public static final String DEFAULT_BASE_URL = "https://api.anthropic.com";

  // The answer must finish inside the total timeout (§12, 120 s): a cap the model cannot reach in
  // time turns every long answer into a retried, billed timeout. Generation speed is unverified.
  private static final long MAX_TOKENS = 4_096;
  private static final JsonOutputFormat FINDINGS_FORMAT = findingsFormat();

  private final String baseUrl;
  private final Duration timeout;
  private final Clock clock;

  public AnthropicMessagesClient(String baseUrl, Duration timeout, Clock clock) {
    this.baseUrl = baseUrl;
    this.timeout = timeout;
    this.clock = clock;
  }

  /** The production client: its total budget is {@code reviewbot.timeouts.anthropic} (§12). */
  public static AnthropicMessagesClient forReviews(
      String baseUrl, ReviewbotProperties.Timeouts timeouts, Clock clock) {
    return new AnthropicMessagesClient(baseUrl, timeouts.anthropic(), clock);
  }

  Duration timeout() {
    return timeout;
  }

  Completion send(String apiKey, ReviewPrompt prompt, ModelRef model) {
    requireHeaderSafe(apiKey);
    // A client per call, so no pool or cached client outlives the call with the key in it.
    AnthropicClient client = newClient(apiKey);
    try {
      return toCompletion(client.messages().create(toParams(prompt, model)));
    } catch (AnthropicServiceException e) {
      throw classified(toProviderError(e, apiKey));
    } catch (AnthropicIoException e) {
      throw classified(ProviderError.noResponse(Provider.ANTHROPIC, e));
    } catch (AnthropicException e) {
      throw afterSuccessStatus(e);
    } finally {
      client.close();
    }
  }

  private AnthropicClient newClient(String apiKey) {
    return AnthropicOkHttpClient.builder()
        .baseUrl(baseUrl)
        .apiKey(apiKey)
        .timeout(timeout)
        // Outcomes drive retries (§7.2); an SDK retry would also outlive the §12 budget.
        .maxRetries(0)
        // Otherwise ANTHROPIC_LOG=debug would print request bodies (S-4).
        .logLevel(LogLevel.OFF)
        .build();
  }

  private static MessageCreateParams toParams(ReviewPrompt prompt, ModelRef model) {
    return MessageCreateParams.builder()
        .model(model.id())
        .maxTokens(MAX_TOKENS)
        .system(prompt.system())
        .addUserMessage(prompt.user())
        .outputConfig(OutputConfig.builder().format(FINDINGS_FORMAT).build())
        .build();
  }

  private static Completion toCompletion(Message message) {
    String text =
        message.content().stream()
            .flatMap(block -> block.text().stream())
            .map(TextBlock::text)
            .collect(Collectors.joining());
    return new Completion(text, message.stopReason().map(Object::toString).orElse("none"));
  }

  private ReviewFailureException classified(ProviderError error) {
    return ProviderErrorClassifier.toException(error, clock.instant());
  }

  // The SDK exception is not kept as a cause: its message is the raw body.
  private static ProviderError toProviderError(AnthropicServiceException e, String apiKey) {
    Map<String, String> headers = new HashMap<>();
    e.headers().names().forEach(name -> headers.put(name, e.headers().values(name).get(0)));
    String body = String.valueOf(e.body()).replace(apiKey, "[redacted]");
    return ProviderError.http(Provider.ANTHROPIC, e.statusCode(), headers, body);
  }

  /** A 2xx whose body broke off is an outage; one that arrived whole but is not a message is not. */
  private ReviewFailureException afterSuccessStatus(AnthropicException e) {
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof IOException && !(t instanceof JsonProcessingException)) {
        return classified(ProviderError.noResponse(Provider.ANTHROPIC, t));
      }
    }
    return new TerminalReviewException(FailureClass.LLM_REQUEST, "unreadable Anthropic response");
  }

  // Otherwise the HTTP client throws a bare IllegalArgumentException, retried as UNEXPECTED.
  private static void requireHeaderSafe(String apiKey) {
    if (apiKey.isEmpty() || apiKey.chars().anyMatch(c -> c <= ' ' || c >= 0x7F)) {
      throw new TerminalReviewException(
          FailureClass.MISSING_OR_INVALID_API_KEY, "API key is not a valid header value");
    }
  }

  private static JsonOutputFormat findingsFormat() {
    Map<String, Object> text = Map.of("type", "string");
    Map<String, Object> severity =
        Map.of("type", "string", "enum", List.of("CRITICAL", "MAJOR", "MINOR", "NIT"));
    Map<String, Object> finding =
        Map.of(
            "type", "object",
            "properties",
                Map.of("file", text, "summary", text, "severity", severity, "detail", text),
            "required", List.of("file", "summary", "severity", "detail"),
            "additionalProperties", false);
    Map<String, Object> findings = Map.of("type", "array", "items", finding);
    return JsonOutputFormat.builder()
        .schema(
            JsonOutputFormat.Schema.builder()
                .putAdditionalProperty("type", JsonValue.from("object"))
                .putAdditionalProperty("properties", JsonValue.from(Map.of("findings", findings)))
                .putAdditionalProperty("required", JsonValue.from(List.of("findings")))
                .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                .build())
        .build();
  }
}
