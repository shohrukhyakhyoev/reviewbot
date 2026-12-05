package dev.reviewbot.shared.pipeline;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentMap;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;

import dev.reviewbot.shared.github.CollaboratorPermission;
import dev.reviewbot.shared.keys.PrKey;

/**
 * §7.1 step 2.5 (O7): GitHub's permission answer per (installation, repo, author), in this worker's
 * memory only. Concurrent misses for one key share one GitHub call; a failed call is never cached.
 */
public final class AuthorPermissionCache {

  @FunctionalInterface
  public interface PermissionLookup {
    CollaboratorPermission fetch(PrKey pr, String login);
  }

  // GitHub logins are case-insensitive: "Alice" and "alice" are one person.
  private record Key(long installationId, String repoFullName, String login) {}

  private final AsyncCache<Key, CollaboratorPermission> cache;
  private final ConcurrentMap<Key, CompletableFuture<CollaboratorPermission>> entries;
  private final PermissionLookup lookup;

  public AuthorPermissionCache(
      PermissionLookup lookup, Duration ttl, int maxEntries, Ticker ticker) {
    this.lookup = lookup;
    this.cache =
        Caffeine.newBuilder()
            .maximumSize(maxEntries)
            .expireAfterWrite(ttl)
            .ticker(ticker)
            // Housekeeping on the caller's thread: no common-pool tasks, deterministic in tests.
            .executor(Runnable::run)
            .buildAsync();
    this.entries = cache.asMap();
  }

  public CollaboratorPermission permission(PrKey pr, String login) {
    Key key = new Key(pr.installationId(), pr.repoFullName(), login.toLowerCase(Locale.ROOT));
    CompletableFuture<CollaboratorPermission> mine = new CompletableFuture<>();
    CompletableFuture<CollaboratorPermission> existing = entries.putIfAbsent(key, mine);
    if (existing != null) {
      return await(existing);
    }
    // Loaded outside the map's lock: Caffeine's get(key, loader) runs the loader inside
    // ConcurrentHashMap.compute, whose synchronized bin lock would pin this virtual thread's carrier
    // for the whole GitHub call (Java 21).
    try {
      CollaboratorPermission permission = lookup.fetch(pr, login);
      mine.complete(permission);
      return permission;
    } catch (RuntimeException | Error e) {
      mine.completeExceptionally(e);
      entries.remove(key, mine);
      throw e;
    }
  }

  long size() {
    cache.synchronous().cleanUp();
    return cache.synchronous().estimatedSize();
  }

  private static CollaboratorPermission await(CompletableFuture<CollaboratorPermission> loading) {
    try {
      return loading.join();
    } catch (CompletionException e) {
      // The loading caller's own failure, so a waiter classifies exactly as the loader did.
      if (e.getCause() instanceof RuntimeException cause) {
        throw cause;
      }
      if (e.getCause() instanceof Error cause) {
        throw cause;
      }
      throw e;
    }
  }
}
