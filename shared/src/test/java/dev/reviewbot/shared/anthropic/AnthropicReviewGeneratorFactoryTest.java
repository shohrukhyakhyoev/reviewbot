package dev.reviewbot.shared.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import dev.reviewbot.shared.config.LimitsFixtures;
import dev.reviewbot.shared.crypto.FakeKmsKeyProvider;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.review.Diff;
import dev.reviewbot.shared.review.DiffFile;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.ReviewContext;
import dev.reviewbot.shared.reviews.PostgresTestSupport;

class AnthropicReviewGeneratorFactoryTest extends PostgresTestSupport {

  private static final long INSTALLATION = 42L;
  private static final ReviewContext CONTEXT =
      new ReviewContext(new PrKey(INSTALLATION, "acme/app", 7), null, "abc123", 1);
  private static final ModelRef SONNET = new ModelRef("claude-sonnet-4-6");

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

  // No key is stored, so a diff that got past the guard would fail with MISSING_OR_INVALID_API_KEY.
  @Test
  void anOversizedDiffIsRefusedBeforeTheKeyIsRead() {
    assertThat(failureOf(diffOf(600_000))).isEqualTo(FailureClass.DIFF_TOO_LARGE);
  }

  @Test
  void aDiffThatFitsReachesTheAdapter() {
    assertThat(failureOf(diffOf(1_000))).isEqualTo(FailureClass.MISSING_OR_INVALID_API_KEY);
  }

  private FailureClass failureOf(Diff diff) {
    return catchThrowableOfType(
            () -> factory.generatorFor(INSTALLATION).generate(diff, CONTEXT, SONNET),
            TerminalReviewException.class)
        .failureClass();
  }

  private static Diff diffOf(int patchChars) {
    return new Diff(List.of(new DiffFile("src/Pay.java", "+".repeat(patchChars), "modified")));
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
        CallDecorator.none(),
        LimitsFixtures.defaults());
  }
}
