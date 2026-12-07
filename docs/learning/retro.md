# Retro on finished tickets (amendment 10)

Goal: every problem the finished tickets solved gets a pattern page in the human's own words
(problem → name → options → trade-offs → choice → transfer), so the knowledge is indexed by problem class, not by
ticket. Run with `/retro`; each session resumes from this file. Planned after E5-6's `/close`, before E5-7.

## Session 0: inventory (Claude, silent, before cluster 1)
- [ ] Per finished ticket (E1-0 … E5-6) and its spec sections, ADRs and worklog: the problems it solved, each mapped
      to a registry slug or a proposed new one. Write the table below; show the human only the cluster list.
- [ ] Map each of the 28 Notion pages (2 are `draft`: `arch-failure-pipeline`, `arch-parallel-consumer-flow`) to a
      slug: rewrite into `pattern-note.md`, merge, or retire.
- [ ] Notion: the "reviewbot map" page (the pipeline diagram, each box labelled with its pattern slugs).

## Clusters (one session each, ~45–60 min; the human explains, Claude asks ≤ 2 scenario questions per problem)
| # | Cluster | Tickets | Candidate patterns | Done | Named unaided |
|---|---|---|---|---|---|
| 1 | Duplicates and idempotency | E3-2, E5-0, E5-2, E5-4 | `idempotent-consumer`, `caching-strategies`, `sql-upsert-constraints` | [ ] | |
| 2 | Ordering, parallelism, backpressure | E4-0 … E4-5 | `arch-parallel-consumer`, `backpressure`, `concurrency-semaphore`, `jvm-virtual-threads` | [ ] | |
| 3 | Mutual exclusion and resource scope | E4-2, E5-2, E5-5 | `distributed-lock-fencing`, `execute-around`, `concurrency-chm-compute`, `concurrency-monitors-locks` | [ ] | |
| 4 | Failure handling | E1-2, E1-3, E3-3, E5-1, E5-3, E5-4, E5-5 | `retry-dlq-topology`, `outbox-vs-produce-first`, `circuit-breaker` | [ ] | |
| 5 | Data and state | E2-3, E5-0, E5-4 | `sql-upsert-constraints`, `gof-state`, `caching-levels` | [ ] | |
| 6 | Code design and Spring | E1-0 … E1-5, E4-3 | `solid`, `gof-*`, `di-ioc`, `bean-lifecycle`, `concurrency-thread-confinement`, `concurrency-jmm-volatile` | [ ] | |
| 7 | Edges: security and APIs | E3-0, E3-1, E3-3, E5-1, E5-3 | `authn-vs-authz`, `jwt`, `hashing-vs-encryption`, `untrusted-input-fencing`, `rest-principles`, `webhook-vs-websocket-webjob`, `arch-message-vs-event` | [ ] | |

## Inventory (Claude fills in session 0)
| Ticket | Problem (generic) | Pattern slug | Spec § / ADR | Cluster |
|---|---|---|---|---|

## Log (one line per session: date, cluster, pages written, gaps found)
- 2026-12-07 — cluster 3 mostly answered in E5-6's worked example (E5-5 problems 1–4: execute-around, distributed mutual exclusion, zombie/fencing, outcome hand-off); answers in `.claude/worklog/E5-6.md` "Answers (for notes)". The retro writes those pages from them; ask only what is missing.
