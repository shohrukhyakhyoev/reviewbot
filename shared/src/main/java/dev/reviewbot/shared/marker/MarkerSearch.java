package dev.reviewbot.shared.marker;

import java.util.Objects;
import java.util.OptionalLong;

import dev.reviewbot.shared.github.BotIdentity;
import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.github.PullRequestReview;
import dev.reviewbot.shared.reviews.ReviewKey;

/** §7.1 12b: finds the review we already posted for one key, trusting only our bot's signed markers. */
public final class MarkerSearch {

  private final GitHubClient github;
  private final MarkerCodec markers;
  private final BotIdentity bot;

  public MarkerSearch(GitHubClient github, MarkerCodec markers, BotIdentity bot) {
    this.github = Objects.requireNonNull(github, "github");
    this.markers = Objects.requireNonNull(markers, "markers");
    this.bot = Objects.requireNonNull(bot, "bot");
  }

  /** Our review's GitHub id for exactly {@code key}; a listing that fails throws, never "absent". */
  public OptionalLong find(ReviewKey key) {
    return github.listReviewsBy(key.prKey(), bot.login()).stream()
        .filter(bot::wrote)
        .filter(review -> isMarkedFor(review, key))
        .mapToLong(PullRequestReview::id)
        .findFirst();
  }

  private boolean isMarkedFor(PullRequestReview review, ReviewKey key) {
    return markers.verify(review.body()).filter(key::equals).isPresent();
  }
}
