package dev.reviewbot.shared.anthropic;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

import dev.reviewbot.shared.crypto.FakeKmsKeyProvider;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.review.Diff;
import dev.reviewbot.shared.review.DiffFile;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.ReviewContext;

/** S-4: whatever happens in a review, no log line and no exception carries the key or the diff. */
class AnthropicLogHygieneTest {

  private static final long ACME = 42L;
  private static final String KEY = "sk-ant-ACME-0123456789";
  private static final String DIFF_MARKER = "diffMarker_secretBusinessLogic";
  private static final Diff DIFF =
      new Diff(List.of(new DiffFile("src/Pay.java", "+int " + DIFF_MARKER + " = 1;", "modified")));
  private static final ReviewContext ACME_PR =
      new ReviewContext(new PrKey(ACME, "acme/shop", 7), null, "abc123", 1);
  private static final ReviewContext GLOBEX_PR =
      new ReviewContext(new PrKey(43L, "globex/app", 3), null, "def456", 1);
  private static final String ECHO = "you sent " + KEY + " with " + DIFF_MARKER;

  @RegisterExtension
  static final WireMockExtension ANTHROPIC =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort())
          .build();

  private final FakeKmsKeyProvider kms = new FakeKmsKeyProvider();
  private final KeyCryptoService crypto = new KeyCryptoService(kms);
  private final FakeInstallationsTable table = new FakeInstallationsTable();
  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger root =
      ((LoggerContext) LoggerFactory.getILoggerFactory()).getLogger(Logger.ROOT_LOGGER_NAME);
  private Level rootLevel;

  record Scenario(String name, Consumer<AnthropicLogHygieneTest> setUp, ReviewContext pr) {
    @Override
    public String toString() {
      return name;
    }
  }

  static Stream<Arguments> everyWayAReviewCanEnd() {
    return Stream.of(
            new Scenario("success", t -> t.withKey().answer(200, ok("{\"findings\":[]}")), ACME_PR),
            new Scenario("no key stored", t -> {}, ACME_PR),
            new Scenario("database down", t -> t.table.goDown(), ACME_PR),
            new Scenario("KMS down", t -> t.withKey().kms.goDown(), ACME_PR),
            new Scenario("400 echoing the request", t -> t.withKey().answer(400, error(ECHO)), ACME_PR),
            new Scenario("401 echoing the key", t -> t.withKey().answer(401, error(ECHO)), ACME_PR),
            new Scenario("429 echoing the request", t -> t.withKey().answer(429, error(ECHO)), ACME_PR),
            new Scenario("500 echoing the request", t -> t.withKey().answer(500, error(ECHO)), ACME_PR),
            new Scenario("2xx answer echoing the diff", t -> t.withKey().answer(200, ok(ECHO)), ACME_PR),
            new Scenario("a key that is no header value", t -> t.withKey(KEY + "\n"), ACME_PR),
            new Scenario("another installation's PR", AnthropicLogHygieneTest::withKey, GLOBEX_PR))
        .map(Arguments::of);
  }

  @BeforeEach
  void captureEveryLogLine() {
    rootLevel = root.getLevel();
    root.setLevel(Level.TRACE);
    logs.start();
    root.addAppender(logs);
  }

  @AfterEach
  void stopCapturing() {
    root.detachAppender(logs);
    root.setLevel(rootLevel);
  }

  @ParameterizedTest
  @MethodSource("everyWayAReviewCanEnd")
  void neitherTheKeyNorTheDiffIsLoggedOrThrown(Scenario scenario) {
    scenario.setUp().accept(this);

    Throwable thrown = catchThrowable(() -> generator().generate(DIFF, scenario.pr(), MODEL));

    String everything = ourLogLines() + stackTrace(thrown);
    assertThat(everything).doesNotContain(KEY).doesNotContain(DIFF_MARKER);
  }

  private static final ModelRef MODEL = new ModelRef("claude-sonnet-4-6");

  private AnthropicLogHygieneTest withKey() {
    return withKey(KEY);
  }

  private AnthropicLogHygieneTest withKey(String apiKey) {
    table.store(crypto.encrypt(ACME, apiKey, 1));
    return this;
  }

  private AnthropicLogHygieneTest answer(int status, String body) {
    ANTHROPIC.stubFor(
        post(urlPathEqualTo("/v1/messages"))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader("Content-Type", "application/json")
                    .withHeader("retry-after", "30")
                    .withBody(body)));
    return this;
  }

  private AnthropicReviewGenerator generator() {
    return new AnthropicReviewGenerator(
        ACME,
        new InstallationRepository(table),
        crypto,
        new ReviewPromptBuilder(),
        new AnthropicMessagesClient(ANTHROPIC.baseUrl(), Duration.ofSeconds(10), Clock.systemUTC()),
        new RecordingDecorator());
  }

  // Only our code and the SDK: WireMock's own debug lines print the request it received.
  private String ourLogLines() {
    StringBuilder lines = new StringBuilder();
    for (ILoggingEvent event : logs.list) {
      if (event.getLoggerName().startsWith("dev.reviewbot") || event.getLoggerName().startsWith("com.anthropic")) {
        lines.append(event.getFormattedMessage()).append('\n');
        if (event.getThrowableProxy() != null) {
          lines.append(ThrowableProxyUtil.asString(event.getThrowableProxy())).append('\n');
        }
      }
    }
    return lines.toString();
  }

  private static String stackTrace(Throwable thrown) {
    if (thrown == null) {
      return "";
    }
    StringWriter trace = new StringWriter();
    thrown.printStackTrace(new PrintWriter(trace));
    return trace.toString();
  }

  private static String ok(String text) {
    return "{\"id\":\"msg_1\",\"type\":\"message\",\"role\":\"assistant\",\"model\":\"claude-sonnet-4-6\","
        + "\"content\":[{\"type\":\"text\",\"text\":" + quoted(text) + "}],"
        + "\"stop_reason\":\"end_turn\",\"stop_sequence\":null,"
        + "\"usage\":{\"input_tokens\":1,\"output_tokens\":1}}";
  }

  private static String error(String message) {
    return "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":"
        + quoted(message) + "}}";
  }

  private static String quoted(String text) {
    return "\"" + text.replace("\"", "\\\"") + "\"";
  }
}
