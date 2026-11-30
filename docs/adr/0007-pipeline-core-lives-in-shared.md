# 0007: Keep the pipeline core (dedup, lock, repositories) in `shared`, not in a new `core` module

- **Date:** 2026-11-30
- **Ticket:** E5-2
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
Both workers run the same review core (§2: "lives in `shared` (or a `core` module)"), and E5-2 adds its first Redis
services. E5-0 already put `ReviewRepository` in `shared`. The webhook gateway also depends on `shared`, and §2 gives it
no code path to `reviews`. The E1-5 question of where the core lives had been open since then.

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A (chosen): `shared` | no new module; next to `ReviewRepository` and the other core types | the gateway compiles against review code, so §2's rule is kept by a test, not the compiler |
| B: a new `core` module used by the two workers | the compiler keeps the gateway away from review code | a fifth module, and E5-0's `reviews` package moves there |

## Decision
Option A: the pipeline core lives in `shared`, because `ReviewRepository` already lives there.

## Consequences
- Positive: E5-5, E5-9a and E6 (retry-worker) reuse the same classes with no new module.
- Accepted cost: `webhook-gateway` could import review code; `GatewayBoundaryTest` fails the build if it does.
- Constraint: later pipeline classes go in `shared` too. A `core` module stays possible if the boundary test is not enough.

## Relation to the spec
Implements §2 within the freedom it leaves ("`shared` (or a `core` module)").

## Learning point
The new services belong where their repository already is.

## Revisit when
The gateway needs a dependency that pulls the pipeline in, or the boundary test gets exceptions.
