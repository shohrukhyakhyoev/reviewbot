package dev.reviewbot.shared.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import java.time.Duration;
import java.time.Instant;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.provider.CallDecorator;

final class GitHubWireMock {

  static final long ACME = 42;
  static final PrKey PR = new PrKey(ACME, "acme/shop", 7);
  static final String EXCHANGE_PATH = "/app/installations/42/access_tokens";
  static final String PULL_PATH = "/repos/acme/shop/pulls/7";

  private GitHubWireMock() {}

  static GitHubClient client(
      WireMockExtension github, Duration read, MutableClock clock, CallDecorator decorator, GitHubMetrics metrics) {
    return client(github.baseUrl(), read, clock, decorator, metrics);
  }

  static GitHubClient client(
      String baseUrl, Duration read, MutableClock clock, CallDecorator decorator, GitHubMetrics metrics) {
    ReviewbotProperties.Timeouts timeouts =
        new ReviewbotProperties.Timeouts(
            Duration.ofMillis(500), read, Duration.ofSeconds(120), Duration.ofSeconds(5),
            Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofSeconds(5));
    return new GitHubClient(
        GitHubAppCredentials.fromPem(123456, TestKeys.PKCS1_PEM),
        baseUrl,
        timeouts,
        clock,
        decorator,
        metrics);
  }

  static void tokenIs(WireMockExtension github, String token, Instant expiresAt) {
    github.stubFor(post(urlEqualTo(EXCHANGE_PATH)).willReturn(tokenResponse(token, expiresAt)));
  }

  static ResponseDefinitionBuilder tokenResponse(String token, Instant expiresAt) {
    return json(201, "{\"token\":\"" + token + "\",\"expires_at\":\"" + expiresAt + "\"}");
  }

  static ResponseDefinitionBuilder json(int status, String body) {
    return aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body);
  }
}
