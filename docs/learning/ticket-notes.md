# Ticket → required notes

Machine-read by `scripts/claude/ctx.py` (bundle, `notes`, `close-check`) and enforced by `/close`.
Edit the tables, but keep their shape (slugs in backticks, `;`-separated lists, `—` for none).

## Rules (which note, when)

- **Pattern note** (Notion › Patterns, formerly Concepts; one per **problem class**, template `pattern-note.md`,
  amendment 10): required when the ticket's code *implements or relies on* the pattern. First ticket creates it;
  every later listed ticket appends one "Where it shows up" line (ticket, file:line, invariant).
- **Tech page** (Notion › Tech, one per technology): required on the first ticket that calls the
  technology's API directly; later listed tickets append a section for the *new* feature they use.
- **ADR** (`docs/adr/NNNN-*.md`): only when you chose between ≥2 viable options the spec/backlog did
  not dictate. `if: …` = required only if that choice actually came up. If the choice
  is already in the spec Appendix, don't write an ADR; link "Appendix #n" from the concept note.
- **Tech page or pattern note?** Would the note still be true after swapping the technology?
  Yes → pattern. No → tech page. Product-named roadmap items (Redis, Kafka, PostgreSQL, Docker,
  GitHub Actions, Resilience4j) are ticked off via their tech page.
- **Status that passes the gate:** `lite` (December minimum: the human's own-words sections + "where it shows up"
  + one interview question, **and no section left as a template prompt**: Claude's sections are filled too) or
  `understood` (full template, every claim verified). `draft` does not pass.
- Each listed note must also **mention the ticket ID** in its "Where it shows up" section.
- **Who writes:** two parts. The human's sections are harvested at `/close` from the answers they gave during the
  ticket and the teach-back (worklog "Answers (for notes)"); Claude only fixes grammar, spelling, word choice and
  structure. Claude's sections (concept: Mechanism, What breaks, Contrast; tech: APIs, gotchas, How we test, Linked
  concepts) are ≤ 4 lines each, labelled `(Claude)`, sourced from spec/code/official docs, with a
  `Correction (Claude)` under any human answer that stayed wrong. Claude sets the status when the bar is met.
- **Effort:** a note that already exists gets one row or section from Claude and no questions. A new one costs the
  human at most one extra question per ticket. Depth comes later, on request (`/notes write <slug>`).
- **ADR:** drafted by Claude in ≤ 30 lines; Decision and Learning point are the human's reasoning; the human approves
  the file write.
- **Registry rows added mid-project (2026-12-06, amendment 9):** the reliability-pattern notes (`idempotent-consumer`,
  `outbox-vs-produce-first`, `retry-dlq-topology`, `distributed-lock-fencing`, `backpressure`, `execute-around`). The
  first mapped ticket creates the note; Claude also backfills "Where it shows up" lines for the closed tickets that
  already built the pattern (from their ADRs and worklogs), labelled `(Claude, backfill)`.
- **Review-driven candidates:** `docs/learning/principles.md` tallies the principles java-mentor cites. One cited
  in reviews of ≥ 2 tickets becomes a candidate: append to its registry slug's note, or add a new registry row here.

## Pattern registry

