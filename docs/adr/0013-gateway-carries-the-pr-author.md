# 0013: The gateway carries the PR author in the envelope, so step 2.5 needs no extra GitHub call

- **Date:** 2026-12-05
- **Ticket:** E5-4
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
§7.1 step 2.5 asks GitHub for the PR author's permission, and it runs before step 3's PR fetch so an unauthorized
author costs no diff fetch and a keyless install no GitHub fetch beyond the permission call. The permission call needs
the author's login, but the §3.1 envelope has none. The `pull_request` webhook does carry it
(`pull_request.user.login`, `pull_request.author_association`).

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A: the gateway copies `author_login` + `author_association` into the envelope | no extra GitHub call; keeps the §7.1 order | fields not in §3.1; a contract change across gateway and worker |
| B: the worker fetches the PR before step 2.5 | envelope unchanged | one more GitHub call per event; breaks the keyless criterion and the §7.1 order |

## Decision
A: instead of an additional GitHub call to fetch the author login, we let the gateway add it.

## Consequences
- Positive: step 2.5 costs at most the permission call; a prior contributor under `contributors` costs none.
- Negative / accepted cost: two fields outside §3.1. They are optional (§3.3 rule 1), so an event from an older
  gateway or a replayed DLQ entry lacks them; for such an event the author check runs right after step 3's fetch, on
  the live PR's author (`ReviewGates.java:76`), with no extra call.
- Constraint for future tickets: never make `author_login` required; read it as "may be absent".

## Relation to the spec
Within the freedom §7.1 step 2.5 leaves; adds fields to §3.1 under §3.3's additive rule: spec-update candidate §3.1.

## Learning point
Instead of an additional GitHub call to fetch the author login, let the gateway add it.

## Revisit when
GitHub stops sending `user.login` in the `pull_request` webhook, or the envelope schema moves to version 2.
