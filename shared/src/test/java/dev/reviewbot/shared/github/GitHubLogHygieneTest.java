package dev.reviewbot.shared.github;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static dev.reviewbot.shared.github.GitHubWireMock.EXCHANGE_PATH;
import static dev.reviewbot.shared.github.GitHubWireMock.PR;
import static dev.reviewbot.shared.github.GitHubWireMock.json;
import static dev.reviewbot.shared.github.GitHubWireMock.tokenIs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.time.Instant;
import java.util.stream.Stream;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

class GitHubLogHygieneTest {

  private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
  private static final String TOKEN = "ghs_SECRET_acme_token";

  @RegisterExtension
  static final WireMockExtension GITHUB =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort())
          .build();

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger root =
      ((LoggerContext) LoggerFactory.getILoggerFactory()).getLogger(Logger.ROOT_LOGGER_NAME);
  private Level rootLevel;

  record Scenario(String name, Runnable setUp) {
    @Override
    public String toString() {
      return name;
    }
  }

  static Stream<Arguments> everyWayACallCanEnd() {
    return Stream.of(
            new Scenario("success", () -> answerEverything(json(200, "{\"permission\":\"write\"}"))),
            new Scenario("JWT rejected twice", () -> GITHUB.stubFor(post(urlEqualTo(EXCHANGE_PATH)).atPriority(1).willReturn(json(401, "{}")))),
            new Scenario("token rejected twice", () -> answerEverything(json(401, "{\"message\":\"Bad credentials\"}"))),
            new Scenario("500", () -> answerEverything(json(500, "{}"))),
            new Scenario("timeout", () -> answerEverything(json(200, "{}").withFixedDelay(1500))))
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
  @MethodSource("everyWayACallCanEnd")
  void neitherTheKeyNorTheTokenIsLoggedOrThrown(Scenario scenario) {
    tokenIs(GITHUB, TOKEN, NOW.plus(Duration.ofHours(1)));
    scenario.setUp().run();
    GitHubClient client =
        GitHubWireMock.client(
            GITHUB, Duration.ofMillis(500), new MutableClock(NOW), new CountingDecorator(), new LoggingGitHubMetrics());

    Throwable thrown = catchThrowable(() -> client.getCollaboratorPermission(PR, "alice"));

    String everything = ourLogLines() + stackTrace(thrown);
    assertThat(everything).doesNotContain(TestKeys.PEM_FRAGMENT).doesNotContain(TOKEN);
  }

  @Test
  void theCredentialAlertIsLoggedWithoutTheKey() {
    new LoggingGitHubMetrics().appCredentialsRejected();

    assertThat(ourLogLines()).contains("rejected the App JWT twice").doesNotContain(TestKeys.PEM_FRAGMENT);
  }

  private static void answerEverything(ResponseDefinitionBuilder answer) {
    GITHUB.stubFor(any(anyUrl()).atPriority(10).willReturn(answer));
  }

  // Only our code: WireMock's own debug lines print the requests it received.
  private String ourLogLines() {
    StringBuilder lines = new StringBuilder();
    for (ILoggingEvent event : logs.list) {
      if (event.getLoggerName().startsWith("dev.reviewbot")) {
        lines.append(event.getFormattedMessage()).append('\n');
      }
    }
    return lines.toString();
  }

  private static String stackTrace(Throwable thrown) {
    if (thrown == null) {
      return "";
    }
    StringWriter out = new StringWriter();
    thrown.printStackTrace(new PrintWriter(out));
    return out.toString();
  }
}
