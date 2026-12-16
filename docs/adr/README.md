# Architecture Decision Records: implementation-level decisions

Template: `docs/learning/templates/adr.md`. File name: `NNNN-kebab-title.md` (4-digit, sequential).

**Three decision logs, one job each (no duplicated content, only links):**

| Log | Holds | Written by | Read by |
|---|---|---|---|
| `docs/spec.md` Appendix | Architecture decisions (why the system is shaped this way) | design session | everyone; read-only during implementation |
| `PROGRESS.md` › Key decisions log | Constraints future sessions must respect, ≤2 lines each, linking an ADR when one exists | Claude via `/close` | Claude (injected into every `/ticket` bundle) |
| `docs/adr/` (this folder) | Implementation choices between ≥2 viable options the spec left open, with the learning point | the human decides and signs off; Claude drafts (`/notes adr`) | the human, reviewers, Claude |

When an ADR is required: see `docs/learning/ticket-notes.md` (ADR column). `/close` checks it.

## Index

| # | Title | Ticket | Status |
|---|---|---|---|
| [0001](0001-one-deadline-for-gateway-produce.md) | Bound the gateway produce with one shared 5 s deadline | E3-3 | accepted |
| [0002](0002-seeded-random-property-tests.md) | Property-test the OffsetTracker with seeded `java.util.Random`, not jqwik | E4-0 | accepted |
| [0003](0003-poller-start-mechanism.md) | Start and stop the poller through `SmartLifecycle` | E4-3 | accepted |
| [0004](0004-poller-fault-scopes.md) | Contain a poller fault while the invariants hold; fail fast when a record would be lost | E4-3 | accepted |
| [0005](0005-claim-on-finished-rows.md) | A finished row is not always final: SKIPPED reopens or fails, FAILED absorbs redelivery | E5-0 | accepted |
| [0006](0006-transition-guard-as-enum-table.md) | Guard the review status machine with an enum transition table, not GoF State classes | E5-0 | accepted |
| [0007](0007-pipeline-core-lives-in-shared.md) | Keep the pipeline core in `shared`, not in a new `core` module | E5-2 | accepted |
| [0008](0008-redisson-watchdog-alone-renews-the-pr-lock.md) | Let Redisson's watchdog alone renew the PR lock, without our own heartbeat | E5-2 | accepted |
| [0009](0009-kms-outage-parks-the-review.md) | Park a review when KMS is down, instead of failing or retrying it | E5-3 | accepted |
| [0010](0010-rejected-app-credentials-park-the-review.md) | Park a review when GitHub rejects our App credentials, instead of failing or retrying it | E5-1 | accepted |
| [0011](0011-github-client-reports-a-partial-diff.md) | The GitHub client reports a partial diff; the pipeline decides what to do with it | E5-1 | accepted |
| [0012](0012-caffeine-for-the-author-permission-cache.md) | Build the author-permission cache on Caffeine, not a hand-rolled map | E5-4 | accepted |
| [0013](0013-gateway-carries-the-pr-author.md) | The gateway carries the PR author in the envelope, so step 2.5 needs no extra GitHub call | E5-4 | accepted |
| [0014](0014-rate-count-ignores-stale-claims.md) | The step-2 rate count ignores claims untouched for the stale-PROCESSING window | E5-4 | accepted |
| [0015](0015-one-release-point-for-the-pr-lock.md) | Release the PR lock in one place, a `finally` that runs after the §7.2 actions | E5-5 | accepted |
| [0016](0016-read-the-diff-by-commit-sha.md) | Read the review's diff by commit SHA (compare base...head), never by PR number | E5-6 | accepted |
| [0017](0017-size-guard-decorates-the-generator-port.md) | Put the size guard in a decorator on the `ReviewGenerator` port, composed by the factory | E5-6 | accepted |
| [0018](0018-review-a-partial-diff-and-say-so.md) | Review a partial diff, and tell the model and the user what was left out | E5-6 | accepted |
| [0019](0019-the-result-says-whether-the-outcome-was-acted-on.md) | The job's result says whether its outcome was already acted on; the engine acts only on the rest | E5-9a | accepted |
