# 0019: The job's result says whether its outcome was already acted on; the engine acts only on the rest

- **Date:** 2026-12-16
- **Ticket:** E5-9a
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)
- **Problem class:** `retry-dlq-topology` (each outcome acted on exactly once: retry, DLQ or nothing)

## Context
§7.2 actions (row writes, a produce to retry or the DLQ) for an outcome reached on a claimed row run inside the PR lock, before its one release (ADR 0015). Other outcomes never reach the lock: a gate Stop, poison bytes, a superseded record, a throw. The engine's completion handler sees both kinds. If it acts on an outcome that was already acted on, the event is filed twice (two retry records). If it skips one that wasn't, the event is lost (I5).

## Options considered
| Option | Pros | Cons |
|---|---|---|
| (a) `JobExecutor` returns a sealed `ReviewResult`: `HandledOutcome` or `UnhandledOutcome`; the engine handler acts only on `UnhandledOutcome` | the compiler forces every caller to say which; the drainer's single catch-all stays the only one | every worker's handler must act on unhandled outcomes (E6 reuses the filing from `shared`) |
| (b) the pipeline acts on every outcome itself; the engine never acts | one place acts | a second catch-all inside the pipeline, beside the drainer's |
| (c) the engine acts on every outcome | one place acts | actions run outside the PR lock: reopens E5-5's takeover race (ADR 0015) |

## Decision
(a). "(b) needs a second catch-all inside the pipeline." Whoever acted says so in the return value; the engine acts only on what nobody acted on.

## Consequences
- Positive: an outcome is acted on once; the drainer's catch-all classifies everything thrown; the type, not a convention, carries the fact.
- Negative / accepted cost: two kinds of result to construct correctly; a wrong `UnhandledOutcome` from inside the lock files twice.
- Constraint for future tickets: E5-9b's lock actions return `HandledOutcome`; the engine handler's unhandled filing moves to `shared` for the retry worker (E6).

## Relation to the spec
Implements §7.2 and I5 within the freedom the spec leaves (it fixes what each outcome does, not where the decision travels).

## Learning point
A refund handler that already refunded inside its transaction must tell the framework so, or the framework's retry or dead-letter acts again: "refund already done, so it must not retry or dead-letter."

## Revisit when
A third place can act on an outcome (for example a batch path) or the lock no longer wraps the §7.2 actions.
