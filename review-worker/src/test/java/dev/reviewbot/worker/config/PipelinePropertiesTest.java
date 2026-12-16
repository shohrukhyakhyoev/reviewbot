package dev.reviewbot.worker.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PipelinePropertiesTest {

  private static final String PEM = "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----";
  private static final String SECRET = "0123456789abcdef0123456789abcdef";

  @Test
  void aMissingBotLoginFailsAtBindNamingTheEnvVariable() {
    assertThatThrownBy(() -> withBotLogin(" "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("REVIEWBOT_BOT_LOGIN");
  }

  @Test
  void anUnsetAppIdFailsAtBind() {
    assertThatThrownBy(
            () ->
                new PipelineProperties(
                    0, PEM, "https://api.github.com", "reviewbot[bot]", SECRET,
                    "https://api.anthropic.com", "eu-central-1", "alias/k", null))
        .hasMessageContaining("GITHUB_APP_ID");
  }

  @Test
  void theKeyAndTheMarkerSecretNeverReachToString() {
    String printed = withBotLogin("reviewbot[bot]").toString();

    assertThat(printed).doesNotContain(PEM).doesNotContain("AAAA").doesNotContain(SECRET);
    assertThat(printed).contains("reviewbot[bot]");
  }

  @Test
  void aKmsEndpointIsUsedOnlyWhenOneIsGiven() {
    assertThat(withBotLogin("reviewbot[bot]").hasKmsEndpoint()).isFalse();
    assertThat(
            new PipelineProperties(
                    1, PEM, "https://api.github.com", "reviewbot[bot]", SECRET,
                    "https://api.anthropic.com", "eu-central-1", "alias/k", "http://localhost:4566")
                .hasKmsEndpoint())
        .isTrue();
  }

  private static PipelineProperties withBotLogin(String login) {
    return new PipelineProperties(
        1, PEM, "https://api.github.com", login, SECRET, "https://api.anthropic.com",
        "eu-central-1", "alias/k", "");
  }
}
