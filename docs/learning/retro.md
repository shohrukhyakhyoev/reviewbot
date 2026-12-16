# Retro on finished tickets (amendment 10)

Goal: every problem the finished tickets solved gets a pattern page in the human's own words
(problem → name → options → trade-offs → choice → transfer), so the knowledge is indexed by problem class, not by
ticket. Run with `/retro`; each session resumes from this file. Planned after E5-6's `/close`, before E5-7.

## Session 0: inventory (Claude, silent, before cluster 1)
- [x] Per finished ticket (E1-0 … E5-6) and its spec sections, ADRs and worklog: the problems it solved, each mapped
      to a registry slug or a proposed new one. Write the table below; show the human only the cluster list.
- [x] Map each of the 28 Notion pages (2 are `draft`: `arch-failure-pipeline`, `arch-parallel-consumer-flow`) to a
      slug: rewrite into `pattern-note.md`, merge, or retire.
- [ ] Notion: the "reviewbot map" page (the pipeline diagram, each box labelled with its pattern slugs).

## Clusters (one session each, ~45–60 min; the human explains, Claude asks ≤ 2 scenario questions per problem)
| # | Cluster | Tickets | Candidate patterns | Done |
|---|---|---|---|---|
| 1 | Duplicates and idempotency | E3-2, E5-0, E5-2, E5-4 | `idempotent-consumer`, `caching-strategies`, `sql-upsert-constraints` | [x] 2026-12-08 |
| 2 | Ordering, parallelism, backpressure | E4-0 … E4-5 | `arch-parallel-consumer`, `backpressure`, `concurrency-semaphore`, `jvm-virtual-threads` | [ ] |
| 3 | Mutual exclusion and resource scope | E4-2, E5-2, E5-5 | `execute-around`, `distributed-lock-fencing`, `check-then-act`, `one-owner-per-side-effect` (+ `concurrency-chm-compute`, `concurrency-monitors-locks` as transfer) | [x] 2026-12-07 |
| 4 | Failure handling | E1-2, E1-3, E3-3, E5-1, E5-3, E5-4, E5-5, E5-9a | `retry-dlq-topology`, `outbox-vs-produce-first`, `circuit-breaker`, `fail-fast` | [ ] |
| 5 | Data and state | E2-3, E5-0, E5-4 | `sql-upsert-constraints`, `gof-state`, `caching-levels` | [ ] |
| 6 | Code design and Spring | E1-0 … E1-5, E4-3 | `solid`, `gof-*`, `di-ioc`, `bean-lifecycle`, `concurrency-thread-confinement`, `concurrency-jmm-volatile` | [ ] |
| 7 | Edges: security and APIs | E3-0, E3-1, E3-3, E5-1, E5-3 | `authn-vs-authz`, `jwt`, `hashing-vs-encryption`, `untrusted-input-fencing`, `rest-principles`, `webhook-vs-websocket-webjob`, `arch-message-vs-event` | [ ] |

