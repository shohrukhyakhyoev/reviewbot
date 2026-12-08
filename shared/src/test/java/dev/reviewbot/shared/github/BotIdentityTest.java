package dev.reviewbot.shared.github;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static dev.reviewbot.shared.github.GitHubWireMock.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;

import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import dev.reviewbot.shared.failure.ReviewFailureException;

/** O9: the configured bot login is checked once against GitHub's own answer, or the boot fails. */
class BotIdentityTest {

  @RegisterExtension
  static final WireMockExtension GITHUB =
      WireMockExtension.newInstance().options(WireMockConfiguration.wireMockConfig().dynamicPort()).build();

  private final GitHubClient github =
      GitHubWireMock.client(
          GITHUB,
          Duration.ofSeconds(2),
          new MutableClock(Instant.parse("2026-12-08T10:00:00Z")),
          new CountingDecorator(),
          new RecordingGitHubMetrics());

  @Test
  void theAppsSlugWithTheBotSuffixIsAcceptedAndAskedAsTheAppItself() {
    appSlugIs("reviewbot");

    BotIdentity bot = BotIdentity.verified("reviewbot[bot]", github);

    assertThat(bot.login()).isEqualTo("reviewbot[bot]");
    GITHUB.verify(1, getRequestedFor(urlEqualTo("/app")).withHeader("Authorization", matching("Bearer ey.+")));
    GITHUB.verify(0, postRequestedFor(urlMatching("/app/installations/.*")));
  }

  @Test
  void aLoginThatIsNotOurBotFailsTheBootNamingBoth() {
    appSlugIs("reviewbot");

    Throwable boot = catchThrowable(() -> BotIdentity.verified("reviewbot-bot", github));

    assertThat(boot).isInstanceOf(IllegalStateException.class).hasMessageContaining("reviewbot-bot").hasMessageContaining("reviewbot[bot]");
  }

  @Test
  void theSlugWithoutTheBotSuffixFailsTheBoot() {
    appSlugIs("reviewbot");

    assertThat(catchThrowable(() -> BotIdentity.verified("reviewbot", github))).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aLoginThatDiffersOnlyInCaseFailsTheBoot() {
    appSlugIs("reviewbot");

    assertThat(catchThrowable(() -> BotIdentity.verified("ReviewBot[bot]", github))).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aMissingLoginFailsBeforeAskingGitHub() {
    assertThat(catchThrowable(() -> BotIdentity.verified(" ", github))).isInstanceOf(IllegalArgumentException.class);
    assertThat(catchThrowable(() -> BotIdentity.verified(null, github))).isInstanceOf(IllegalArgumentException.class);
    GITHUB.verify(0, getRequestedFor(urlEqualTo("/app")));
  }

  // Unchecked is never "assume it is right": a filter on a wrong login would match nothing.
  @Test
  void aGitHubThatCannotAnswerFailsTheBoot() {
    GITHUB.stubFor(get(urlEqualTo("/app")).willReturn(json(503, "{}")));

    assertThat(catchThrowable(() -> BotIdentity.verified("reviewbot[bot]", github))).isInstanceOf(ReviewFailureException.class);
  }

  @Test
  void onlyTheExactLoginWroteAReview() {
    appSlugIs("reviewbot");
    BotIdentity bot = BotIdentity.verified("reviewbot[bot]", github);

    assertThat(bot.wrote(new PullRequestReview(1, "reviewbot[bot]", ""))).isTrue();
    assertThat(bot.wrote(new PullRequestReview(2, "reviewbot", ""))).isFalse();
    assertThat(bot.wrote(new PullRequestReview(3, "", ""))).isFalse();
    GITHUB.verify(1, getRequestedFor(urlEqualTo("/app")));
  }

  // R1: a MarkerSearch needs a BotIdentity, and verified() is the only way to get one, so a worker
  // cannot wire the guard with an unchecked login.
  @Test
  void theOnlyWayToABotIdentityIsTheBootCheck() {
    assertThat(BotIdentity.class.getConstructors()).isEmpty();
    assertThat(
            Arrays.stream(BotIdentity.class.getMethods())
                .filter(m -> Modifier.isStatic(m.getModifiers()))
                .filter(m -> m.getReturnType() == BotIdentity.class)
                .map(Method::getName))
        .containsExactly("verified");
  }

  private static void appSlugIs(String slug) {
    GITHUB.stubFor(get(urlEqualTo("/app")).willReturn(json(200, "{\"id\":123456,\"slug\":\"" + slug + "\"}")));
  }
}
