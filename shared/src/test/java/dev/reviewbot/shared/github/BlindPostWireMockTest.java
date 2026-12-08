package dev.reviewbot.shared.github;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static dev.reviewbot.shared.github.GitHubWireMock.PULL_PATH;
import static dev.reviewbot.shared.github.GitHubWireMock.json;
import static dev.reviewbot.shared.github.GitHubWireMock.tokenIs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.FailureClassifier;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.ReviewFailureException;
import dev.reviewbot.shared.marker.MarkerCodec;
import dev.reviewbot.shared.marker.MarkerSearch;
import dev.reviewbot.shared.pipeline.BlindPost;
import dev.reviewbot.shared.pipeline.FilteredReview;
import dev.reviewbot.shared.pipeline.FinalizeStep;
import dev.reviewbot.shared.pipeline.GateResult;
import dev.reviewbot.shared.pipeline.ReviewBody;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.PostgresTestSupport;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/** Step 12 against a real database and a fake GitHub: the stamp is committed before the POST lands. */
class BlindPostWireMockTest extends PostgresTestSupport {

  private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");
  private static final String REVIEWS_PATH = PULL_PATH + "/reviews";
  private static final String BOT = "reviewbot[bot]";
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final MarkerCodec MARKERS =
      new MarkerCodec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII));
  // GitHubWireMock's PR (acme/shop#7, installation 42) with a hex head SHA the marker can carry.
  private static final ReviewKey KEY = new ReviewKey(42L, "acme/shop", 7, "abc123", 1);
  private static final AtomicReference<Timestamp> STAMP_WHEN_POST_ARRIVED = new AtomicReference<>();

  @RegisterExtension
  static final WireMockExtension GITHUB =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort().extensions(new StampReader()))
          .build();

  private final ReviewRepository reviews = new ReviewRepository(JDBC, STALE_PROCESSING);
  private long rowId;

  @BeforeEach
  void claimedRow() {
    JDBC.execute("TRUNCATE reviews, installations RESTART IDENTITY");
    STAMP_WHEN_POST_ARRIVED.set(null);
    rowId =
        JDBC.queryForObject(
            """
            INSERT INTO reviews (installation_id, repo_full_name, pr_number, head_sha, round, status,
                                 error_attempts, defer_attempts, first_received_at)
            VALUES (?, ?, ?, ?, ?, 'PROCESSING', 1, 0, now()) RETURNING id
            """,
            Long.class,
            KEY.installationId(),
            KEY.repoFullName(),
            KEY.prNumber(),
            KEY.headSha(),
            KEY.round());
    tokenIs(GITHUB, "ghs_acme", NOW.plus(Duration.ofHours(1)));
    GITHUB.stubFor(get(urlEqualTo("/app")).willReturn(json(200, "{\"slug\":\"reviewbot\"}")));
  }

  @Test
  void aPostedReviewHandsGitHubsIdToFinalizeAndTheStampWasCommittedFirst() {
    GITHUB.stubFor(post(urlEqualTo(REVIEWS_PATH)).willReturn(json(200, "{\"id\":9001}")));
    AtomicReference<Long> finalizedId = new AtomicReference<>();

    Outcome outcome =
        blindPost(Duration.ofSeconds(5), (proceed, claim, id) -> {
              finalizedId.set(id);
              return Outcome.SUCCESS;
            })
            .post(proceed(), claim(), new FilteredReview(List.of(), true));

    assertThat(outcome).isEqualTo(Outcome.SUCCESS);
    assertThat(finalizedId.get()).isEqualTo(9001L);
    assertThat(STAMP_WHEN_POST_ARRIVED.get()).isNotNull();
    GITHUB.verify(1, postRequestedFor(urlEqualTo(REVIEWS_PATH)));
    GITHUB.verify(0, getRequestedFor(urlPathEqualTo(REVIEWS_PATH)));
  }

  @Test
  void aTimeoutAfterTheSendIsAmbiguousAndLeavesTheStampForTheNextAttempt() {
    GITHUB.stubFor(
        post(urlEqualTo(REVIEWS_PATH)).willReturn(json(200, "{\"id\":9001}").withFixedDelay(3_000)));

    ReviewFailureException e =
        catchThrowableOfType(
            () ->
                blindPost(Duration.ofMillis(500), (proceed, claim, id) -> Outcome.SUCCESS)
                    .post(proceed(), claim(), new FilteredReview(List.of(), true)),
            ReviewFailureException.class);

    assertThat(e.failureClass()).isEqualTo(FailureClass.AMBIGUOUS_POST);
    assertThat(STAMP_WHEN_POST_ARRIVED.get()).isNotNull();
    assertThat(
            JDBC.queryForObject(
                "SELECT post_attempted_at FROM reviews WHERE id = ?", Timestamp.class, rowId))
        .isNotNull();
  }

  // P1-5 + S-2 end to end: attempt 1's answer is lost; attempt 2 finds our review on page 3,
  // behind a copy posted by someone else, and GitHub sees exactly one create.
  @Test
  void aRetryAfterALostAnswerAdoptsTheReviewOnPage3AndCreatesNothing() throws Exception {
    GITHUB.stubFor(
        post(urlEqualTo(REVIEWS_PATH)).willReturn(json(200, "{\"id\":9001}").withFixedDelay(3_000)));
    ReviewFailureException lost =
        catchThrowableOfType(
            () -> blindPost(Duration.ofMillis(500), (proceed, claim, id) -> Outcome.SUCCESS)
                .post(proceed(), claim(), new FilteredReview(List.of(), true)),
            ReviewFailureException.class);
    assertThat(lost.failureClass()).isEqualTo(FailureClass.AMBIGUOUS_POST);
    String posted = postedBody();
    listingPages(
        List.of(review(1, "alice", "LGTM"), review(6666, "mallory", posted)),
        List.of(review(2, BOT, "an older comment, no marker")),
        List.of(review(9001, BOT, posted)));
    AtomicReference<Long> finalizedId = new AtomicReference<>();

    Outcome outcome =
        blindPost(Duration.ofSeconds(5), (proceed, claim, id) -> {
              finalizedId.set(id);
              return Outcome.SUCCESS;
            })
            .post(proceed(), stampedClaim(), new FilteredReview(List.of(), true));

    assertThat(outcome).isEqualTo(Outcome.SUCCESS);
    assertThat(finalizedId.get()).isEqualTo(9001L);
    GITHUB.verify(1, postRequestedFor(urlEqualTo(REVIEWS_PATH)));
    GITHUB.verify(1, getRequestedFor(urlEqualTo(REVIEWS_PATH + "?per_page=100&page=3")));
  }

  // §7.1 12b: a look that fails is never "absent"; each failure keeps its own outcome class.
  @ParameterizedTest(name = "{0}")
  @MethodSource("failedLooks")
  void aFailedLookRoutesByItsCauseAndPostsNothing(
      String cause, Function<String, CallDecorator> decorator, Class<? extends Outcome> expected) {
    GITHUB.stubFor(get(urlEqualTo(REVIEWS_PATH + "?per_page=100")).willReturn(failure(cause)));
    // Only the look sees the failure: a test where the POST fails alike would pass with no guard at all.
    MarkerSearch search = search(client(Duration.ofMillis(500), decorator.apply(cause)));

    Throwable thrown =
        catchThrowableOfType(
            () -> blindPost(client(Duration.ofMillis(500), new CountingDecorator()), search, (p, c, id) -> Outcome.SUCCESS)
                .post(proceed(), stampedClaim(), new FilteredReview(List.of(), true)),
            RuntimeException.class);

    Outcome outcome = FailureClassifier.classify(thrown);
    assertThat(outcome).isInstanceOf(expected);
    if (outcome instanceof Outcome.BreakerParked parked) {
      assertThat(parked.dependency()).isEqualTo(Dependency.GITHUB);
    }
    GITHUB.verify(0, postRequestedFor(urlEqualTo(REVIEWS_PATH)));
  }

  static Stream<Arguments> failedLooks() {
    Function<String, CallDecorator> plain = cause -> new CountingDecorator();
    Function<String, CallDecorator> breakerOpen =
        cause -> new CallDecorator() {
          @Override
          public <T> T call(java.util.function.Supplier<T> providerCall) {
            throw new DependencyUnavailableException(Dependency.GITHUB, null);
          }
        };
    return Stream.of(
        Arguments.of("5xx", plain, Outcome.Transient.class),
        Arguments.of("timeout", plain, Outcome.Transient.class),
        Arguments.of("429", plain, Outcome.Defer.class),
        Arguments.of("breaker", breakerOpen, Outcome.BreakerParked.class));
  }

  private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder failure(String cause) {
    return switch (cause) {
      case "5xx" -> json(502, "{}");
      case "timeout" -> json(200, "[]").withFixedDelay(3_000);
      case "429" -> json(429, "{}").withHeader("Retry-After", "60");
      default -> json(200, "[]");
    };
  }

  private void listingPages(List<Map<String, Object>>... pages) throws Exception {
    for (int i = 0; i < pages.length; i++) {
      String url = REVIEWS_PATH + "?per_page=100" + (i == 0 ? "" : "&page=" + (i + 1));
      var response = json(200, JSON.writeValueAsString(pages[i]));
      if (i + 1 < pages.length) {
        String next = GITHUB.baseUrl() + REVIEWS_PATH + "?per_page=100&page=" + (i + 2);
        response = response.withHeader("Link", "<" + next + ">; rel=\"next\"");
      }
      GITHUB.stubFor(get(urlEqualTo(url)).willReturn(response));
    }
  }

  private static Map<String, Object> review(long id, String login, String body) {
    return Map.of("id", id, "user", Map.of("login", login), "body", body);
  }

  private static String postedBody() throws Exception {
    String request = GITHUB.findAll(postRequestedFor(urlEqualTo(REVIEWS_PATH))).get(0).getBodyAsString();
    return JSON.readTree(request).get("body").asText();
  }

  private ClaimResult.Claimed stampedClaim() {
    Timestamp stamp =
        JDBC.queryForObject("SELECT post_attempted_at FROM reviews WHERE id = ?", Timestamp.class, rowId);
    return new ClaimResult.Claimed(rowId, 2, 0, null, stamp == null ? NOW : stamp.toInstant());
  }

  private BlindPost blindPost(Duration readTimeout, FinalizeStep finalize) {
    GitHubClient github = client(readTimeout, new CountingDecorator());
    return blindPost(github, search(github), finalize);
  }

  private BlindPost blindPost(GitHubClient github, MarkerSearch search, FinalizeStep finalize) {
    return new BlindPost(new ReviewBody(MARKERS), reviews, github, search, finalize);
  }

  // The identity is read through a healthy client: the boot check is not what these tests break.
  private static MarkerSearch search(GitHubClient github) {
    BotIdentity bot = BotIdentity.verified(BOT, client(Duration.ofSeconds(5), new CountingDecorator()));
    return new MarkerSearch(github, MARKERS, bot);
  }

  private static GitHubClient client(Duration readTimeout, CallDecorator decorator) {
    return GitHubWireMock.client(
        GITHUB, readTimeout, new MutableClock(NOW), decorator, new RecordingGitHubMetrics());
  }

  private static GateResult.Proceed proceed() {
    return new GateResult.Proceed(
        KEY, new PullRequest("open", false, false, KEY.headSha(), "base000", NOW, "alice", null));
  }

  private ClaimResult.Claimed claim() {
    return new ClaimResult.Claimed(rowId, 1, 0, null, null);
  }

  /** Reads the row from its own connection the moment the review POST reaches GitHub. */
  public static final class StampReader implements ServeEventListener {

    @Override
    public void beforeMatch(ServeEvent serveEvent, Parameters parameters) {
      if (serveEvent.getRequest().getUrl().equals(REVIEWS_PATH)) {
        STAMP_WHEN_POST_ARRIVED.set(
            JDBC.queryForObject(
                "SELECT post_attempted_at FROM reviews WHERE head_sha = ?", Timestamp.class, KEY.headSha()));
      }
    }

    @Override
    public String getName() {
      return "stamp-reader";
    }
  }
}