## Inventory (Claude fills in session 0)
| Ticket | Problem (generic) | Pattern slug | Spec § / ADR | Cluster |
|---|---|---|---|---|
| E2-3 | two concurrent writers create the same logical row; the database must let exactly one win | `sql-upsert-constraints` | §5.1 | 5 |
| E2-4 | a message stream must keep per-key order while being split for parallelism and survive a broker loss | `arch-parallel-consumer` (+ `kafka` tech) | §4.1 | 2 |
| E1-0 | a message read by other services must evolve without breaking old readers; bad input must be rejected, not guessed | `arch-message-vs-event`, `untrusted-input-fencing` | §3.1–§3.3 | 7 |
| E1-1 | keys built in many places drift apart and collide silently | `solid` (one place for a rule) | §5.2 | 6 |
| E1-2 | every failure must map to exactly one handling path (retry, give up, wait, park) | `retry-dlq-topology` (merge `arch-failure-pipeline`) | §7.2, §10.1 | 4 |
| E1-3 | a dead message must carry enough context to replay it later | `retry-dlq-topology`, `gof-builder` | §10.2 | 4 |
| E1-4 | the core must not depend on one vendor's API | `gof-adapter`, `solid` (DIP) | §14.2 | 6 |
| E1-5 | config scattered as literals; values must be typed and validated at startup | `di-ioc` | §12 | 6 |
| E3-0 | a public endpoint must reject requests not sent by the trusted party, without leaking via timing | `authn-vs-authz`, `hashing-vs-encryption` (HMAC) | §6.1 | 7 |
| E3-1 | a push-based integration delivers many event kinds; keep only the ones that matter | `webhook-vs-websocket-webjob` | §6.1 | 7 |
| E3-2 | a sender retries the same delivery; the duplicate must not be enqueued twice, and a cache outage must not block intake | `idempotent-consumer`, `caching-strategies` (fail-open) | §6.1, §5.2 | 1 |
| E3-3 | acknowledging a request before its message is durable loses it; the wait must be bounded | `outbox-vs-produce-first`, `rest-principles` | §6.1, ADR 0001 | 4 |
| E4-0 | parallel completion out of order; commit only a contiguous prefix or a record is lost | `arch-parallel-consumer` (I3) | §8.3, ADR 0002 | 2 |
| E4-1 | a burst of events for one entity where only the latest matters | `arch-parallel-consumer` (coalescing) | §7.1 step 0 | 2 |
| E4-2 | per-key serial work with cross-key parallelism; a worker retiring must not lose a wakeup | `arch-parallel-consumer`, `concurrency-chm-compute`, `jvm-virtual-threads` | §8.2 (I2, I10) | 2 |
| E4-2 | in-flight work must be bounded so a fast source cannot flood a slow consumer | `backpressure`, `concurrency-semaphore` (I4, I6) | §8.1 | 2 |
| E4-3 | a non-thread-safe client shared by many threads; fault in the loop must not lose records | `concurrency-thread-confinement`, `concurrency-jmm-volatile`, `bean-lifecycle` | §8.1 (I1), ADR 0003, 0004 | 2 / 6 |
| E4-4 | ownership of a partition moves mid-work; stale workers must not commit for the new owner | `distributed-lock-fencing` (generation fencing, I7) | §8.4 | 3 |
| E5-0 | a message redelivered after partial work must resume, not redo or lose it | `idempotent-consumer`, `sql-upsert-constraints` (claim upsert, CAS) | §5.1, ADR 0005 | 1 / 5 |
| E5-0 | a status machine must reject illegal transitions | `gof-state` (enum table) | ADR 0006 | 5 |
| E5-1 | a short-lived credential minted from a long-lived secret; cache it, refresh before expiry | `jwt`, `gof-decorator` | §6.2 | 7 |
| E5-1 | a dependency's response can be partial; the caller must know | `fail-fast` (new) / honest partial results | ADR 0010, 0011 | 4 |
| E5-2 | a fast cache in front of the source of truth must never decide alone | `caching-strategies`, `idempotent-consumer` | §5.2 | 1 |
| E5-2 | two processes may act on one entity; mutual exclusion that survives a crash | `distributed-lock-fencing` | §7.1 step 5, ADR 0008 | 3 |
| E5-3 | a secret must be stored recoverable but unreadable; a nonce reuse breaks it | `hashing-vs-encryption` | §14.1 | 7 |
| E5-3 | untrusted text sits next to instructions | `untrusted-input-fencing` | §14.3 | 7 |
| E5-3 | an outage of a key service must not burn retries or dead-letter good work | `retry-dlq-topology` (park), `circuit-breaker` | ADR 0009 | 4 |
| E5-4 | cheapest checks first; a skipped item must not be remembered as done | `idempotent-consumer` (marker = done only), `fail-fast` | §7.1 steps 1–4 (P1-1) | 1 |
| E5-4 | a repeated permission lookup per event; cache it per process, bounded, failures never cached | `caching-levels`, `caching-strategies` | ADR 0012, 0013 | 5 |
| E5-4 | a rate count over rows that may be stale | `sql-upsert-constraints` | ADR 0014 | 5 |
| E5-5 | a resource must be released on every exit path | `execute-around` | ADR 0015 | 3 |
| E5-5 | two processes may act on the same entity at the same time | `distributed-lock-fencing` (+ optimistic CAS) | §7.1 steps 5–6 | 3 |
| E5-5 | a holder whose lease expired keeps acting, unaware | `distributed-lock-fencing` (zombie, fencing) | §13.3, §13.4 | 3 |
| E5-5 | a value is checked, then used after it may have changed | `check-then-act` | §13.3 | 3 |
| E5-5 | several places decide outcomes; each side effect must happen once | `one-owner-per-side-effect` (new; + illegal states unrepresentable) | §7.2, ADR 0015 | 3 |
| E5-6 | a request certain to fail at an expensive dependency must be rejected cheaply first | `fail-fast` (new), `gof-decorator` | §7.1 step 9, ADR 0017 | 4 |
| E5-6 | a chain of steps stops at the first failure; one place decides the outcome | `fail-fast` (single error boundary) | §7.1, I5 | 4 |
| E5-6 | read by an immutable id, not a moving name | `check-then-act` | ADR 0016, 0018 | 3 |

**Notion pages (28) → plan:** 26 `lite` pages stay; each gets Problem + Kind and a rewrite to `pattern-note.md` in its
cluster. Merge: `arch-failure-pipeline` (draft) → `retry-dlq-topology` (cluster 4); `arch-parallel-consumer-flow`
(draft) → `arch-parallel-consumer` (cluster 2). New: `execute-around`, `distributed-lock-fencing`, `check-then-act`,
`one-owner-per-side-effect` (cluster 3), `idempotent-consumer` (1), `fail-fast`, `retry-dlq-topology`,
`outbox-vs-produce-first` (4), `backpressure` (2). Registry gets `one-owner-per-side-effect` and `fail-fast`.

