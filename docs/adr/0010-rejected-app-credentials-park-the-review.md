# 0010: Park a review when GitHub rejects our App credentials, instead of failing or retrying it

- **Date:** 2026-12-03
- **Ticket:** E5-1
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
Every installation token comes from one exchange signed with our App key (§6.2). If GitHub rejects the JWT twice
(the retry re-signs it), our app id, key or clock is wrong: every installation fails the same way, and no PR is at
fault. §10.1 has no row for it. Example: a wrong PEM is deployed Friday 18:00 and fixed at 19:30, with 500 PRs in
between.

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A: TERMINAL | simple | all 500 PRs go to the DLQ at once for our own config bug; a manual replay is needed |
| B: TRANSIENT | retried automatically | burns each PR's retry budget; all exhausted after ~21 min, before the fix |
| C: credential alert + BREAKER_PARKED(GITHUB) | no per-PR counters, nothing lost; retried at the breaker cooldown | parks forever if never fixed |

## Decision
C: parking keeps the PRs and doesn't burn their retries (`GitHubAppAuth.java:43`).

## Consequences
- Positive: a credential mistake costs no retry budget and puts nothing in the DLQ; the PRs are reviewed once it is fixed.
- Negative / accepted cost: a key that is never fixed parks every review forever; the `appCredentialsRejected` alert is what makes that safe.
- Constraint for future tickets: E7 must page on `appCredentialsRejected`; E8's GitHub breaker must accept this park.

## Relation to the spec
Within the freedom §10.1/§11.2 leave (no exchange-401 row). Same shape as ADR 0009 (KMS outage).

## Learning point
Parking keeps the PRs and doesn't burn their retries: when every PR fails because of our own config, retrying
each one only spends its budget before a human can fix it.

## Revisit when
E8 adds startup or health checks that catch bad credentials before any PR is taken.
