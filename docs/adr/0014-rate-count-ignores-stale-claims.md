# 0014: The step-2 rate count ignores claims untouched for the stale-PROCESSING window

- **Date:** 2026-12-05
- **Ticket:** E5-4
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
§7.1 step 2 defers at 5 `PROCESSING`/`POSTING` rows per installation. A crashed worker leaves its rows `PROCESSING`;
§17 row 6 heals them when the redelivery reaches step 6. Counted literally, the dead rows hold the cap shut, so the
installation's events defer until the 2 h SLA dead-letters them (review finding R1; Appendix #4).

## Options considered
| Option | Pros | Cons |
|---|---|---|
| Count every claimed row (§7.1 literal) | exact to the spec text | a crash with 5 claims freezes the installation until its events dead-letter |
| Count only claims touched within §12 `staleProcessing` (10 min) | heals by itself; one config value with the stale alert | still frozen up to 10 min after a crash |
| Exclude this PR's own rows | heals at once on redelivery | rows of PRs whose events moved on still block others |

## Decision
Count only claims updated within the last 10 minutes (§12 `staleProcessing`), so that stale rows from a crash no
longer count as active and new events are not deferred because of them.

## Consequences
- Positive: derived state that heals by itself again (Appendix #4); the alert and the gate share one value.
- Negative / accepted cost: up to 10 min of deferral after a crash; a live claim untouched for 10 min would stop
  counting (impossible today: the LLM call times out at 120 s).
- Constraint for future tickets: every write to a claimed row must touch `updated_at`, or a live claim drops out.

## Relation to the spec
Deviates from §7.1 step 2's literal SQL to keep §17 row 6 and Appendix #4: spec-update candidate §7.1 step 2.

## Learning point
It protects against stale PROCESSING rows. Without the window, after a crash new events beyond the cap of 5 go to
deferral and retry when they should not: of those 5 rows, say 3 are stale and only 2 are really active. The time
window stops us from deferring events because stale rows look active.

## Revisit when
A step may leave a claim untouched longer than `staleProcessing`, or v2 fencing changes stale takeover.
