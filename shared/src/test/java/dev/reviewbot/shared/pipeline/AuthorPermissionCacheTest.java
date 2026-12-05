package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import com.github.benmanes.caffeine.cache.Ticker;
import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.github.CollaboratorPermission;
import dev.reviewbot.shared.keys.PrKey;

class AuthorPermissionCacheTest {

  private static final Duration TTL = Duration.ofMinutes(5);
  private static final PrKey PR = new PrKey(12345L, "acme/app", 17);

  private final FakeTicker ticker = new FakeTicker();
  private final AtomicInteger fetches = new AtomicInteger();

  private AuthorPermissionCache cacheAnswering(CollaboratorPermission answer, int maxEntries) {
    return new AuthorPermissionCache(
        (pr, login) -> {
          fetches.incrementAndGet();
          return answer;
        },
        TTL,
        maxEntries,
        ticker);
  }

  @Test
  void aSecondLookupWithinTheTtlAsksGitHubOnce() {
    AuthorPermissionCache cache = cacheAnswering(CollaboratorPermission.WRITE, 100);

    assertThat(cache.permission(PR, "alice")).isEqualTo(CollaboratorPermission.WRITE);
    ticker.advance(TTL.minusSeconds(1));
    assertThat(cache.permission(PR, "alice")).isEqualTo(CollaboratorPermission.WRITE);

    assertThat(fetches).hasValue(1);
  }

  @Test
  void anEntryOlderThanTheTtlIsFetchedAgain() {
    AuthorPermissionCache cache = cacheAnswering(CollaboratorPermission.WRITE, 100);

    cache.permission(PR, "alice");
    ticker.advance(TTL.plusSeconds(1));
    cache.permission(PR, "alice");

    assertThat(fetches).hasValue(2);
  }

  @Test
  void loginsDifferingOnlyInCaseShareAnEntry() {
    AuthorPermissionCache cache = cacheAnswering(CollaboratorPermission.WRITE, 100);

    cache.permission(PR, "Alice");
    cache.permission(PR, "alice");

    assertThat(fetches).hasValue(1);
  }

  @Test
  void theSameLoginInAnotherRepoOrInstallationIsItsOwnEntry() {
    AuthorPermissionCache cache = cacheAnswering(CollaboratorPermission.WRITE, 100);

    cache.permission(PR, "alice");
    cache.permission(new PrKey(12345L, "acme/other", 17), "alice");
    cache.permission(new PrKey(999L, "acme/app", 17), "alice");

    assertThat(fetches).hasValue(3);
  }

  @Test
  void theOtherPrsOfOneRepoShareTheAuthorsEntry() {
    AuthorPermissionCache cache = cacheAnswering(CollaboratorPermission.WRITE, 100);

    cache.permission(PR, "alice");
    cache.permission(new PrKey(12345L, "acme/app", 18), "alice");

    assertThat(fetches).hasValue(1);
  }

  @Test
  void theCacheNeverHoldsMoreThanItsBound() {
    AuthorPermissionCache cache = cacheAnswering(CollaboratorPermission.READ, 3);

    for (int i = 0; i < 50; i++) {
      cache.permission(PR, "user" + i);
    }

    assertThat(cache.size()).isLessThanOrEqualTo(3);
  }

  @Test
  void aFailedLookupIsRethrownAsIsAndNotCached() {
    TransientReviewException outage =
        new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "GITHUB 502");
    AtomicReference<RuntimeException> nextFailure = new AtomicReference<>(outage);
    AuthorPermissionCache cache =
        new AuthorPermissionCache(
            (pr, login) -> {
              fetches.incrementAndGet();
              RuntimeException failure = nextFailure.getAndSet(null);
              if (failure != null) {
                throw failure;
              }
              return CollaboratorPermission.WRITE;
            },
            TTL,
            100,
            ticker);

    assertThatThrownBy(() -> cache.permission(PR, "alice")).isSameAs(outage);
    assertThat(cache.permission(PR, "alice")).isEqualTo(CollaboratorPermission.WRITE);
    assertThat(fetches).hasValue(2);
  }

  @Test
  void concurrentMissesForOneAuthorShareOneGitHubCall() throws Exception {
    CountDownLatch fetching = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AuthorPermissionCache cache = blockingCache(fetching, release, CollaboratorPermission.WRITE);
    List<AtomicReference<Object>> results = new ArrayList<>();

    Thread loader = start(cache, results);
    assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();
    List<Thread> waiters = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      waiters.add(start(cache, results));
    }
    for (Thread waiter : waiters) {
      awaitParked(waiter);
    }
    release.countDown();
    loader.join(5_000);
    for (Thread waiter : waiters) {
      waiter.join(5_000);
    }

    assertThat(fetches).hasValue(1);
    assertThat(results).extracting(AtomicReference::get).containsOnly(CollaboratorPermission.WRITE);
  }

  @Test
  void waitersOnAFailingLookupSeeTheLoadersOwnFailure() throws Exception {
    CountDownLatch fetching = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    TransientReviewException outage =
        new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "GITHUB 502");
    AuthorPermissionCache cache =
        new AuthorPermissionCache(
            (pr, login) -> {
              fetches.incrementAndGet();
              fetching.countDown();
              awaitQuietly(release);
              throw outage;
            },
            TTL,
            100,
            ticker);
    List<AtomicReference<Object>> results = new ArrayList<>();

    Thread loader = start(cache, results);
    assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();
    Thread waiter = start(cache, results);
    awaitParked(waiter);
    release.countDown();
    loader.join(5_000);
    waiter.join(5_000);

    assertThat(results).extracting(AtomicReference::get).containsOnly(outage);
    assertThat(fetches).hasValue(1);
  }

  private AuthorPermissionCache blockingCache(
      CountDownLatch fetching, CountDownLatch release, CollaboratorPermission answer) {
    return new AuthorPermissionCache(
        (pr, login) -> {
          fetches.incrementAndGet();
          fetching.countDown();
          awaitQuietly(release);
          return answer;
        },
        TTL,
        100,
        ticker);
  }

  private static Thread start(AuthorPermissionCache cache, List<AtomicReference<Object>> results) {
    AtomicReference<Object> result = new AtomicReference<>();
    synchronized (results) {
      results.add(result);
    }
    return Thread.ofPlatform()
        .start(
            () -> {
              try {
                result.set(cache.permission(PR, "alice"));
              } catch (RuntimeException e) {
                result.set(e);
              }
            });
  }

  // A waiter blocked in join() parks; only then is it certain to share the loader's call.
  private static void awaitParked(Thread thread) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (thread.getState() != Thread.State.WAITING) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("thread never parked: " + thread.getState());
      }
      Thread.onSpinWait();
    }
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static final class FakeTicker implements Ticker {
    private final AtomicLong nanos = new AtomicLong();

    @Override
    public long read() {
      return nanos.get();
    }

    void advance(Duration by) {
      nanos.addAndGet(by.toNanos());
    }
  }
}