| Slug | Title | Roadmap area | Kind |
|---|---|---|---|
| `concurrency-semaphore` | Concurrency › Semaphore & permit conservation | Java › Concurrency & Multithreading | Concurrency |
| `concurrency-monitors-locks` | Concurrency › synchronized vs ReentrantLock | Java › Concurrency & Multithreading | Concurrency |
| `concurrency-chm-compute` | Concurrency › ConcurrentHashMap.compute & the lost-wakeup race | Java › Concurrency & Multithreading | Concurrency |
| `concurrency-jmm-volatile` | Concurrency › Java Memory Model: volatile & happens-before | Java › Concurrency & Multithreading | Concurrency |
| `concurrency-thread-confinement` | Concurrency › Thread confinement (single-owner objects) | Java › Concurrency & Multithreading | Concurrency |
| `jvm-virtual-threads` | JVM › Virtual threads, carriers & pinning | Java › JVM internals | Java & Spring internals |
| `sql-upsert-constraints` | SQL › Upsert, partial indexes, UNIQUE as concurrency control | DataBase › SQL | Data |
| `di-ioc` | Dependency Injection & the IoC container | Design Patterns › DI, IoC Container | Code design |
| `bean-lifecycle` | Spring bean lifecycle (start/stop ordering, SmartLifecycle) | Design Patterns › Beans lifecycle | Java & Spring internals |
| `solid` | SOLID (with the reviewbot class that embodies each principle) | Design Patterns › SOLID | Code design |
| `gof-builder` | GoF › Builder | Design Patterns › GoF | Code design |
| `gof-adapter` | GoF › Adapter (ports & adapters) | Design Patterns › GoF | Code design |
| `gof-factory` | GoF › Factory | Design Patterns › GoF | Code design |
| `gof-decorator` | GoF › Decorator | Design Patterns › GoF | Code design |
| `gof-state` | GoF › State (and when an enum transition table is enough) | Design Patterns › GoF | Code design |
| `gof-strategy` | GoF › Strategy | Design Patterns › GoF | Code design |
| `gof-observer` | GoF › Observer | Design Patterns › GoF | Code design |
| `rest-principles` | REST principles (status-code semantics; resource design) | Web › REST API | System design |
| `caching-strategies` | Caching strategies (cache-aside, fail-open, repopulate, negative caching) | Caching › strategies | System design |
| `caching-levels` | Caching levels (in-process vs Redis vs DB) | Caching › levels | System design |
| `arch-message-vs-event` | Message-based vs event-based architecture | Async › Message/Event architecture | System design |
| `arch-parallel-consumer` | Parallel consumer: per-key order, cross-key parallelism, contiguous commits | Async › Message/Event architecture | System design |
| `idempotent-consumer` | At-least-once delivery + idempotent processing (dedup markers, claim upsert, idempotent side effects) | Async › Message/Event architecture | System design |
| `outbox-vs-produce-first` | Keeping a DB write and a message consistent: transactional outbox vs produce-then-complete ordering | Async › Message/Event architecture | System design |
| `retry-dlq-topology` | Retry topics, backoff, DLQ, and the failure taxonomy (transient / terminal / defer / park) | Async › Message/Event architecture | System design |
| `distributed-lock-fencing` | Distributed locks: lease vs watchdog, zombies after a pause, fencing tokens | Microservices › distributed coordination | System design |
| `backpressure` | Backpressure: bounded in-flight work, pause/resume, sizing to downstream budgets | Async › Message/Event architecture | System design |
| `execute-around` | Execute-around: acquire, run inside, release on every exit (one `finally`, one door) | Java › Core idioms | Code design |
| `check-then-act` | Check-then-act races (TOCTOU, ABA): a value checked, then used after it may have moved | Java › Concurrency & Multithreading | Concurrency |
| `ambiguous-outcome` | Lost reply: the ambiguous outcome of a non-idempotent call (silence ≠ no; check, key or safe retry) | Microservices › Resilience | System design |
| `write-ahead-intent` | Write-ahead intent: durably record "about to do X" before an irreversible X | DataBase › consistency | System design |
| `asymmetric-error-costs` | Asymmetric error costs: lean towards the cheap mistake; a third outcome when none is cheap | Microservices › Resilience | System design |
| `message-authentication` | Prove it's ours: HMAC seal (recompute, constant-time) + author check; public-key signature for outside verifiers | Auth › integrity | Security |
| `one-owner-per-side-effect` | One owner per side effect: decide anywhere, execute in one place; illegal states unrepresentable | Design Patterns › Architecture | Code design |
| `fail-fast` | Fail fast: reject a doomed request before the expensive call; one error boundary decides the outcome | Microservices › Resilience | System design |
| `webhook-vs-websocket-webjob` | WebHook vs WebSocket vs WebJob | Async › WebHook vs WebSocket vs WebJob | System design |
| `circuit-breaker` | Circuit breaker pattern (states, half-open, what must not trip it) | Microservices › Circuit Breakers | System design |
| `authn-vs-authz` | Authentication vs Authorization | Auth | Security |
| `jwt` | JWT (signing, claims, short-lived tokens) | Auth › JWT | Security |
| `hashing-vs-encryption` | Password hashing & salting vs reversible encryption (AEAD) | Auth › password storage (contrast) | Security |
| `untrusted-input-fencing` | Untrusted input next to instructions: SQL, prompt injection, unguessable delimiters | Security › Injection | Security |
| `oauth2-oidc` | OAuth2 & OIDC | Auth › OIDC/OAuth2 | Security |
| `csrf` | CSRF | Auth › RBAC, CSRF, CORS | Security |
| `containers` | Containers; Dockerfile vs Docker Compose | DevOps › Docker, Containers | Ops |
| `cicd-pipeline` | CI/CD pipeline (code → image → container) | DevOps › CI/CD | Ops |
| `observability` | Observability: metrics, logs, traces | DevOps › Observability | Ops |

## Tech registry

| Slug | Title |
|---|---|
| `kafka` | Apache Kafka (topics, producer, consumer groups, rebalance) |
| `postgresql` | PostgreSQL 16 + Flyway + JdbcTemplate |
| `redis` | Redis 7 + Redisson |
| `spring-boot` | Spring Boot 3 (config binding, filters, lifecycle, security) |
| `testcontainers-wiremock` | Testcontainers + WireMock |
| `docker` | Docker & Docker Compose |
| `github-actions` | GitHub Actions |
| `resilience4j` | Resilience4j |
| `prometheus-grafana` | Prometheus + Grafana (+ OpenTelemetry) |
| `aws` | AWS (deploy target; services decided with the deploy approach) |

## Ticket mapping

