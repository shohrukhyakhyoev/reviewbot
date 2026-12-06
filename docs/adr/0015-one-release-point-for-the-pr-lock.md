# 0015: Release the PR lock in one place, a `finally` that runs after the §7.2 actions

- **Date:** 2026-12-06
- **Ticket:** E5-5
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
Step 5 takes the cross-instance PR lock without a lease (watchdog, ADR 0008), so a lock that live code forgets to
release stays held until the process restarts. Step 13 unlocks only after the dedup marker (I8), and §7.2 unlocks only
after the row write and the retry/DLQ produce. The engine calls its outcome handler after the pipeline returns, so a
release inside the pipeline came before those actions: another worker could take over a row still being parked (R1).

## Options considered
| Option | Pros | Cons |
|---|---|---|
| One `finally` in `LockedReview`; finalize writes DB → marker and returns; §7.2 actions run inside the `try` | one release point; I8 and §7.2's order hold by structure; row ownership is known where the actions run | lock held up to one produce deadline longer; engine handler only meters a `HandledOutcome` |
| Finalize unlocks, a guarded `finally` as safety net | matches step 13's wording | two release sites, a "still held?" flag; a double release logs a false "lock lost" |
| Hand the lock to the engine's outcome handler | engine handler stays the §7.2 actor | the Kafka engine learns about Redis locks; throw paths need a second release |

## Decision
The `finally` is the only release, and it runs after the marker. The §7.2 actions run inside the lock, because that
keeps one release point and makes the caller know whether this attempt owns the row (R2).

## Consequences
- Positive: no exit after acquisition leaks the lock, an `Error` included; row → produce → unlock by structure.
- Negative / accepted cost: the next event for the PR defers while a produce runs (≤ 5 s).
- Constraint for future tickets: E5-9a's finalize never unlocks; the engine handler only meters and completes a
  `HandledOutcome` and acts only on gate Stops and throws; `OutcomeActions` throws only if nothing was produced (E5-9b).

## Relation to the spec
Implements §7.1 steps 5 and 13 and §7.2's unlock-last order within the freedom they leave.

## Learning point
A hand-written release before every return leaks the lock on the next new return or on an exception, so release it in
one place every exit passes, as `markComplete` does for the permit: only in the `finally`. Unlocking before the row is
parked lets another worker break the row.

## Revisit when
The v2 fence (§13.3) lands, or lock hold time during the produce starts to defer PRs noticeably.
