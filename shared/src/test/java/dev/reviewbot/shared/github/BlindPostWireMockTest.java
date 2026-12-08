package dev.reviewbot.shared.github;

import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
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
import java.util.concurrent.atomic.AtomicReference;

import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.ReviewFailureException;
import dev.reviewbot.shared.marker.MarkerCodec;
import dev.reviewbot.shared.pipeline.BlindPost;
import dev.reviewbot.shared.pipeline.FilteredReview;
import dev.reviewbot.shared.pipeline.GateResult;
import dev.reviewbot.shared.pipeline.ReviewBody;
import dev.reviewbot.shared.reviews.ClaimResult;
import dev.reviewbot.shared.reviews.PostgresTestSupport;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/** Step 12 against a real database and a fake GitHub: the stamp is committed before the POST lands. */
class BlindPostWireMockTest extends PostgresTestSupport {

  private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");
  private static final String REVIEWS_PATH = PULL_PATH + "/reviews";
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

  private BlindPost blindPost(Duration readTimeout, dev.reviewbot.shared.pipeline.FinalizeStep finalize) {
    GitHubClient github =
        GitHubWireMock.client(
            GITHUB, readTimeout, new MutableClock(NOW), new CountingDecorator(), new RecordingGitHubMetrics());
    MarkerCodec markers =
        new MarkerCodec("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII));
    return new BlindPost(new ReviewBody(markers), reviews, github, finalize);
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
