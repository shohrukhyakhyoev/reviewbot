# 0009: Park a review when KMS is down, instead of failing or retrying it

- **Date:** 2026-12-03
- **Ticket:** E5-3
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
Step 10 decrypts the BYOK key through KMS. KMS can fail in two ways: no verdict (timeout, throttling, 5xx, our own
IAM or config) or a verdict that the stored blob is not decryptable. The ticket says "decrypt failures ⇒
`MISSING_OR_INVALID_API_KEY`", but §10.1 and §11.2 have no KMS row, so the outage case was open.

## Options considered
| Option | Pros | Cons |
|---|---|---|
| TERMINAL(MISSING_OR_INVALID_API_KEY) | simple; matches the ticket's wording | a KMS outage sends every customer's PR to the DLQ, labelled "invalid key" |
| TRANSIENT | retried automatically | each retry spends the record's error budget; a long outage exhausts it |
| BREAKER_PARKED(kms) | waits without spending the budget (§11.2) | needs `Dependency.KMS`; a permanent fault parks forever |

## Decision
Park on KMS when KMS gives no verdict, because KMS is down; retries would waste the budget. A rejected blob stays
TERMINAL(MISSING_OR_INVALID_API_KEY).

## Consequences
- Positive: an outage costs no retry budget and puts nothing in the DLQ; the customer's key is not called invalid.
- Negative / accepted cost: broken IAM or config looks like an outage and parks forever without counters.
- Constraint for future tickets: E7 must alert on KMS parks; E8 has no KMS health check or pause (PROGRESS deferred).

## Relation to the spec
Within the freedom §10.1/§11.2 leave (no KMS row); deviates from the ticket's wording. `Dependency.KMS` is not in the
spec: spec-update candidate.

## Learning point
KMS being down is a dependency outage: parking waits for it, while retries would waste the record's budget.

## Revisit when
E8 adds dependency health checks, or E7 shows KMS parks lasting longer than a breaker cooldown.