| Ticket | Concepts | Tech | ADR |
|---|---|---|---|
| E2-0 | — | — | — |
| E2-1 | `cicd-pipeline` | `github-actions` | — (backfill) |
| E2-2 | `containers` | `docker` | — (backfill) |
| E2-3 | `sql-upsert-constraints` | `postgresql` | — |
| E2-4 | — | `kafka` | — |
| E1-0 | `arch-message-vs-event` | — | — |
| E1-1 | — | — | — |
| E1-2 | — | — | if: you designed the outcome type differently from §7.2's shape (sealed interface vs enum+payload) |
| E1-3 | `gof-builder` | — | — |
| E1-4 | `solid`; `gof-adapter` | — | — |
| E1-5 | `di-ioc` | `spring-boot` | — |
| E3-0 | `authn-vs-authz`; `webhook-vs-websocket-webjob` | `spring-boot` | — |
| E3-1 | `webhook-vs-websocket-webjob` | — | — |
| E3-2 | `caching-strategies` | `redis` | — |
| E3-3 | `arch-message-vs-event`; `rest-principles` | `kafka` | if: you chose how to bound the 5 s produce await |
| E4-0 | `concurrency-semaphore`; `concurrency-monitors-locks` | — | if: property-test approach chosen (jqwik vs seeded random) |
| E4-1 | — | — | — |
| E4-2 | `jvm-virtual-threads`; `concurrency-chm-compute`; `concurrency-monitors-locks`; `solid`; `gof-strategy` | — | — |
| E4-3 | `concurrency-jmm-volatile`; `concurrency-thread-confinement`; `concurrency-semaphore`; `di-ioc`; `bean-lifecycle` | `kafka` | if: poller start mechanism chosen (SmartLifecycle vs alternatives) |
| E4-4 | `bean-lifecycle`; `concurrency-thread-confinement` | `kafka` | — |
| E4-5 | — | `testcontainers-wiremock` | — |
| E5-0 | `sql-upsert-constraints`; `gof-state` | `postgresql` | if: transition-guard representation chosen (enum table vs State classes) |
| E5-1 | `jwt`; `gof-decorator` | — | — |
| E5-2 | `caching-strategies` | `redis` | — |
| E5-3 | `gof-adapter`; `gof-factory`; `hashing-vs-encryption`; `untrusted-input-fencing` | — | — |
| E5-4 | `caching-levels`; `authn-vs-authz` | — | if: in-memory cache implementation chosen (library vs hand-rolled) |
| E5-5 | — | — | — |
| E5-6 | `solid` | — | — |
| E5-7 | `ambiguous-outcome`; `write-ahead-intent`; `asymmetric-error-costs`; `message-authentication` | — | — |
| E5-8 | `idempotent-consumer` | — | — |
| E5-9a | `di-ioc`; `distributed-lock-fencing`; `execute-around` | — | — |
| E5-9b | `outbox-vs-produce-first`; `retry-dlq-topology` | — | — |
| E5-10 | `idempotent-consumer` | `testcontainers-wiremock` | — |
| E6-0 | `backpressure`; `retry-dlq-topology` | `kafka` | — |
| E6-1 | `gof-strategy`; `retry-dlq-topology`; `outbox-vs-produce-first` | — | — |
| E6-2 | `observability` | — | — |
| E7-0 | `retry-dlq-topology` | `postgresql` | — |
| E7-1 | `rest-principles` | `spring-boot` | — |
| E7-2 | — | — | — |
| E8-0 | `circuit-breaker`; `gof-decorator` | `resilience4j` | — |
| E8-1 | `backpressure` | `resilience4j` | — |
| E8-2 | `circuit-breaker` | — | — |
| E8-3 | `circuit-breaker` | — | — |
| E8-4 | — | `testcontainers-wiremock` | — |
| E9-0 | `oauth2-oidc`; `csrf`; `authn-vs-authz` | `spring-boot` | — |
| E9-1 | `hashing-vs-encryption` | — | — |
| E9-2 | `caching-strategies` | `redis` | — |
| E9-3 | — | — | — |
| E10-0 | `observability` | `prometheus-grafana` | — |
| E10-1 | `observability` | `prometheus-grafana` | — |
| E10-2 | `observability` | `prometheus-grafana` | — |
| E11-0 | `containers` | `docker`; `aws` | required: deploy approach (EKS vs simpler first deploy) |
| E11-1 | — | `aws` | — |
| E11-2 | — | — | — |

## Roadmap concepts this project does not touch (don't bend the design for them)

Spring Data JPA, Hibernate (E5-0 is explicit SQL by spec) · HATEOAS · HTTP response caching · RabbitMQ
(Kafka only) · WebSocket/WebJob (comparison section only) · API Gateways (webhook-gateway is an ingestion
edge, not an API gateway) · password hashing/salting in code (E5-3 encrypts reversibly; contrast only) ·
CORS · RBAC (E5-4's author policy is the closest, not RBAC) · JVM GC tuning, class loading, JIT ·
ELK/OpenSearch/APM/DataDog · GitLab CI/Jenkins.
