package dev.reviewbot.shared.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class InstallationTokenCacheTest {

  private static final long ACME = 42;
  private static final long GLOBEX = 77;
  private static final Instant T10_00 = Instant.parse("2026-12-03T10:00:00Z");

  private final MutableClock clock = new MutableClock(T10_00);
  private final Map<Long, AtomicInteger> exchanges = new ConcurrentHashMap<>();
  private final InstallationTokenCache cache = new InstallationTokenCache(this::exchange, clock);

  private InstallationToken exchange(long installationId) {
    int n = exchanges.computeIfAbsent(installationId, id -> new AtomicInteger()).incrementAndGet();
    return new InstallationToken("ghs_" + installationId + "_" + n, clock.instant().plus(Duration.ofHours(1)));
  }

  private int exchangesFor(long installationId) {
    return exchanges.getOrDefault(installationId, new AtomicInteger()).get();
  }

  @Test
  void theFirstCallExchangesAndLaterCallsReuse() {
    InstallationToken first = cache.get(ACME);
    clock.advance(Duration.ofMinutes(20));

    assertThat(cache.get(ACME)).isSameAs(first);
    assertThat(exchangesFor(ACME)).isEqualTo(1);
  }

  @Test
  void renewsOnTheFirstCallInsideTheLastFiveMinutes() {
    InstallationToken first = cache.get(ACME);

    clock.set(T10_00.plus(Duration.ofMinutes(54)).plusSeconds(59));
    assertThat(cache.get(ACME)).isSameAs(first);

    clock.set(T10_00.plus(Duration.ofMinutes(55)));
    assertThat(cache.get(ACME)).isNotSameAs(first);
    assertThat(exchangesFor(ACME)).isEqualTo(2);
  }

  @Test
  void eachInstallationHasItsOwnToken() {
    assertThat(cache.get(ACME).value()).isEqualTo("ghs_42_1");
    assertThat(cache.get(GLOBEX).value()).isEqualTo("ghs_77_1");
  }

  @Test
  void aFailedExchangeIsNotCachedSoTheNextCallTriesAgain() {
    AtomicInteger calls = new AtomicInteger();
    InstallationTokenCache flaky =
        new InstallationTokenCache(
            id -> {
              if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("GitHub down");
              }
              return exchange(id);
            },
            clock);

    assertThatThrownBy(() -> flaky.get(ACME)).hasMessage("GitHub down");
    assertThat(flaky.get(ACME).value()).isEqualTo("ghs_42_1");
  }

  @Test
  void aFailedEarlyRenewalKeepsTheStillValidTokenUntilItExpires() {
    AtomicInteger calls = new AtomicInteger();
    InstallationTokenCache flaky =
        new InstallationTokenCache(
            id -> {
              if (calls.incrementAndGet() > 1) {
                throw new IllegalStateException("GitHub down");
              }
              return exchange(id);
            },
            clock);
    InstallationToken first = flaky.get(ACME);

    clock.set(T10_00.plus(Duration.ofMinutes(56)));
    assertThat(flaky.get(ACME)).isSameAs(first);

    clock.set(T10_00.plus(Duration.ofHours(1)));
    assertThatThrownBy(() -> flaky.get(ACME)).hasMessage("GitHub down");
  }

  @Test
  void afterAFailedEarlyRenewalCallersDoNotRetryTheExchangeUntilTheBackoffEnds() {
    AtomicInteger calls = new AtomicInteger();
    InstallationTokenCache flaky =
        new InstallationTokenCache(
            id -> {
              if (calls.incrementAndGet() > 1) {
                throw new IllegalStateException("GitHub down");
              }
              return exchange(id);
            },
            clock);
    InstallationToken first = flaky.get(ACME);
    clock.set(T10_00.plus(Duration.ofMinutes(56)));
    flaky.get(ACME);

    clock.advance(InstallationTokenCache.RENEWAL_BACKOFF.minusSeconds(1));
    assertThat(flaky.get(ACME)).isSameAs(first);
    assertThat(flaky.get(ACME)).isSameAs(first);
    assertThat(calls).hasValue(2);

    clock.advance(Duration.ofSeconds(1));
    assertThat(flaky.get(ACME)).isSameAs(first);
    assertThat(calls).hasValue(3);
  }

  @Test
  void aRejectedTokenIsNotKeptWhenItsReplacementFails() {
    AtomicInteger calls = new AtomicInteger();
    InstallationTokenCache flaky =
        new InstallationTokenCache(
            id -> {
              if (calls.incrementAndGet() > 1) {
                throw new IllegalStateException("GitHub down");
              }
              return exchange(id);
            },
            clock);
    InstallationToken rejected = flaky.get(ACME);

    assertThatThrownBy(() -> flaky.replaceRejected(ACME, rejected)).hasMessage("GitHub down");
    assertThatThrownBy(() -> flaky.get(ACME)).hasMessage("GitHub down");
    assertThat(calls).hasValue(3);
  }

  @Test
  void aSuspectTokenSurvivesAFailedRenewal() {
    AtomicInteger calls = new AtomicInteger();
    InstallationTokenCache flaky =
        new InstallationTokenCache(
            id -> {
              if (calls.incrementAndGet() > 1) {
                throw new IllegalStateException("GitHub down");
              }
              return exchange(id);
            },
            clock);
    InstallationToken suspect = flaky.get(ACME);

    assertThatThrownBy(() -> flaky.renewSuspect(ACME, suspect)).hasMessage("GitHub down");
    assertThat(flaky.get(ACME)).isSameAs(suspect);
    assertThat(calls).hasValue(2);
  }

  @Test
  void aRejectionOfAnOlderTokenKeepsTheNewerOneEvenInItsLastMinutes() {
    InstallationToken older = cache.get(ACME);
    InstallationToken newer = cache.replaceRejected(ACME, older);
    clock.advance(Duration.ofMinutes(57));

    assertThat(cache.replaceRejected(ACME, older)).isSameAs(newer);
    assertThat(exchangesFor(ACME)).isEqualTo(2);
  }

  @Test
  void aRejectedTokenIsReplaced() {
    InstallationToken rejected = cache.get(ACME);

    InstallationToken replacement = cache.replaceRejected(ACME, rejected);

    assertThat(replacement).isNotSameAs(rejected);
    assertThat(cache.get(ACME)).isSameAs(replacement);
  }

  @Test
  void aTokenAnotherCallerAlreadyReplacedIsNotReplacedAgain() {
    InstallationToken rejected = cache.get(ACME);
    InstallationToken byOtherCaller = cache.replaceRejected(ACME, rejected);

    assertThat(cache.replaceRejected(ACME, rejected)).isSameAs(byOtherCaller);
    assertThat(exchangesFor(ACME)).isEqualTo(2);
  }

  @Test
  void twentyCallersAtOnceShareOneExchange() throws Exception {
    CountDownLatch inExchange = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger slowExchanges = new AtomicInteger();
    InstallationTokenCache slow =
        new InstallationTokenCache(
            id -> {
              slowExchanges.incrementAndGet();
              inExchange.countDown();
              await(release);
              return new InstallationToken("ghs_shared", clock.instant().plus(Duration.ofHours(1)));
            },
            clock);

    try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<InstallationToken>> results = new ArrayList<>();
      for (int i = 0; i < 20; i++) {
        results.add(threads.submit(() -> slow.get(ACME)));
      }
      assertThat(inExchange.await(5, TimeUnit.SECONDS)).isTrue();
      release.countDown();
      for (Future<InstallationToken> result : results) {
        assertThat(result.get(5, TimeUnit.SECONDS).value()).isEqualTo("ghs_shared");
      }
    }
    assertThat(slowExchanges).hasValue(1);
  }

  @Test
  void aHangingExchangeForOneInstallationDoesNotBlockAnother() throws Exception {
    CountDownLatch acmeInExchange = new CountDownLatch(1);
    CountDownLatch releaseAcme = new CountDownLatch(1);
    InstallationTokenCache mixed =
        new InstallationTokenCache(
            id -> {
              if (id == ACME) {
                acmeInExchange.countDown();
                await(releaseAcme);
              }
              return exchange(id);
            },
            clock);

    try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
      Future<InstallationToken> acme = threads.submit(() -> mixed.get(ACME));
      assertThat(acmeInExchange.await(5, TimeUnit.SECONDS)).isTrue();

      Future<InstallationToken> globex = threads.submit(() -> mixed.get(GLOBEX));

      assertThat(globex.get(5, TimeUnit.SECONDS).value()).isEqualTo("ghs_77_1");
      assertThat(acme.isDone()).isFalse();
      releaseAcme.countDown();
      assertThat(acme.get(5, TimeUnit.SECONDS).value()).isEqualTo("ghs_42_1");
    }
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("test latch never opened");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
