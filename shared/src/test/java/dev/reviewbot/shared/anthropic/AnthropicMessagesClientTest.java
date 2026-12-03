package dev.reviewbot.shared.anthropic;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.ProviderError;
import dev.reviewbot.shared.failure.ReviewFailureException;
import dev.reviewbot.shared.review.ModelRef;

class AnthropicMessagesClientTest {

  private static final String KEY = "sk-ant-SECRET-0123456789";
  private static final String DIFF = "+int diffMarker = 42;";
  private static final ReviewPrompt PROMPT = new ReviewPrompt("be a reviewer", DIFF);
  private static final ModelRef MODEL = new ModelRef("claude-sonnet-4-6");
  private static final Instant NOW = Instant.parse("2026-11-30T03:00:00Z");
  private static final String OK_BODY =
      """
      {"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-4-6",
       "content":[{"type":"text","text":"{\\"findings\\":[]}"}],
       "stop_reason":"end_turn","stop_sequence":null,
       "usage":{"input_tokens":1,"output_tokens":1}}
      """;

  @RegisterExtension
  static final WireMockExtension ANTHROPIC =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort())
          .build();

  private final AnthropicMessagesClient client = clientWithTimeout(Duration.ofSeconds(10));

  @Test
  void theReviewClientsTotalBudgetIsTheConfigured120Seconds() {
    ReviewbotProperties defaults =
        new Binder(new MapConfigurationPropertySource(Map.of()))
            .bindOrCreate("reviewbot", ReviewbotProperties.class);

    AnthropicMessagesClient reviews =
        AnthropicMessagesClient.forReviews(ANTHROPIC.baseUrl(), defaults.timeouts(), Clock.systemUTC());

    assertThat(reviews.timeout()).isEqualTo(Duration.ofSeconds(120));
  }

  @Test
  void sendsTheKeyTheModelThePromptAndTheFindingsSchema() {
    answer(json(200, OK_BODY));

    Completion completion = client.send(KEY, PROMPT, MODEL);

    assertThat(completion.text()).isEqualTo("{\"findings\":[]}");
    assertThat(completion.stopReason()).isEqualTo("end_turn");
    ANTHROPIC.verify(
        postRequestedFor(urlPathEqualTo("/v1/messages"))
            .withHeader("Authorization", equalTo("Bearer " + KEY))
            .withRequestBody(matchingJsonPath("$.model", equalTo("claude-sonnet-4-6")))
            .withRequestBody(matchingJsonPath("$.system", equalTo("be a reviewer")))
            .withRequestBody(matchingJsonPath("$.messages[0].content", equalTo(DIFF)))
            .withRequestBody(
                matchingJsonPath("$.output_config.format.type", equalTo("json_schema")))
            .withRequestBody(
                matchingJsonPath(
                    "$.output_config.format.schema.properties.findings.items.required.length()",
                    equalTo("4"))));
  }

  @ParameterizedTest
  @CsvSource({
    "400, LLM_REQUEST",
    "401, MISSING_OR_INVALID_API_KEY",
    "403, MISSING_OR_INVALID_API_KEY",
    "404, LLM_REQUEST",
    "413, UNCLASSIFIED",
    "422, UNCLASSIFIED",
    "429, PROVIDER_THROTTLE",
    "500, ANTHROPIC_UNAVAILABLE",
    "503, ANTHROPIC_UNAVAILABLE",
    "529, ANTHROPIC_UNAVAILABLE"
  })
  void everyErrorStatusHasOneClassAndIsSentOnce(int status, String failureClass) {
    answer(json(status, "{\"type\":\"error\",\"error\":{\"type\":\"x\",\"message\":\"m\"}}"));

    assertThat(failure().failureClass()).isEqualTo(FailureClass.parse(failureClass));
    ANTHROPIC.verify(1, postRequestedFor(urlPathEqualTo("/v1/messages")));
  }

  @Test
  void aThrottleCarriesItsRetryAfter() {
    answer(json(429, "{}").withHeader("Retry-After", "90"));

    DeferReviewException e = (DeferReviewException) failure();

    assertThat(e.notBefore()).hasValue(NOW.plusSeconds(90));
  }

  @Test
  void aNonJsonErrorBodyKeepsItsStatus() {
    answer(aResponse().withStatus(502).withBody("<html>bad gateway</html>"));

    assertThat(failure().failureClass()).isEqualTo(FailureClass.ANTHROPIC_UNAVAILABLE);
  }

  @ParameterizedTest
  @ValueSource(strings = {"<html>hello</html>", "", "{\"content\":"})
  void aSuccessThatIsNotAMessageIsAnLlmRequestFailure(String body) {
    answer(json(200, body));

    assertThat(failure().failureClass()).isEqualTo(FailureClass.LLM_REQUEST);
  }

  @Test
  void aSuccessWhoseFieldsAreMissingIsAnLlmRequestFailure() {
    answer(json(200, "{}"));

    assertThat(failure().failureClass()).isEqualTo(FailureClass.LLM_REQUEST);
  }

  @ParameterizedTest
  @ValueSource(strings = {"CONNECTION_RESET_BY_PEER", "EMPTY_RESPONSE", "MALFORMED_RESPONSE_CHUNK"})
  void aBrokenConnectionIsAnOutage(String fault) {
    answer(aResponse().withFault(Fault.valueOf(fault)));

    assertThat(failure().failureClass()).isEqualTo(FailureClass.ANTHROPIC_UNAVAILABLE);
  }

  @Test
  void aServerThatNeverAnswersIsCutOffAtTheBudget() {
    answer(json(200, OK_BODY).withFixedDelay(5_000));

    assertCutOffAtBudget();
  }

  @Test
  void theBudgetIsTotalSoASlowBodyCannotStretchIt() {
    answer(json(200, OK_BODY).withChunkedDribbleDelay(50, 5_000));

    assertCutOffAtBudget();
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 500})
  void anEchoedKeyIsRedactedEverywhere(int status) {
    answer(json(status, "{\"error\":{\"message\":\"invalid x-api-key: " + KEY + "\"}}"));

    ReviewFailureException e = failure();

    assertThat(stackTrace(e)).doesNotContain(KEY);
    assertThat(e.providerError().map(ProviderError::bodySnippet).orElseThrow())
        .doesNotContain(KEY)
        .contains("[redacted]");
  }

  @ParameterizedTest
  @ValueSource(strings = {"sk-ant-SECRET\n", "sk-ant-SECRETé", "sk ant SECRET", ""})
  void aKeyThatCannotBeAHeaderIsRefusedWithoutBeingQuotedOrSent(String badKey) {
    ReviewFailureException e =
        catchThrowableOfType(
            () -> client.send(badKey, PROMPT, MODEL), ReviewFailureException.class);

    assertThat(e.failureClass()).isEqualTo(FailureClass.MISSING_OR_INVALID_API_KEY);
    assertThat(stackTrace(e)).doesNotContain("SECRET");
    ANTHROPIC.verify(0, postRequestedFor(urlPathEqualTo("/v1/messages")));
  }

  @Test
  void nothingIsPrintedOnSuccessOrFailure() {
    ByteArrayOutputStream printed = new ByteArrayOutputStream();
    PrintStream out = System.out;
    PrintStream err = System.err;
    PrintStream capture = new PrintStream(printed, true, StandardCharsets.UTF_8);
    System.setOut(capture);
    System.setErr(capture);
    try {
      answer(json(200, OK_BODY));
      client.send(KEY, PROMPT, MODEL);
      answer(json(500, "{}"));
      failure();
    } finally {
      System.setOut(out);
      System.setErr(err);
    }

    assertThat(printed.toString(StandardCharsets.UTF_8)).doesNotContain(KEY).doesNotContain(DIFF);
  }

  private void assertCutOffAtBudget() {
    long start = System.nanoTime();
    ReviewFailureException e =
        catchThrowableOfType(
            () -> clientWithTimeout(Duration.ofSeconds(1)).send(KEY, PROMPT, MODEL),
            ReviewFailureException.class);
    Duration took = Duration.ofNanos(System.nanoTime() - start);

    assertThat(e.failureClass()).isEqualTo(FailureClass.ANTHROPIC_UNAVAILABLE);
    assertThat(took).isBetween(Duration.ofMillis(900), Duration.ofSeconds(4));
  }

  private ReviewFailureException failure() {
    return catchThrowableOfType(
        () -> client.send(KEY, PROMPT, MODEL), ReviewFailureException.class);
  }

  private static AnthropicMessagesClient clientWithTimeout(Duration timeout) {
    return new AnthropicMessagesClient(
        ANTHROPIC.baseUrl(), timeout, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static void answer(ResponseDefinitionBuilder response) {
    ANTHROPIC.stubFor(post(urlPathEqualTo("/v1/messages")).willReturn(response));
  }

  private static ResponseDefinitionBuilder json(int status, String body) {
    return aResponse()
        .withStatus(status)
        .withHeader("Content-Type", "application/json")
        .withBody(body);
  }

  private static String stackTrace(Throwable t) {
    StringWriter text = new StringWriter();
    t.printStackTrace(new PrintWriter(text));
    return text.toString();
  }
}
