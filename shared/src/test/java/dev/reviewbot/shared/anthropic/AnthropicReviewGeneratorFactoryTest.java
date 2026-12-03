package dev.reviewbot.shared.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import dev.reviewbot.shared.crypto.FakeKmsKeyProvider;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.reviews.PostgresTestSupport;

class AnthropicReviewGeneratorFactoryTest extends PostgresTestSupport {

  private static final long INSTALLATION = 42L;

  private final AnthropicReviewGeneratorFactory factory = factoryOn(JDBC);

  @Test
  void theRepoOverrideBeatsTheInstallationDefault() {
    insertInstallation("claude-opus-5-5");

    assertThat(factory.modelFor(INSTALLATION, "claude-haiku-5-5"))
        .isEqualTo(new ModelRef("claude-haiku-5-5"));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " "})
  void withoutAnOverrideTheInstallationDefaultIsUsed(String override) {
    insertInstallation("claude-opus-5-5");

    assertThat(factory.modelFor(INSTALLATION, override)).isEqualTo(new ModelRef("claude-opus-5-5"));
  }

  @Test
  void anUnknownInstallationGetsTheColumnDefault() {
    assertThat(factory.modelFor(INSTALLATION, null)).isEqualTo(new ModelRef("claude-sonnet-4-6"));
  }

  @Test
  void aDatabaseOutageParksInsteadOfFailingTheReview() {
    JdbcTemplate nothingListens =
        new JdbcTemplate(new DriverManagerDataSource("jdbc:postgresql://localhost:1/x", "u", "p"));

    DependencyUnavailableException e =
        catchThrowableOfType(
            () -> factoryOn(nothingListens).modelFor(INSTALLATION, null),
            DependencyUnavailableException.class);

    assertThat(e.dependency()).isEqualTo(Dependency.POSTGRES);
  }

  @Test
  void everyInstallationGetsItsOwnGenerator() {
    assertThat(factory.generatorFor(1L)).isNotSameAs(factory.generatorFor(2L));
  }

  private static void insertInstallation(String defaultModel) {
    JDBC.update(
        "INSERT INTO installations (installation_id, default_model) VALUES (?, ?)",
        INSTALLATION,
        defaultModel);
  }

  private static AnthropicReviewGeneratorFactory factoryOn(JdbcTemplate jdbc) {
    return new AnthropicReviewGeneratorFactory(
        new InstallationRepository(jdbc),
        new KeyCryptoService(new FakeKmsKeyProvider()),
        new ReviewPromptBuilder(),
        new AnthropicMessagesClient(
            "http://localhost:1", Duration.ofSeconds(1), Clock.systemUTC()),
        CallDecorator.none());
  }
}
