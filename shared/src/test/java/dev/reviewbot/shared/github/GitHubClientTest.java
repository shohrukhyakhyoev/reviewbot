package dev.reviewbot.shared.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static dev.reviewbot.shared.github.GitHubWireMock.ACME;
import static dev.reviewbot.shared.github.GitHubWireMock.EXCHANGE_PATH;
import static dev.reviewbot.shared.github.GitHubWireMock.PR;
import static dev.reviewbot.shared.github.GitHubWireMock.PULL_PATH;
import static dev.reviewbot.shared.github.GitHubWireMock.json;
import static dev.reviewbot.shared.github.GitHubWireMock.tokenIs;
import static dev.reviewbot.shared.github.GitHubWireMock.tokenResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.ProviderError;
import dev.reviewbot.shared.failure.ReviewFailureException;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.review.Diff;
import dev.reviewbot.shared.review.DiffFile;

class GitHubClientTest {

  private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");
  private static final Instant IN_ONE_HOUR = NOW.plus(Duration.ofHours(1));
  private static final String COMPARE_PATH = "/repos/acme/shop/compare/base000...abc123?per_page=1";
  private static final String PR_JSON =
      """
      {"number":7,"state":"closed","merged":true,"draft":false,
       "head":{"sha":"abc123","ref":"feature"},"base":{"sha":"base000","ref":"main"},"updated_at":"2026-12-03T09:30:00Z",
       "user":{"login":"octocat"},"author_association":"CONTRIBUTOR"}
      """;

