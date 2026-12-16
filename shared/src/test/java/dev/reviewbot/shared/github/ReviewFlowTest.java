package dev.reviewbot.shared.github;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static dev.reviewbot.shared.github.GitHubWireMock.json;
import static dev.reviewbot.shared.github.GitHubWireMock.tokenIs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.redisson.api.RedissonClient;

import dev.reviewbot.shared.config.RepoConfig;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.marker.MarkerCodec;
import dev.reviewbot.shared.marker.MarkerSearch;
import dev.reviewbot.shared.pipeline.AttemptContext;
import dev.reviewbot.shared.pipeline.BlindPost;
import dev.reviewbot.shared.pipeline.ClaimStep;
import dev.reviewbot.shared.pipeline.FullPrDiffSource;
import dev.reviewbot.shared.pipeline.GateResult;
import dev.reviewbot.shared.pipeline.HandledOutcome;
import dev.reviewbot.shared.pipeline.LockedReview;
import dev.reviewbot.shared.pipeline.OutcomeActions;
import dev.reviewbot.shared.pipeline.RecordSources;
import dev.reviewbot.shared.pipeline.RetryCounters;
import dev.reviewbot.shared.pipeline.ReviewBody;
import dev.reviewbot.shared.pipeline.ReviewFinalize;
import dev.reviewbot.shared.pipeline.ReviewGeneration;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.redis.DedupService;
import dev.reviewbot.shared.redis.LockAttempt;
import dev.reviewbot.shared.redis.RedisTestSupport;
import dev.reviewbot.shared.redis.ReviewLockService;
import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.Review;
import dev.reviewbot.shared.review.ReviewGenerator;
import dev.reviewbot.shared.review.ReviewGeneratorFactory;
import dev.reviewbot.shared.review.Severity;
import dev.reviewbot.shared.review.StaticReviewGenerator;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/**
 * E5-9a's integration-lite flow on real Postgres and Redis with GitHub on WireMock: claim, post,
 * finalize (I8), marker present, lock free again.
 */
class ReviewFlowTest extends RedisTestSupport {

