package dev.reviewbot.shared.github;

import java.util.Objects;

/**
 * The login our App posts reviews under (O9): checked once against GitHub at startup, then fixed
 * for the process. A wrong login would make the marker filter match nothing, silently (S-2).
 */
public final class BotIdentity {

  private static final String BOT_SUFFIX = "[bot]";

  private final String login;

  private BotIdentity(String login) {
    this.login = login;
  }

  /** Throws, failing the boot, unless {@code configuredLogin} is exactly this App's bot user. */
  public static BotIdentity verified(String configuredLogin, GitHubClient github) {
    if (configuredLogin == null || configuredLogin.isBlank()) {
      throw new IllegalArgumentException("the bot login must be configured");
    }
    String actual = Objects.requireNonNull(github, "github").appSlug() + BOT_SUFFIX;
    if (!actual.equals(configuredLogin)) {
      throw new IllegalStateException(
          "configured bot login '" + configuredLogin + "' is not this App's bot user '" + actual + "'");
    }
    return new BotIdentity(actual);
  }

  public boolean wrote(PullRequestReview review) {
    return login.equals(review.authorLogin());
  }

  public String login() {
    return login;
  }
}
