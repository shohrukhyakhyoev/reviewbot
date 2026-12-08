package dev.reviewbot.shared.marker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.github.BotIdentity;
import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.github.PullRequestReview;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.reviews.ReviewKey;

class MarkerSearchTest {

  private static final String BOT = "reviewbot[bot]";
  private static final ReviewKey KEY = new ReviewKey(42L, "acme/shop", 7, "abc123", 2);
  private static final PrKey PR = KEY.prKey();
  private static final MarkerCodec OURS = codec("0123456789abcdef0123456789abcdef");
  private static final MarkerCodec OTHER_SECRET = codec("ffffffffffffffffffffffffffffffff");

  private final GitHubClient github = mock(GitHubClient.class);
  private MarkerSearch search;

  @BeforeEach
  void ourBotIsReviewbot() {
    when(github.appSlug()).thenReturn("reviewbot");
    search = new MarkerSearch(github, OURS, BotIdentity.verified(BOT, github));
  }

  @Test
  void findsTheReviewOurBotSignedForThisKey() {
    listing(review(9001, BOT, body(OURS, KEY)));

    assertThat(search.find(KEY)).hasValue(9001);
    verify(github).listReviewsBy(PR, BOT);
  }

  @Test
  void aPrWithNoReviewsHasNone() {
    listing();

    assertThat(search.find(KEY)).isEmpty();
  }

  // S-2: a whole copy of our real marker verifies; only the author tells it apart.
  @Test
  void aCopyOfOurMarkerPostedByAnotherUserIsNotOurs() {
    listing(review(6666, "mallory", body(OURS, KEY)));

    assertThat(search.find(KEY)).isEmpty();
  }

  @Test
  void aReviewByADeletedUserIsNotOurs() {
    listing(review(6667, "", body(OURS, KEY)));

    assertThat(search.find(KEY)).isEmpty();
  }

  @Test
  void aBotReviewSignedWithAnotherSecretIsNotOurs() {
    listing(review(6668, BOT, body(OTHER_SECRET, KEY)));

    assertThat(search.find(KEY)).isEmpty();
  }

  @Test
  void ourReviewOfAnotherCommitIsNotAMatch() {
    listing(review(5001, BOT, body(OURS, new ReviewKey(42L, "acme/shop", 7, "def456", 2))));

    assertThat(search.find(KEY)).isEmpty();
  }

  @Test
  void ourReviewOfAnotherRoundIsNotAMatch() {
    listing(review(5002, BOT, body(OURS, new ReviewKey(42L, "acme/shop", 7, "abc123", 1))));

    assertThat(search.find(KEY)).isEmpty();
  }

  @Test
  void ourReviewOfAnotherPrIsNotAMatch() {
    listing(review(5003, BOT, body(OURS, new ReviewKey(42L, "acme/shop", 8, "abc123", 2))));

    assertThat(search.find(KEY)).isEmpty();
  }

  @Test
  void ourReviewIsFoundBehindEveryLookAlike() {
    listing(
        review(1, BOT, "an older bot comment with no marker"),
        review(2, "mallory", body(OURS, KEY)),
        review(3, BOT, body(OTHER_SECRET, KEY)),
        review(4, BOT, body(OURS, new ReviewKey(42L, "acme/shop", 7, "abc123", 1))),
        review(5, BOT, body(OURS, KEY)));

    assertThat(search.find(KEY)).hasValue(5);
  }

  // Only an earlier double post leaves two; adopting the oldest keeps every retry on the same one.
  @Test
  void twoOfOursAdoptTheFirstListed() {
    listing(review(7, BOT, body(OURS, KEY)), review(8, BOT, body(OURS, KEY)));

    assertThat(search.find(KEY)).hasValue(7);
  }

  @Test
  void aListingThatFailsIsThrownNeverAbsent() {
    TransientReviewException down =
        new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "GITHUB 502");
    when(github.listReviewsBy(PR, BOT)).thenThrow(down);

    assertThat(catchThrowable(() -> search.find(KEY))).isSameAs(down);
  }

  private void listing(PullRequestReview... reviews) {
    when(github.listReviewsBy(PR, BOT)).thenReturn(List.of(reviews));
  }

  private static PullRequestReview review(long id, String author, String body) {
    return new PullRequestReview(id, author, body);
  }

  private static String body(MarkerCodec codec, ReviewKey key) {
    return "**reviewbot** reviewed `" + key.headSha() + "`: no significant issues.\n\n" + codec.render(key);
  }

  private static MarkerCodec codec(String secret) {
    return new MarkerCodec(secret.getBytes(StandardCharsets.US_ASCII));
  }
}