  private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");
  private static final ReviewKey LIVE = new ReviewKey(42L, "acme/shop", 7, "abc123", 1);
  private static final String REVIEWS_PATH = GitHubWireMock.PULL_PATH + "/reviews";
  private static final MarkerCodec MARKERS =
      new MarkerCodec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII));
  private static final ObjectMapper JSON = new ObjectMapper();

  @RegisterExtension
  static final WireMockExtension GITHUB =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort())
          .build();

  private RedissonClient redisson;
  private ReviewRepository reviews;
  private DedupService dedup;
  private ReviewLockService locks;
  private LockedReview locked;

  @BeforeEach
  void wire() {
    JDBC.execute("TRUNCATE reviews, installations RESTART IDENTITY");
    tokenIs(GITHUB, "ghs_acme", NOW.plus(Duration.ofHours(1)));
    GITHUB.stubFor(get(urlEqualTo("/app")).willReturn(json(200, "{\"slug\":\"reviewbot\"}")));
    GITHUB.stubFor(
        get(urlPathMatching("/repos/acme/shop/compare/base000\\.\\.\\.abc123"))
            .willReturn(
                json(
                    200,
                    "{\"status\":\"ahead\",\"commits\":[],\"files\":"
                        + "[{\"filename\":\"A.java\",\"status\":\"modified\",\"changes\":2,"
                        + "\"patch\":\"@@ -1 +1 @@\"}]}")));
    GITHUB.stubFor(post(urlEqualTo(REVIEWS_PATH)).willReturn(json(200, "{\"id\":9001}")));

    redisson = clientFor(REDIS);
    marker(redisson, LIVE).delete();
    reviews = new ReviewRepository(JDBC, STALE_PROCESSING);
    dedup = new DedupService(redisson, reviews);
    locks = new ReviewLockService(redisson, TIMEOUTS);
    GitHubClient github =
        GitHubWireMock.client(
            GITHUB,
            Duration.ofSeconds(2),
            new MutableClock(NOW),
            CallDecorator.none(),
            new RecordingGitHubMetrics());
    var search = new MarkerSearch(github, MARKERS, BotIdentity.verified("reviewbot[bot]", github));
    var post =
        new BlindPost(
            new ReviewBody(MARKERS), reviews, github, search, new ReviewFinalize(reviews, dedup));
    var generation = new ReviewGeneration(oneFinding(), new FullPrDiffSource(github), post);
    locked =
        new LockedReview(
            locks,
            new ClaimStep(reviews, dedup),
            generation,
            mock(OutcomeActions.class));
  }

  @Test
  void oneReviewIsClaimedPostedFinalizedAndMarked() throws Exception {
    HandledOutcome result = locked.run(proceed(), event(), ctx());

    assertThat(result.outcome()).isInstanceOf(Outcome.Success.class);
    Map<String, Object> row =
        JDBC.queryForMap(
            "SELECT status, github_review_id, completed_at, post_attempted_at FROM reviews"
                + " WHERE head_sha = ?",
            LIVE.headSha());
    assertThat(row.get("status")).isEqualTo("SUCCEEDED");
    assertThat(row.get("github_review_id")).isEqualTo(9001L);
    assertThat(row.get("completed_at")).isNotNull();
    assertThat(row.get("post_attempted_at")).isNotNull();
    assertThat(marker(redisson, LIVE).isExists()).isTrue();
    GITHUB.verify(1, postRequestedFor(urlEqualTo(REVIEWS_PATH)));
    String request =
        GITHUB.findAll(postRequestedFor(urlEqualTo(REVIEWS_PATH))).getFirst().getBodyAsString();
    String body = JSON.readTree(request).get("body").asText();
    assertThat(MARKERS.verify(body)).contains(LIVE);
    assertThat(lockIsFree()).isTrue();
  }

  // A crash between the DB write and the marker: the next event's step 1 finds the row and repairs.
  @Test
  void aLostMarkerIsRecoveredFromTheRow() {
    locked.run(proceed(), event(), ctx());
    marker(redisson, LIVE).delete();

    assertThat(dedup.check(LIVE)).isEqualTo(DedupService.Verdict.ALREADY_REVIEWED);
    assertThat(marker(redisson, LIVE).isExists()).isTrue();
  }

  // The redelivered event after a finalized review never reaches GitHub again.
  @Test
  void aRedeliveryAfterFinalizeSkipsWithoutPosting() {
    locked.run(proceed(), event(), ctx());

    HandledOutcome again = locked.run(proceed(), event(), ctx());

    assertThat(again.outcome()).isInstanceOf(Outcome.Skip.class);
    GITHUB.verify(1, postRequestedFor(urlEqualTo(REVIEWS_PATH)));
  }

  private boolean lockIsFree() {
    LockAttempt attempt = locks.tryAcquire(LIVE.prKey());
    if (attempt instanceof LockAttempt.Acquired acquired) {
      locks.release(acquired);
      return true;
    }
    return false;
  }

  private static ReviewGeneratorFactory oneFinding() {
    ReviewGenerator generator =
        new StaticReviewGenerator(
            new Review(List.of(new Finding("A.java", "npe", Severity.MAJOR, "x may be null"))));
    return new ReviewGeneratorFactory() {
      @Override
      public ReviewGenerator generatorFor(long installationId) {
        return generator;
      }

      @Override
      public ModelRef modelFor(long installationId, String repoOverride) {
        return new ModelRef("claude-sonnet-5-5");
      }
    };
  }

  private static GateResult.Proceed proceed() {
    return new GateResult.Proceed(
        LIVE, new PullRequest("open", false, false, LIVE.headSha(), "base000", NOW, "alice", null));
  }

  private static ReviewRequestedEnvelope event() {
    return new ReviewRequestedEnvelope(
        1,
        "event-1",
        "delivery-1",
        EventType.REVIEW_REQUESTED,
        NOW,
        LIVE.installationId(),
        LIVE.repoFullName(),
        LIVE.prNumber(),
        LIVE.headSha(),
        false,
        false,
        "alice",
        null);
  }

  private static AttemptContext ctx() {
    return new AttemptContext(NOW, RetryCounters.NONE, RepoConfig.DEFAULTS, RecordSources.ANY);
  }
}
