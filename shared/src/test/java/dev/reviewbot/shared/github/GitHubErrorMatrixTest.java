package dev.reviewbot.shared.github;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static dev.reviewbot.shared.github.GitHubWireMock.EXCHANGE_PATH;
import static dev.reviewbot.shared.github.GitHubWireMock.PR;
import static dev.reviewbot.shared.github.GitHubWireMock.json;
import static dev.reviewbot.shared.github.GitHubWireMock.tokenIs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.ProviderError;
import dev.reviewbot.shared.failure.ReviewFailureException;

class GitHubErrorMatrixTest {

  private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
  private static final Duration READ_TIMEOUT = Duration.ofMillis(500);

  @RegisterExtension
  static final WireMockExtension GITHUB =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort())
          .build();

  enum Operation {
    GET_PULL_REQUEST(c -> c.getPullRequest(PR)),
    COMPARE_FILES(c -> c.compareFiles(PR, "base000", "abc123")),
    CREATE_REVIEW(c -> c.createReview(PR, "review body")),
    LIST_REVIEWS(c -> c.listReviewsBy(PR, "reviewbot[bot]")),
    GET_COLLABORATOR_PERMISSION(c -> c.getCollaboratorPermission(PR, "alice"));

    final Consumer<GitHubClient> call;

    Operation(Consumer<GitHubClient> call) {
      this.call = call;
    }
  }

  record ErrorCase(
      String name,
      ResponseDefinitionBuilder answer,
      FailureClass expected,
      int status,
      String retryAfter,
      Instant notBefore,
      int callsToOperation) {
    @Override
    public String toString() {
      return name;
    }
  }

  static Stream<Arguments> everyOperationTimesEveryError() {
    String body = "{\"message\":\"m\"}";
    long resetIn120s = NOW.plusSeconds(120).getEpochSecond();
    Stream<ErrorCase> cases =
        Stream.of(
            new ErrorCase("404", json(404, body), FailureClass.PR_NOT_FOUND, 404, null, null, 2),
            // A 404, 401 or permission 403 is retried once with a renewed token, then the classifier decides.
            new ErrorCase("401 no rate-limit headers", json(401, body), FailureClass.INSTALLATION_REVOKED, 401, null, null, 2),
            new ErrorCase("403 no rate-limit headers", json(403, body), FailureClass.INSTALLATION_REVOKED, 403, null, null, 2),
            new ErrorCase(
                "403 with rate-limit headers",
                json(403, body).withHeader("X-RateLimit-Remaining", "0").withHeader("X-RateLimit-Reset", Long.toString(resetIn120s)),
                FailureClass.PROVIDER_THROTTLE, 403, null, NOW.plusSeconds(120), 1),
            new ErrorCase(
                "429 with Retry-After",
                json(429, body).withHeader("Retry-After", "60"),
                FailureClass.PROVIDER_THROTTLE, 429, "60", NOW.plusSeconds(60), 1),
            new ErrorCase("500", json(500, body), FailureClass.GITHUB_UNAVAILABLE, 500, null, null, 1),
            new ErrorCase(
                "timeout",
                json(200, "{}").withFixedDelay((int) READ_TIMEOUT.multipliedBy(3).toMillis()),
                FailureClass.GITHUB_UNAVAILABLE, ProviderError.NO_RESPONSE, null, null, 1));
    // A collaborator 404 is about the login, not the PR: GitHubClientTest covers it.
    return cases
        .flatMap(c -> Stream.of(Operation.values()).map(op -> Arguments.of(op, c)))
        .filter(a -> !(a.get()[0] == Operation.GET_COLLABORATOR_PERMISSION && a.get()[1].toString().equals("404")));
  }

  // A POST that got no answer may have created the review (§7.1 12c); every read is just down.
  private static FailureClass expectedFor(Operation operation, ErrorCase error) {
    boolean postWithoutAnswer =
        operation == Operation.CREATE_REVIEW && error.status() == ProviderError.NO_RESPONSE;
    return postWithoutAnswer ? FailureClass.AMBIGUOUS_POST : error.expected();
  }

  @ParameterizedTest(name = "{0} / {1}")
  @MethodSource("everyOperationTimesEveryError")
  void theClientPassesEveryFieldThroughAndTheClassifierDecides(Operation operation, ErrorCase error) {
    tokenIs(GITHUB, "ghs_acme", NOW.plus(Duration.ofHours(1)));
    GITHUB.stubFor(any(anyUrl()).atPriority(10).willReturn(error.answer()));
    GitHubClient client =
        GitHubWireMock.client(
            GITHUB, READ_TIMEOUT, new MutableClock(NOW), new CountingDecorator(), new RecordingGitHubMetrics());

    ReviewFailureException e =
        catchThrowableOfType(() -> operation.call.accept(client), ReviewFailureException.class);

    assertThat(e.failureClass()).isEqualTo(expectedFor(operation, error));
    ProviderError providerError = e.providerError().orElseThrow();
    assertThat(providerError.provider()).isEqualTo(ProviderError.Provider.GITHUB);
    assertThat(providerError.status()).isEqualTo(error.status());
    if (error.status() == ProviderError.NO_RESPONSE) {
      assertThat(providerError.cause()).isInstanceOf(HttpTimeoutException.class);
      assertThat(providerError.headers()).isEmpty();
    } else {
      assertThat(providerError.bodySnippet()).isEqualTo("{\"message\":\"m\"}");
      assertThat(providerError.header("content-type")).isEqualTo("application/json");
      assertThat(providerError.header("retry-after")).isEqualTo(error.retryAfter());
    }
    if (error.notBefore() != null) {
      assertThat(((DeferReviewException) e).notBefore()).hasValue(error.notBefore());
    }
    int exchanges = GITHUB.findAll(postRequestedFor(urlEqualTo(EXCHANGE_PATH))).size();
    int operationCalls = GITHUB.findAll(anyRequestedFor(anyUrl())).size() - exchanges;
    assertThat(operationCalls).isEqualTo(error.callsToOperation());
  }
}
