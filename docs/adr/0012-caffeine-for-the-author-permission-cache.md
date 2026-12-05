# 0012: Build the author-permission cache on Caffeine, not a hand-rolled map

- **Date:** 2026-12-05
- **Ticket:** E5-4
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
§7.1 step 2.5 (O7) caches GitHub's permission per (installation, repo, author) in memory per worker: 5 min TTL,
bounded, shared by concurrent drainers. It needs four things at once: a size bound, a TTL, thread safety, and one
GitHub call per key when several drainers miss together. A failed lookup must never be cached. The spec leaves the
implementation open.

## Options considered
| Option | Pros | Cons |
|---|---|---|
| Hand-rolled (`ConcurrentHashMap` + timestamps + eviction) | no dependency; full control | bound, TTL, concurrency and single-flight are each easy to get subtly wrong |
| Caffeine | bound, TTL and eviction are tested library code; injectable `Ticker` for tests | a new dependency; its usual `get(key, loader)` loads inside a synchronized bin and would pin the carrier |

## Decision
Caffeine, because hand-rolling a bounded TTL cache with concurrency is error-prone: we may miss handling some case.

## Consequences
- Positive: eviction and expiry are library code; tests move a fake `Ticker` instead of sleeping.
- Negative / accepted cost: one more dependency in `shared`; we do not use `get(key, loader)`, but put a
  `CompletableFuture` with `putIfAbsent` and load outside the lock (`AuthorPermissionCache.java:51`), about 15 lines.
- Constraint for future tickets: never call a blocking loader through Caffeine's `get`/`compute` on Java 21.

## Relation to the spec
Implements §7.1 step 2.5 / O7 and the §12 cache row within the freedom they leave.

## Learning point
Hand-rolling a bounded TTL cache with concurrency is error-prone: we may miss handling some case.

## Revisit when
The project moves to Java 24+ (JEP 491 ends synchronized pinning), or the cache needs sharing across workers.
