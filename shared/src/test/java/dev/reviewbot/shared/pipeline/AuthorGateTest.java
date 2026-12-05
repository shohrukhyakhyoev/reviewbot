package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import com.github.benmanes.caffeine.cache.Ticker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.reviewbot.shared.config.ReviewAuthors;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.github.CollaboratorPermission;
import dev.reviewbot.shared.keys.PrKey;

class AuthorGateTest {

  private static final PrKey PR = new PrKey(12345L, "acme/app", 17);

  private final AtomicInteger lookups = new AtomicInteger();

  private AuthorGate gateWhereGitHubSays(CollaboratorPermission permission) {
    return gateOver(
        (pr, login) -> {
          lookups.incrementAndGet();
          return permission;
        });
  }

  private AuthorGate gateWhereGitHubFails(RuntimeException failure) {
    return gateOver(
        (pr, login) -> {
          lookups.incrementAndGet();
          throw failure;
        });
  }

  private static AuthorGate gateOver(AuthorPermissionCache.PermissionLookup lookup) {
    return new AuthorGate(
        new AuthorPermissionCache(lookup, Duration.ofMinutes(5), 100, Ticker.systemTicker()));
  }

  @Test
  void policyAllAdmitsAnyoneWithoutAskingGitHub() {
    AuthorGate gate =
        gateWhereGitHubFails(
            new DependencyUnavailableException(Dependency.GITHUB, new IllegalStateException("open")));

    assertThat(gate.isAllowed(PR, "mallory", null, ReviewAuthors.ALL)).isTrue();
    assertThat(lookups).hasValue(0);
  }

  @ParameterizedTest
  @EnumSource(names = {"ADMIN", "WRITE"})
  void underWriteAnAuthorWithWriteAccessIsAllowed(CollaboratorPermission permission) {
    assertThat(gateWhereGitHubSays(permission).isAllowed(PR, "alice", "MEMBER", ReviewAuthors.WRITE))
        .isTrue();
  }

  // A prior merge does not count under `write`: only the permission does.
  @ParameterizedTest
  @EnumSource(names = {"READ", "NONE"})
  void underWriteAPriorContributorWithoutWriteAccessIsDenied(CollaboratorPermission permission) {
    assertThat(
            gateWhereGitHubSays(permission)
                .isAllowed(PR, "dave", AuthorGate.PRIOR_CONTRIBUTOR, ReviewAuthors.WRITE))
        .isFalse();
  }

  @Test
  void underContributorsAPriorContributorIsAllowedWithoutAskingGitHub() {
    AuthorGate gate =
        gateWhereGitHubFails(new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "502"));

    assertThat(gate.isAllowed(PR, "dave", AuthorGate.PRIOR_CONTRIBUTOR, ReviewAuthors.CONTRIBUTORS))
        .isTrue();
    assertThat(lookups).hasValue(0);
  }

  @Test
  void underContributorsWriteAccessIsEnoughWithoutAPriorMerge() {
    AuthorGate gate = gateWhereGitHubSays(CollaboratorPermission.WRITE);

    assertThat(gate.isAllowed(PR, "erin", "MEMBER", ReviewAuthors.CONTRIBUTORS)).isTrue();
    assertThat(lookups).hasValue(1);
  }

  // FIRST_TIME_CONTRIBUTOR contains the word but means nothing merged yet; null = GitHub sent none.
  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"FIRST_TIME_CONTRIBUTOR", "FIRST_TIMER", "MEMBER", "COLLABORATOR", "NONE"})
  void underContributorsAnyOtherAssociationWithoutWriteAccessIsDenied(String association) {
    AuthorGate gate = gateWhereGitHubSays(CollaboratorPermission.READ);

    assertThat(gate.isAllowed(PR, "bob", association, ReviewAuthors.CONTRIBUTORS)).isFalse();
    assertThat(lookups).hasValue(1);
  }

  // A GitHub blip must retry the event; a "no" would skip the PR for good.
  @ParameterizedTest
  @MethodSource("lookupFailures")
  void aFailingPermissionLookupIsThrownNotDenied(ReviewAuthors policy, RuntimeException failure) {
    AuthorGate gate = gateWhereGitHubFails(failure);

    assertThat(catchThrowable(() -> gate.isAllowed(PR, "alice", "MEMBER", policy)))
        .isSameAs(failure);
  }

  static Stream<Arguments> lookupFailures() {
    RuntimeException blip = new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "502");
    RuntimeException breakerOpen =
        new DependencyUnavailableException(Dependency.GITHUB, new IllegalStateException("open"));
    return Stream.of(
        Arguments.of(ReviewAuthors.WRITE, blip),
        Arguments.of(ReviewAuthors.WRITE, breakerOpen),
        Arguments.of(ReviewAuthors.CONTRIBUTORS, blip),
        Arguments.of(ReviewAuthors.CONTRIBUTORS, breakerOpen));
  }
}
