package dev.reviewbot.shared.github;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class GitHubHttpOriginTest {

  @ParameterizedTest(name = "{0} vs {1} -> {2}")
  @CsvSource({
    "https://api.github.com, https://api.github.com/x?page=2, true",
    "https://API.GitHub.com, https://api.github.com/x?page=2, true",
    "HTTPS://api.github.com, https://api.github.com/x?page=2, true",
    "https://ghe.corp:443/api/v3, https://ghe.corp/api/v3/x?page=2, true",
    "https://ghe.corp/api/v3, https://ghe.corp:443/api/v3/x?page=2, true",
    "http://localhost:8080, http://localhost:8080/x, true",
    "https://api.github.com, https://api.github.com.attacker.example/x, false",
    "https://api.github.com, http://api.github.com/x, false",
    "https://api.github.com, https://api.github.com:8443/x, false",
  })
  void theTokenFollowsOnlyLinksOnOurOwnHost(String base, String link, boolean own) {
    GitHubHttp http =
        new GitHubHttp(
            base, Duration.ofSeconds(1), Duration.ofSeconds(1), new CountingDecorator(), Clock.systemUTC());

    assertThat(http.isOwnOrigin(URI.create(link))).isEqualTo(own);
  }
}
