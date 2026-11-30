# 0008: Let Redisson's watchdog alone renew the PR lock, without our own heartbeat

- **Date:** 2026-11-30
- **Ticket:** E5-2
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
Redisson stops renewing a lock after one failed renewal (checked in its bytecode, measured on a real Redis). A Redis
pause of 2+ s at the moment a renewal is due therefore ends the lock within 30 s while its review still runs.
Claude's first fix was an own heartbeat per lock; the spec says "build the engine, buy the lock" (Appendix #6).

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A (chosen): the watchdog alone, single attempts | the spec's design, about 50 lines less, the 40 s test proves the watchdog | a Redis hiccup at a renewal can lose the lock; a duplicate comment is possible |
| B: an own heartbeat beside the watchdog | survives ~25 s of Redis trouble | a second renewal to maintain; it hides a broken watchdog from the tests |

## Decision
Option A. "I want a clean design and clean code for v1, and v2 may never come."

## Consequences
- Positive: the lock service is small and its failure answers are bounded by the §12 numbers.
- Accepted cost: one duplicate comment and one extra LLM bill, logged by `release` as "may have been reviewed twice".
  Trigger 1: any single failed renewal (one is due every 10 s): a Redis restart or failover of a few hundred ms, or a
  hang of 2+ s. Trigger 2: a late reply to the previous hold that arrives after the next hold of the PR was taken (a
  lost packet, a few hundred ms). Either ends the watchdog of the running review. A duplicate also needs a review still
  running 30 s later and another worker with an event of the same PR.
- Constraint: no retries on lock commands (they would multiply late replies).

## Relation to the spec
Follows Appendix #6 and §17 row 10's accepted residual (a whole-process stall); this adds a failed renewal to it.

## Learning point
A clean v1 is the spec's design, not more code around it; a visible, cosmetic failure can be accepted.

## Revisit when
"may have been reviewed twice" appears in the logs, or v2 (fence) is built.