  @RegisterExtension
  static final WireMockExtension GITHUB =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort())
          .build();

  private final MutableClock clock = new MutableClock(NOW);
  private final CountingDecorator decorator = new CountingDecorator();
  private final RecordingGitHubMetrics metrics = new RecordingGitHubMetrics();
  private final GitHubClient client =
      GitHubWireMock.client(GITHUB, Duration.ofSeconds(10), clock, decorator, metrics);

  @Test
  void readsThePullRequestWithTheInstallationToken() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON)));

    PullRequest pr = client.getPullRequest(PR);

    assertThat(pr)
        .isEqualTo(
            new PullRequest(
                "closed",
                true,
                false,
                "abc123",
                "base000",
                Instant.parse("2026-12-03T09:30:00Z"),
                "octocat",
                "CONTRIBUTOR"));
    assertThat(pr.isOpen()).isFalse();
    GITHUB.verify(
        getRequestedFor(urlEqualTo(PULL_PATH))
            .withHeader("Authorization", equalTo("Bearer ghs_acme"))
            .withHeader("Accept", equalTo("application/vnd.github+json"))
            .withHeader("X-GitHub-Api-Version", equalTo("2022-11-28"))
            .withHeader("User-Agent", equalTo("reviewbot")));
  }

  @Test
  void theExchangeIsSignedByTheAppKey() throws Exception {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON)));

    client.getPullRequest(PR);

    LoggedRequest exchange = GITHUB.findAll(postRequestedFor(urlEqualTo(EXCHANGE_PATH))).get(0);
    String jwt = exchange.getHeader("Authorization").substring("Bearer ".length());
    String[] parts = jwt.split("\\.");
    assertThat(TestKeys.verifiesRs256(parts[0] + "." + parts[1], parts[2])).isTrue();
    assertThat(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8))
        .contains("\"iss\":\"123456\"");
  }

  @Test
  void callsWithinTheHourShareOneExchange() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON)));

    client.getPullRequest(PR);
    clock.advance(Duration.ofMinutes(54));
    client.getPullRequest(PR);

    GITHUB.verify(1, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
    GITHUB.verify(2, getRequestedFor(urlEqualTo(PULL_PATH)));
  }

  @Test
  void renewsTheTokenFiveMinutesBeforeItExpires() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON)));

    client.getPullRequest(PR);
    clock.advance(Duration.ofMinutes(55));
    client.getPullRequest(PR);

    GITHUB.verify(2, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
  }

  @Test
  void aTokenRejectedEarlyIsRenewedAndTheCallRepeatedOnce() {
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("tokens").whenScenarioStateIs(STARTED)
            .willReturn(tokenResponse("ghs_old", IN_ONE_HOUR)).willSetStateTo("renewed"));
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("tokens").whenScenarioStateIs("renewed")
            .willReturn(tokenResponse("ghs_new", IN_ONE_HOUR)));
    GITHUB.stubFor(
        get(PULL_PATH).withHeader("Authorization", equalTo("Bearer ghs_old")).willReturn(json(401, "{}")));
    GITHUB.stubFor(
        get(PULL_PATH).withHeader("Authorization", equalTo("Bearer ghs_new")).willReturn(json(200, PR_JSON)));

    assertThat(client.getPullRequest(PR).headSha()).isEqualTo("abc123");

    GITHUB.verify(2, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
    GITHUB.verify(2, getRequestedFor(urlEqualTo(PULL_PATH)));
  }

  @Test
  void aRejectionThatARenewedTokenDoesNotFixIsARevokedInstallation() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(401, "{\"message\":\"Bad credentials\"}")));

    ReviewFailureException e = failure(() -> client.getPullRequest(PR));

    assertThat(e.failureClass()).isEqualTo(FailureClass.INSTALLATION_REVOKED);
    GITHUB.verify(2, getRequestedFor(urlEqualTo(PULL_PATH)));
    GITHUB.verify(2, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
  }

  @Test
  void aTokenThatPredatesNewPermissionsIsRenewedAndTheCallRepeatedOnce() {
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("tokens").whenScenarioStateIs(STARTED)
            .willReturn(tokenResponse("ghs_old", IN_ONE_HOUR)).willSetStateTo("renewed"));
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("tokens").whenScenarioStateIs("renewed")
            .willReturn(tokenResponse("ghs_new", IN_ONE_HOUR)));
    GITHUB.stubFor(
        get(PULL_PATH)
            .withHeader("Authorization", equalTo("Bearer ghs_old"))
            .willReturn(json(403, "{\"message\":\"Resource not accessible by integration\"}")));
    GITHUB.stubFor(
        get(PULL_PATH).withHeader("Authorization", equalTo("Bearer ghs_new")).willReturn(json(200, PR_JSON)));

    assertThat(client.getPullRequest(PR).headSha()).isEqualTo("abc123");

    GITHUB.verify(2, getRequestedFor(urlEqualTo(PULL_PATH)));
  }

  @Test
  void aTokenMintedBeforeTheRepoJoinedIsRenewedOnA404() {
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("tokens").whenScenarioStateIs(STARTED)
            .willReturn(tokenResponse("ghs_old", IN_ONE_HOUR)).willSetStateTo("renewed"));
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("tokens").whenScenarioStateIs("renewed")
            .willReturn(tokenResponse("ghs_new", IN_ONE_HOUR)));
    GITHUB.stubFor(
        get(PULL_PATH).withHeader("Authorization", equalTo("Bearer ghs_old")).willReturn(json(404, "{}")));
    GITHUB.stubFor(
        get(PULL_PATH).withHeader("Authorization", equalTo("Bearer ghs_new")).willReturn(json(200, PR_JSON)));

    assertThat(client.getPullRequest(PR).headSha()).isEqualTo("abc123");
  }

  @Test
  void aPullRequestThatIsReallyGoneIsNotFoundAfterOneRenewal() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(404, "{}")));

    assertThat(failure(() -> client.getPullRequest(PR)).failureClass())
        .isEqualTo(FailureClass.PR_NOT_FOUND);
    GITHUB.verify(2, getRequestedFor(urlEqualTo(PULL_PATH)));
    GITHUB.verify(2, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
  }

  @Test
  void aFailedRenewalAfterA404KeepsTheWorkingTokenForOtherCalls() {
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("tokens").whenScenarioStateIs(STARTED)
            .willReturn(tokenResponse("ghs_acme", IN_ONE_HOUR)).willSetStateTo("down"));
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH)).inScenario("tokens").whenScenarioStateIs("down").willReturn(json(502, "{}")));
    GITHUB.stubFor(get(urlEqualTo("/repos/acme/shop/collaborators/dependabot%5Bbot%5D/permission")).willReturn(json(404, "{}")));
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON)));

    assertThat(failure(() -> client.getCollaboratorPermission(PR, "dependabot[bot]")).failureClass())
        .isEqualTo(FailureClass.GITHUB_UNAVAILABLE);
    assertThat(client.getPullRequest(PR).headSha()).isEqualTo("abc123");
    GITHUB.verify(2, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
  }

  @Test
  void aBlankReviewBodyIsRejectedBeforeAnyCall() {
    assertThat(catchThrowable(() -> client.createReview(PR, " ")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(GITHUB.findAll(anyRequestedFor(anyUrl()))).isEmpty();
  }

  @Test
  void aRateLimited403IsNotRetried() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(403, "{}").withHeader("x-ratelimit-remaining", "0")));

    assertThat(failure(() -> client.getPullRequest(PR)).failureClass())
        .isEqualTo(FailureClass.PROVIDER_THROTTLE);
    GITHUB.verify(1, getRequestedFor(urlEqualTo(PULL_PATH)));
    GITHUB.verify(1, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
  }

  @Test
  void aBodyThatStallsAfterTheHeadersTimesOut() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON).withChunkedDribbleDelay(5, 20_000)));
    GitHubClient quick = GitHubWireMock.client(GITHUB, Duration.ofMillis(500), clock, decorator, metrics);
    long started = System.nanoTime();

    ReviewFailureException e = failure(() -> quick.getPullRequest(PR));

    assertThat(e.failureClass()).isEqualTo(FailureClass.GITHUB_UNAVAILABLE);
    assertThat(e.providerError().orElseThrow().cause()).isInstanceOf(HttpTimeoutException.class);
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
  }

  @Test
  void aRejectedJwtIsRetriedOnce() {
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("jwt").whenScenarioStateIs(STARTED)
            .willReturn(json(401, "{}")).willSetStateTo("accepted"));
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .inScenario("jwt").whenScenarioStateIs("accepted")
            .willReturn(tokenResponse("ghs_acme", IN_ONE_HOUR)));
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON)));

    client.getPullRequest(PR);

    GITHUB.verify(2, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
    assertThat(metrics.credentialAlerts).hasValue(0);
  }

  @Test
  void aJwtRejectedTwiceAlertsAndParksTheReview() {
    GITHUB.stubFor(post(urlEqualTo(EXCHANGE_PATH)).willReturn(json(401, "{}")));

    DependencyUnavailableException e =
        catchThrowableOfType(() -> client.getPullRequest(PR), DependencyUnavailableException.class);

    assertThat(e.dependency()).isEqualTo(Dependency.GITHUB);
    assertThat(metrics.credentialAlerts).hasValue(1);
    GITHUB.verify(2, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
    GITHUB.verify(0, getRequestedFor(urlEqualTo(PULL_PATH)));
  }

  @Test
  void aMissingInstallationIsRevokedNotAMissingPr() {
    GITHUB.stubFor(post(urlEqualTo(EXCHANGE_PATH)).willReturn(json(404, "{}")));

    ReviewFailureException e = failure(() -> client.getPullRequest(PR));

    assertThat(e.failureClass()).isEqualTo(FailureClass.INSTALLATION_REVOKED);
    assertThat(e.providerError().orElseThrow().status()).isEqualTo(404);
    assertThat(metrics.credentialAlerts).hasValue(0);
  }

  @Test
  void anExchangeOutageIsTransientAndNoCredentialAlert() {
    GITHUB.stubFor(post(urlEqualTo(EXCHANGE_PATH)).willReturn(json(503, "{}")));

    assertThat(failure(() -> client.getPullRequest(PR)).failureClass())
        .isEqualTo(FailureClass.GITHUB_UNAVAILABLE);
    GITHUB.verify(1, postRequestedFor(urlEqualTo(EXCHANGE_PATH)));
    assertThat(metrics.credentialAlerts).hasValue(0);
  }

  @Test
  void anUnreadableTokenAnswerIsUnclassified() {
    GITHUB.stubFor(post(urlEqualTo(EXCHANGE_PATH)).willReturn(json(201, "{\"token\":\"ghs_x\"}")));

    assertThat(failure(() -> client.getPullRequest(PR)).failureClass())
        .isEqualTo(FailureClass.UNCLASSIFIED);
  }

  @Test
  void aComparisonIsAskedForByBothShasAndKeepsItsGaps() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    String compare = COMPARE_PATH;
    GITHUB.stubFor(
        get(urlEqualTo(compare))
            .willReturn(
                json(
                    200,
                    "{\"status\":\"ahead\",\"commits\":[],\"files\":"
                        + "[{\"filename\":\"A.java\",\"status\":\"modified\",\"changes\":2,\"patch\":\"@@ -1 +1 @@\"},"
                        + "{\"filename\":\"package-lock.json\",\"status\":\"modified\",\"changes\":48000}]}")));

    Diff diff = client.compareFiles(PR, "base000", "abc123");

    assertThat(diff.files())
        .containsExactly(
            new DiffFile("A.java", "@@ -1 +1 @@", "modified"),
            new DiffFile("package-lock.json", "", "modified", true));
    assertThat(diff.listingCut()).isFalse();
    GITHUB.verify(1, getRequestedFor(urlPathMatching("/repos/acme/shop/compare/.*")));
  }

  // GitHub stops a comparison's file list at 300, so a full list may hide more.
  @Test
  void aComparisonOf300FilesIsReportedAsCut() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    String[] names = new String[GitHubClient.MAX_COMPARED_FILES];
    for (int i = 0; i < names.length; i++) {
      names[i] = "F" + i + ".java";
    }
    GITHUB.stubFor(
        get(urlEqualTo(COMPARE_PATH))
            .willReturn(json(200, "{\"files\":" + files(names) + "}")));

    Diff diff = client.compareFiles(PR, "base000", "abc123");

    assertThat(diff.files()).hasSize(300);
    assertThat(diff.listingCut()).isTrue();
  }

  @Test
  void anIdenticalComparisonIsAnEmptyDiff() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlEqualTo("/repos/acme/shop/compare/abc123...abc123?per_page=1"))
            .willReturn(json(200, "{\"status\":\"identical\",\"commits\":[],\"files\":[]}")));

    Diff diff = client.compareFiles(PR, "abc123", "abc123");

    assertThat(diff.files()).isEmpty();
    assertThat(diff.listingCut()).isFalse();
  }

  // An answer without a file list must not pass for "nothing changed": that would record a SHA
  // whose code was never read as reviewed.
  @Test
  void aComparisonWithoutAFileListIsUnclassified() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(urlEqualTo(COMPARE_PATH)).willReturn(json(200, "{\"status\":\"ahead\",\"commits\":[]}")));

    assertThat(failure(() -> client.compareFiles(PR, "base000", "abc123")).failureClass())
        .isEqualTo(FailureClass.UNCLASSIFIED);
  }

  @Test
  void aTextFileWhosePatchGitHubLeftOutIsMarkedAndABinaryIsNot() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlEqualTo(COMPARE_PATH))
            .willReturn(
                json(
                    200,
                    "{\"files\":[{\"filename\":\"A.java\",\"status\":\"modified\",\"changes\":2,\"patch\":\"@@ -1 +1 @@\"},"
                        + "{\"filename\":\"package-lock.json\",\"status\":\"modified\",\"changes\":48000},"
                        + "{\"filename\":\"logo.png\",\"status\":\"added\",\"changes\":0},"
                        + "{\"filename\":\"gen.sql\",\"status\":\"modified\"}]}")));

    Diff diff = client.compareFiles(PR, "base000", "abc123");

    // gen.sql has neither patch nor count: unknown, so it is reported as omitted.
    assertThat(diff.files()).extracting(DiffFile::patchOmitted).containsExactly(false, true, false, true);
    assertThat(diff.listingCut()).isFalse();
    assertThat(diff.isComplete()).isFalse();
  }

  @Test
  void reviewsWalkEveryPageAndKeepOnlyTheAuthorsOwn() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    String first = PULL_PATH + "/reviews?per_page=100";
    String second = PULL_PATH + "/reviews?per_page=100&page=2";
    GITHUB.stubFor(
        get(urlEqualTo(first))
            .willReturn(
                json(200, "[{\"id\":1,\"user\":{\"login\":\"alice\"},\"body\":\"LGTM\"}]")
                    .withHeader("Link", link(second, "next"))));
    GITHUB.stubFor(
        get(urlEqualTo(second))
            .willReturn(
                json(
                    200,
                    "[{\"id\":2,\"user\":{\"login\":\"reviewbot[bot]\"},\"body\":\"<!-- reviewbot -->\"},"
                        + "{\"id\":3,\"user\":null,\"body\":null}]")));

    List<PullRequestReview> reviews = client.listReviewsBy(PR, "reviewbot[bot]");

    assertThat(reviews).containsExactly(new PullRequestReview(2, "reviewbot[bot]", "<!-- reviewbot -->"));
    assertThat(catchThrowable(reviews::clear)).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void aNextPageOnAnotherHostIsRefused() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlEqualTo(PULL_PATH + "/reviews?per_page=100"))
            .willReturn(
                json(200, "[]")
                    .withHeader("Link", "<https://attacker.example/steal?page=2>; rel=\"next\"")));

    assertThat(failure(() -> client.listReviewsBy(PR, "reviewbot[bot]")).failureClass())
        .isEqualTo(FailureClass.UNCLASSIFIED);
    GITHUB.verify(1, getRequestedFor(urlPathMatching(".*/reviews")));
  }

  @Test
  void aMalformedNextPageLinkIsUnclassified() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlEqualTo(PULL_PATH + "/reviews?per_page=100"))
            .willReturn(json(200, "[]").withHeader("Link", "<http://bad host/x>; rel=\"next\"")));

    assertThat(failure(() -> client.listReviewsBy(PR, "reviewbot[bot]")).failureClass())
        .isEqualTo(FailureClass.UNCLASSIFIED);
  }

  @Test
  void aListingThatNeverEndsIsCutOff() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    String loop = PULL_PATH + "/reviews?per_page=100";
    GITHUB.stubFor(get(urlEqualTo(loop)).willReturn(json(200, "[]").withHeader("Link", link(loop, "next"))));

    assertThat(failure(() -> client.listReviewsBy(PR, "reviewbot[bot]")).getMessage()).contains("exceeds 100 pages");
    GITHUB.verify(GitHubClient.MAX_PAGES, getRequestedFor(urlEqualTo(loop)));
  }

  @Test
  void aListingThatIsNoArrayIsUnclassified() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(urlEqualTo(PULL_PATH + "/reviews?per_page=100")).willReturn(json(200, "{}")));

    assertThat(failure(() -> client.listReviewsBy(PR, "reviewbot[bot]")).failureClass())
        .isEqualTo(FailureClass.UNCLASSIFIED);
  }

  @Test
  void postsACommentReviewAndReturnsItsId() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(post(urlEqualTo(PULL_PATH + "/reviews")).willReturn(json(200, "{\"id\":9001}")));

    long id = client.createReview(PR, "Found 3 issues");

    assertThat(id).isEqualTo(9001);
    GITHUB.verify(
        postRequestedFor(urlEqualTo(PULL_PATH + "/reviews"))
            .withHeader("Content-Type", equalTo("application/json"))
            .withRequestBody(equalToJson("{\"event\":\"COMMENT\",\"body\":\"Found 3 issues\"}")));
  }

  @Test
  void aReviewPostWhoseAnswerNeverComesIsAmbiguous() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        post(urlEqualTo(PULL_PATH + "/reviews"))
            .willReturn(json(200, "{\"id\":9001}").withFixedDelay(3_000)));
    GitHubClient quick = GitHubWireMock.client(GITHUB, Duration.ofMillis(500), clock, decorator, metrics);

    ReviewFailureException e = failure(() -> quick.createReview(PR, "body"));

    assertThat(e.failureClass()).isEqualTo(FailureClass.AMBIGUOUS_POST);
    assertThat(e.providerError().orElseThrow().status()).isEqualTo(ProviderError.NO_RESPONSE);
    GITHUB.verify(1, postRequestedFor(urlEqualTo(PULL_PATH + "/reviews")));
  }

  @Test
  void aReviewPostCutOffAfterItArrivedIsAmbiguous() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        post(urlEqualTo(PULL_PATH + "/reviews"))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

    assertThat(failure(() -> client.createReview(PR, "body")).failureClass())
        .isEqualTo(FailureClass.AMBIGUOUS_POST);
  }

  @Test
  void aReviewPostThatNeverReachedGitHubIsAPlainOutage() {
    WireMockServer github = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
    github.start();
    try {
      github.stubFor(post(urlEqualTo(EXCHANGE_PATH)).willReturn(tokenResponse("ghs_acme", IN_ONE_HOUR)));
      github.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON)));
      GitHubClient refused =
          GitHubWireMock.client(github.baseUrl(), Duration.ofSeconds(2), clock, decorator, metrics);
      refused.getPullRequest(PR);
      github.stop();

      ReviewFailureException e = failure(() -> refused.createReview(PR, "body"));

      assertThat(e.failureClass()).isEqualTo(FailureClass.GITHUB_UNAVAILABLE);
      assertThat(e.providerError().orElseThrow().cause())
          .isInstanceOfAny(ConnectException.class, HttpConnectTimeoutException.class);
    } finally {
      github.stop();
    }
  }

  @Test
  void aTokenExchangeThatTimesOutBeforeTheReviewPostIsNotAmbiguous() {
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .willReturn(tokenResponse("ghs_acme", IN_ONE_HOUR).withFixedDelay(3_000)));
    GitHubClient quick = GitHubWireMock.client(GITHUB, Duration.ofMillis(500), clock, decorator, metrics);

    ReviewFailureException e = failure(() -> quick.createReview(PR, "body"));

    assertThat(e.failureClass()).isEqualTo(FailureClass.GITHUB_UNAVAILABLE);
    GITHUB.verify(0, postRequestedFor(urlEqualTo(PULL_PATH + "/reviews")));
  }

  @Test
  void anOpenBreakerOnTheReviewPostParksTheReview() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    AtomicInteger calls = new AtomicInteger();
    CallDecorator opensAfterTheExchange =
        new CallDecorator() {
          @Override
          public <T> T call(Supplier<T> providerCall) {
            if (calls.incrementAndGet() > 1) {
              throw new DependencyUnavailableException(Dependency.GITHUB, null);
            }
            return providerCall.get();
          }
        };
    GitHubClient open =
        GitHubWireMock.client(GITHUB, Duration.ofSeconds(10), clock, opensAfterTheExchange, metrics);

    DependencyUnavailableException e =
        catchThrowableOfType(() -> open.createReview(PR, "body"), DependencyUnavailableException.class);

    assertThat(e.dependency()).isEqualTo(Dependency.GITHUB);
    GITHUB.verify(0, postRequestedFor(urlEqualTo(PULL_PATH + "/reviews")));
  }

  @Test
  void readsTheAuthorsPermission() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlEqualTo("/repos/acme/shop/collaborators/alice/permission"))
            .willReturn(json(200, "{\"permission\":\"write\",\"role_name\":\"maintain\"}")));

    assertThat(client.getCollaboratorPermission(PR, "alice")).isEqualTo(CollaboratorPermission.WRITE);
  }

  @Test
  void aBotLoginIsEncodedIntoThePath() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlPathMatching("/repos/acme/shop/collaborators/.+/permission"))
            .willReturn(json(200, "{\"permission\":\"none\"}")));

    assertThat(client.getCollaboratorPermission(PR, "dependabot[bot]"))
        .isEqualTo(CollaboratorPermission.NONE);
    GITHUB.verify(
        getRequestedFor(urlEqualTo("/repos/acme/shop/collaborators/dependabot%5Bbot%5D/permission")));
  }

  @Test
  void aLoginGitHubDoesNotKnowHasNoPermission() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlEqualTo("/repos/acme/shop/collaborators/ghost/permission"))
            .willReturn(json(404, "{\"message\":\"Not Found\"}")));
    GITHUB.stubFor(get(urlEqualTo("/repos/acme/shop")).willReturn(json(200, "{\"id\":1}")));

    assertThat(client.getCollaboratorPermission(PR, "ghost")).isEqualTo(CollaboratorPermission.NONE);
  }

  @Test
  void aRepoThatIsGoneIsNotMistakenForAnUnknownLogin() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlEqualTo("/repos/acme/shop/collaborators/alice/permission"))
            .willReturn(json(404, "{\"message\":\"Not Found\"}")));
    GITHUB.stubFor(get(urlEqualTo("/repos/acme/shop")).willReturn(json(404, "{\"message\":\"Not Found\"}")));

    assertThat(failure(() -> client.getCollaboratorPermission(PR, "alice")).failureClass())
        .isEqualTo(FailureClass.PR_NOT_FOUND);
  }

  @Test
  void aRevokedInstallationIsNotMistakenForAnUnknownLogin() {
    GITHUB.stubFor(post(urlEqualTo(EXCHANGE_PATH)).willReturn(json(404, "{\"message\":\"Not Found\"}")));

    assertThat(failure(() -> client.getCollaboratorPermission(PR, "alice")).failureClass())
        .isEqualTo(FailureClass.INSTALLATION_REVOKED);
  }

  @Test
  void aNextLinkWithItsRelUnquotedOrAfterOtherParametersIsFollowed() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    String first = PULL_PATH + "/reviews?per_page=100";
    String second = PULL_PATH + "/reviews?per_page=100&page=2";
    String third = PULL_PATH + "/reviews?per_page=100&page=3";
    GITHUB.stubFor(
        get(urlEqualTo(first))
            .willReturn(
                json(200, "[]")
                    .withHeader("Link", "<" + GITHUB.baseUrl() + second + ">; type=\"x\"; rel=next")));
    GITHUB.stubFor(
        get(urlEqualTo(second))
            .willReturn(
                json(200, "[]")
                    .withHeader("Link", "<" + GITHUB.baseUrl() + third + ">; REL=\"next last\"")));
    GITHUB.stubFor(get(urlEqualTo(third)).willReturn(json(200, "[]")));

    client.listReviewsBy(PR, "reviewbot[bot]");

    GITHUB.verify(1, getRequestedFor(urlEqualTo(third)));
  }

  @Test
  void aNextLinkTypeThatOnlyContainsNextIsNotFollowed() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(urlEqualTo(PULL_PATH + "/reviews?per_page=100"))
            .willReturn(
                json(200, "[]")
                    .withHeader("Link", "<" + GITHUB.baseUrl() + "/elsewhere>; rel=\"nextish\"")));

    client.listReviewsBy(PR, "reviewbot[bot]");

    GITHUB.verify(1, getRequestedFor(urlPathMatching(".*/reviews")));
  }

  @Test
  void aBaseUrlHostInOtherCaseStillFollowsItsOwnPages() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    String second = PULL_PATH + "/reviews?per_page=100&page=2";
    GITHUB.stubFor(
        get(urlEqualTo(PULL_PATH + "/reviews?per_page=100"))
            .willReturn(json(200, "[]").withHeader("Link", link(second, "next"))));
    GITHUB.stubFor(get(urlEqualTo(second)).willReturn(json(200, "[]")));
    GitHubClient upper =
        GitHubWireMock.client(
            GITHUB.baseUrl().replace("localhost", "LocalHost"), Duration.ofSeconds(10), clock, decorator, metrics);

    assertThat(upper.listReviewsBy(PR, "reviewbot[bot]")).isEmpty();
    GITHUB.verify(1, getRequestedFor(urlEqualTo(second)));
  }

  @Test
  void aRedirectIsNotFollowed() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(PULL_PATH)
            .willReturn(aResponse().withStatus(301).withHeader("Location", "https://attacker.example/")));

    ReviewFailureException e = failure(() -> client.getPullRequest(PR));

    assertThat(e.failureClass()).isEqualTo(FailureClass.UNCLASSIFIED);
    assertThat(e.providerError().orElseThrow().status()).isEqualTo(301);
  }

  @Test
  void aSuccessWithoutTheNeededFieldsIsUnclassified() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, "{\"state\":\"open\"}")));

    assertThat(failure(() -> client.getPullRequest(PR)).getMessage()).contains("/merged");
  }

  @Test
  void aSuccessThatIsNotJsonIsUnclassified() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, "<html>hi</html>")));

    assertThat(failure(() -> client.getPullRequest(PR)).failureClass())
        .isEqualTo(FailureClass.UNCLASSIFIED);
  }

  @Test
  void everyRequestGoesThroughTheDecoratorIncludingTheExchange() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(500, "{}")));

    failure(() -> client.getPullRequest(PR));

    assertThat(decorator.returned).hasValue(1);
    assertThat(decorator.failed).hasValue(1);
    assertThat(decorator.total()).isEqualTo(GITHUB.findAll(anyRequestedFor(anyUrl())).size());
  }

  @Test
  void recordsTheRemainingRateLimitOfTheInstallation() {
    GITHUB.stubFor(
        post(urlEqualTo(EXCHANGE_PATH))
            .willReturn(tokenResponse("ghs_acme", IN_ONE_HOUR).withHeader("x-ratelimit-remaining", "999")));
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON).withHeader("x-ratelimit-remaining", "4123")));

    client.getPullRequest(PR);

    assertThat(metrics.rateLimitRemaining).containsExactly(Map.entry(ACME, 4123L));
  }

  @Test
  void recordsTheRateLimitOnAnErrorTooAndIgnoresGarbage() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(
        get(PULL_PATH)
            .inScenario("limit").whenScenarioStateIs(STARTED)
            .willReturn(json(200, PR_JSON).withHeader("x-ratelimit-remaining", "not-a-number"))
            .willSetStateTo("exhausted"));
    GITHUB.stubFor(
        get(PULL_PATH)
            .inScenario("limit").whenScenarioStateIs("exhausted")
            .willReturn(json(403, "{}").withHeader("x-ratelimit-remaining", "0")));

    client.getPullRequest(PR);
    assertThat(metrics.rateLimitRemaining).isEmpty();
    failure(() -> client.getPullRequest(PR));
    assertThat(metrics.rateLimitRemaining).containsEntry(ACME, 0L);
  }

  @Test
  void aTrailingSlashOnTheBaseUrlIsHarmless() {
    tokenIs(GITHUB, "ghs_acme", IN_ONE_HOUR);
    GITHUB.stubFor(get(PULL_PATH).willReturn(json(200, PR_JSON)));
    GitHubClient slash =
        GitHubWireMock.client(
            GITHUB.baseUrl() + "/", Duration.ofSeconds(10), clock, decorator, metrics);

    assertThat(slash.getPullRequest(PR).headSha()).isEqualTo("abc123");
  }

  private String link(String path, String rel) {
    return "<" + GITHUB.baseUrl() + path + ">; rel=\"" + rel + "\"";
  }

  private static String files(String... names) {
    StringBuilder json = new StringBuilder("[");
    for (String name : names) {
      if (json.length() > 1) {
        json.append(',');
      }
      json.append("{\"filename\":\"").append(name)
          .append("\",\"status\":\"modified\",\"patch\":\"@@ -1 +1 @@\"}");
    }
    return json.append(']').toString();
  }

  private static ReviewFailureException failure(Runnable call) {
    return catchThrowableOfType(call::run, ReviewFailureException.class);
  }
}
