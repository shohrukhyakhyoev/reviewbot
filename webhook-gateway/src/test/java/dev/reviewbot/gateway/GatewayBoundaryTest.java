package dev.reviewbot.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * §2: the gateway has no code path to the reviews table. {@code shared} is one jar for all modules,
 * so this lists what the gateway may use from it; anything new must be added here on purpose.
 */
class GatewayBoundaryTest {

  private static final Pattern SHARED_REFERENCE =
      Pattern.compile("dev[.]reviewbot[.]shared[.][a-zA-Z0-9_.]*");

  private static final List<String> ALLOWED_PACKAGES =
      List.of(
          "dev.reviewbot.shared.config.",
          "dev.reviewbot.shared.envelope.",
          "dev.reviewbot.shared.headers.",
          "dev.reviewbot.shared.keys.");

  private static final List<String> ALLOWED_CLASSES =
      List.of(
          "dev.reviewbot.shared.redis.RedissonClients", "dev.reviewbot.shared.kafka.ProducerSettings");

  @Test
  void theGatewayUsesOnlyTheSharedCodeItMay() throws IOException {
    Path sources = Path.of(System.getProperty("user.dir"), "src", "main", "java");
    try (Stream<Path> files = Files.walk(sources)) {
      List<String> offenders =
          files
              .filter(file -> file.toString().endsWith(".java"))
              .flatMap(this::sharedReferences)
              .filter(reference -> !isAllowed(reference))
              .distinct()
              .toList();

      assertThat(offenders).isEmpty();
    }
  }

  @Test
  void aWildcardImportOrReviewClassWouldBeCaught() {
    assertThat(isAllowed("dev.reviewbot.shared.redis.")).isFalse();
    assertThat(isAllowed("dev.reviewbot.shared.redis.ReviewLockService")).isFalse();
    assertThat(isAllowed("dev.reviewbot.shared.reviews.ReviewRepository")).isFalse();
    assertThat(isAllowed("dev.reviewbot.shared.redis.RedissonClients")).isTrue();
    assertThat(isAllowed("dev.reviewbot.shared.keys.PrKey")).isTrue();
  }

  private Stream<String> sharedReferences(Path file) {
    try {
      Matcher matcher = SHARED_REFERENCE.matcher(Files.readString(file));
      return matcher.results().map(result -> result.group());
    } catch (IOException e) {
      throw new IllegalStateException("cannot read " + file, e);
    }
  }

  private static boolean isAllowed(String reference) {
    return ALLOWED_CLASSES.contains(reference)
        || ALLOWED_PACKAGES.stream().anyMatch(reference::startsWith);
  }
}
