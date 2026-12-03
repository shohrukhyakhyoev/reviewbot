package dev.reviewbot.shared.anthropic;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import dev.reviewbot.shared.crypto.FakeKmsKeyProvider;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.FailureClassifier;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.review.Diff;
import dev.reviewbot.shared.review.DiffFile;
import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.Review;
import dev.reviewbot.shared.review.ReviewContext;
import dev.reviewbot.shared.review.Severity;

class AnthropicReviewGeneratorTest {

  private static final long ACME = 42L;
  private static final long GLOBEX = 43L;
  private static final String KEY = "sk-ant-ACME-0123456789";
  private static final Diff DIFF =
      new Diff(List.of(new DiffFile("src/Pay.java", "+int total = price + tax;", "modified")));
  private static final ReviewContext ACME_PR =
      new ReviewContext(new PrKey(ACME, "acme/shop", 7), null, "abc123", 1);
  private static final ModelRef MODEL = new ModelRef("claude-sonnet-4-6");

  @RegisterExtension
  static final WireMockExtension ANTHROPIC =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort())
          .build();

  private final FakeKmsKeyProvider kms = new FakeKmsKeyProvider();
  private final KeyCryptoService crypto = new KeyCryptoService(kms);
  private final FakeInstallationsTable table = new FakeInstallationsTable();
  private final RecordingDecorator breaker = new RecordingDecorator();

  @Test
  void aWorkingKeyGivesTheParsedReview() {
    table.store(crypto.encrypt(ACME, KEY, 1));
    claudeAnswers(200, "end_turn", oneFinding());

    Review review = acmesGenerator().generate(DIFF, ACME_PR, MODEL);

    assertThat(review.findings())
        .containsExactly(new Finding("src/Pay.java", "tax added twice", Severity.MAJOR, "why"));
    ANTHROPIC.verify(
        postRequestedFor(urlPathEqualTo("/v1/messages"))
            .withHeader("Authorization", equalTo("Bearer " + KEY)));
  }

  @Test
  void withNoStoredKeyTheReviewFailsAndNothingIsSent() {
    Throwable e = catchThrowable(() -> acmesGenerator().generate(DIFF, ACME_PR, MODEL));

    assertThat(FailureClassifier.classify(e))
        .isInstanceOfSatisfying(
            Outcome.Terminal.class,
            terminal ->
                assertThat(terminal.failureClass())
                    .isEqualTo(FailureClass.MISSING_OR_INVALID_API_KEY));
    assertNothingWasSent();
  }

  @Test
  void aDatabaseOutageParksOnPostgres() {
    table.goDown();

    Throwable e = catchThrowable(() -> acmesGenerator().generate(DIFF, ACME_PR, MODEL));

    assertThat(FailureClassifier.classify(e)).isEqualTo(new Outcome.BreakerParked(Dependency.POSTGRES));
    assertNothingWasSent();
  }

  // KMS and Postgres have their own outcomes; a KMS outage counted by the Anthropic breaker would
  // open it for every installation although Anthropic is fine.
  @Test
  void aKmsOutageParksOnKmsAndNeverReachesTheAnthropicBreaker() {
    table.store(crypto.encrypt(ACME, KEY, 1));
    kms.goDown();

    Throwable e = catchThrowable(() -> acmesGenerator().generate(DIFF, ACME_PR, MODEL));

    assertThat(FailureClassifier.classify(e)).isEqualTo(new Outcome.BreakerParked(Dependency.KMS));
    assertNothingWasSent();
  }

  @Test
  void anAnthropicOutageGoesThroughTheBreakerAndIsRetried() {
    table.store(crypto.encrypt(ACME, KEY, 1));
    ANTHROPIC.stubFor(post(urlPathEqualTo("/v1/messages")).willReturn(aResponse().withStatus(500)));

    Throwable e = catchThrowable(() -> acmesGenerator().generate(DIFF, ACME_PR, MODEL));

    assertThat(FailureClassifier.classify(e)).isInstanceOf(Outcome.Transient.class);
    assertThat(breaker.results).containsExactly("failed");
  }

  // The call itself worked; a breaker that counted bad content would open on a model quirk.
  @Test
  void anUnusableAnswerFailsTheReviewButIsAWorkingCallForTheBreaker() {
    table.store(crypto.encrypt(ACME, KEY, 1));
    claudeAnswers(200, "end_turn", "this is not JSON");

    Throwable e = catchThrowable(() -> acmesGenerator().generate(DIFF, ACME_PR, MODEL));

    assertThat(FailureClassifier.classify(e))
        .isInstanceOfSatisfying(
            Outcome.Terminal.class,
            terminal -> assertThat(terminal.failureClass()).isEqualTo(FailureClass.LLM_REQUEST));
    assertThat(breaker.results).containsExactly("returned");
  }

  // Acme's generator must never spend Acme's key on Globex's PR.
  @Test
  void aPrOfAnotherInstallationIsRefusedBeforeTheKeyIsDecrypted() {
    table.store(crypto.encrypt(ACME, KEY, 1));
    ReviewContext globexPr = new ReviewContext(new PrKey(GLOBEX, "globex/app", 3), null, "def456", 1);

    Throwable e = catchThrowable(() -> acmesGenerator().generate(DIFF, globexPr, MODEL));

    assertThat(e).isInstanceOf(IllegalArgumentException.class);
    assertThat(kms.decryptCalls()).isZero();
    assertNothingWasSent();
  }

  @Test
  void theKeyIsDecryptedForEveryCallAndNeverKept() {
    table.store(crypto.encrypt(ACME, KEY, 1));
    claudeAnswers(200, "end_turn", oneFinding());
    AnthropicReviewGenerator generator = acmesGenerator();

    generator.generate(DIFF, ACME_PR, MODEL);
    generator.generate(DIFF, ACME_PR, MODEL);

    assertThat(kms.decryptCalls()).isEqualTo(2);
  }

  private AnthropicReviewGenerator acmesGenerator() {
    return new AnthropicReviewGenerator(
        ACME,
        new InstallationRepository(table),
        crypto,
        new ReviewPromptBuilder(),
        new AnthropicMessagesClient(ANTHROPIC.baseUrl(), Duration.ofSeconds(10), Clock.systemUTC()),
        breaker);
  }

  private void assertNothingWasSent() {
    assertThat(ANTHROPIC.findAll(postRequestedFor(urlPathEqualTo("/v1/messages")))).isEmpty();
    assertThat(breaker.results).isEmpty();
  }

  private static String oneFinding() {
    return json(
        Map.of(
            "findings",
            List.of(
                Map.of(
                    "file", "src/Pay.java",
                    "summary", "tax added twice",
                    "severity", "MAJOR",
                    "detail", "why"))));
  }

  private static void claudeAnswers(int status, String stopReason, String text) {
    String body =
        json(
            Map.of(
                "id", "msg_1",
                "type", "message",
                "role", "assistant",
                "model", "claude-sonnet-4-6",
                "content", List.of(Map.of("type", "text", "text", text)),
                "stop_reason", stopReason,
                "usage", Map.of("input_tokens", 1, "output_tokens", 1)));
    ANTHROPIC.stubFor(
        post(urlPathEqualTo("/v1/messages"))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader("Content-Type", "application/json")
                    .withBody(body)));
  }

  private static String json(Object value) {
    try {
      return new ObjectMapper().writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }
}