## Next session (the human's plan, 2026-12-07; session 0 + cluster 3 done 2026-12-07, cluster 1 done 2026-12-08; still open: the "reviewbot map" page, then E5-7)
Interleaved with tickets (the human's choice; the original plan ran all 7 clusters before E5-7). In a fresh session:
1. Session 0 (Claude, silent): the inventory table and the cluster list.
2. Cluster 3: write `execute-around`, `distributed-lock-fencing` and the one-owner-per-side-effect page from the E5-5
   worked example in `.claude/worklog/E5-6.md` "Answers (for notes)" and "Problems named"; ask only what is missing.
3. Cluster 1 (duplicates and idempotency), the full loop; it primes E5-7's marker and post.
4. Then say "done for today". E5-7 starts in a separate session, mode Pair.

Remaining clusters, each just before the ticket that builds on it (so none slips without a deadline):
| Before | Cluster | Why there |
|---|---|---|
| E5-8 | 7 Edges: security and APIs | E5-8 verifies the marker's HMAC and filters to the bot user (forgery) |
| E5-9a | 6 Code design and Spring | E5-9a wires the worker beans (`di-ioc`, `bean-lifecycle`) |
| E5-9b | 4 Failure handling | E5-9b builds the retry/DLQ rows (`retry-dlq-topology`, `outbox-vs-produce-first`) |
| E5-10 | 5 Data and state | E5-10 asserts row states across crashes and duplicates |
| E5-9a | an outer layer reacts to outcomes an inner layer may already have acted on; reacting twice duplicates the effect, not reacting loses it (unnamed at close, the human's choice) | `one-owner-per-side-effect`, `retry-dlq-topology` | §7.2, I5, ADR 0019 | 4 |
| E6-0 | 2 Ordering, parallelism, backpressure | the retry worker is a second consumer on the same engine ideas |

## Log (one line per session: date, cluster, pages written, gaps found)
- 2026-12-07 — cluster 3 mostly answered in E5-6's worked example (E5-5 problems 1–4: execute-around, distributed mutual exclusion, zombie/fencing, outcome hand-off); answers in `.claude/worklog/E5-6.md` "Answers (for notes)". The retro writes those pages from them; ask only what is missing.
- 2026-12-07 — session 0 done (inventory: 38 problems / 25 tickets; 2 new registry slugs `one-owner-per-side-effect`, `fail-fast`; drafts merge plan). "reviewbot map" Notion page NOT done (next `/retro`). Cluster 3 done: pages `execute-around`, `distributed-lock-fencing`, `check-then-act`, `one-owner-per-side-effect` (all `lite`); D12 duplicate removed, D17 added. Gaps: local vs distributed lock mixed up; `synchronized`/`AtomicInteger`/`volatile` thought to span servers; OCC vs one-statement conditional update unclear (explained with `reclaim`); step-1 marker thought to keep duplicates out of Kafka (D1 again → cluster 1); no transfer for one-owner (refunds given). Asked well: why v1 writes no POSTING (status CAS alone is half of §13.3). Stopped before cluster 1: problem 1 (D1 scenario: `d-77` twice, a Kafka redelivery, `d-91` an hour later for the same SHA) was posed, not answered; resume there with the loop (problem → name).
- 2026-12-07 (after stop) — the human asked: fence in v1? (no: frequency x damage vs fix cost, §13.4; billing would build it), guard vs effect (claim at t0, post at t3), idempotency = property, patterns achieve it. Claude gave the 7-row "what to use when" ladder (shape → own-DB conditional write → target key → marker + reconcile → lock saves cost → lease + fence → early filters). Cluster 1: the human rebuilds that ladder in their own words for `idempotent-consumer`.
- 2026-12-08 — cluster 1 done (3 problems: at-least-once → idempotent consumer; cache never decides alone + fail-open vs fail-closed; the "done" record means the effect, not the decision, P1-1). Pages: `idempotent-consumer` (draft → lite, ladder in the human's words), `caching-strategies` (+ fail-open/closed section, Problem and Kind set). Design-defense: D18 added (problems 1 and 3 already had D1, D14, D10). Gaps: timeout thought the only redelivery cause (consumer crash and same-meaning `d-91` missed); lock thought to stop a sequential double post; v1's `post_attempted_at` guard unknown; superseded thought stored as `SKIPPED` and needing replay. Asked well: why not CAS `post_attempted_at` before posting (→ crashed vs slow, the fence). Spec gap re-seen: §5.1 lists `SKIPPED` as final, ADR 0005 restarts it. Setup change (the human): no naming score anywhere (CLAUDE.md, `/close`, `/retro`, pair.md, recap template, worklog template); names still asked.
