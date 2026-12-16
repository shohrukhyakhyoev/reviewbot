# Principles tally (from /review-mine)

Written by `python scripts/claude/ctx.py record-review` from each java-mentor report; read by the mentor
before every review. A principle cited in reviews of **≥ 2 different tickets** becomes a concept-note
candidate: append a "Where it shows up" line to its concept note (registry slug), or propose a new registry
entry in `docs/learning/ticket-notes.md`.

## Tally

| Principle | Registry slug | Tickets | Count | Concept-note candidate |
|---|---|---|---|---|
| §3.3 rule 1 never retype (contract enforcement) | — | E1-0 | 1 | — |
| Precise exception types | — | E1-0 | 1 | — |
| Encapsulation (§19.13 codecs in one place) | — | E1-0, E4-3 | 2 | yes: propose a registry entry |
| Fail fast (codec symmetry) | — | E1-0 | 1 | — |
| Exhaustive switch over a closed set (Java 21) | — | E1-0, E1-2 | 2 | yes: propose a registry entry |
| Types that tell the truth (nullability) | — | E1-0 | 1 | — |
| Actionable failure messages | — | E1-0, E1-1, E1-2, E4-2, E4-5, E5-2 | 6 | yes: propose a registry entry |
| Comments match the code | — | E1-0, E1-1, E1-2, E3-1, E3-2, E4-2, E4-3, E4-4, E4-5, E5-7 | 10 | yes: propose a registry entry |
| Fail fast on malformed input | — | E1-0, E1-1, E1-4, E4-0, E4-3, E5-2 | 6 | yes: propose a registry entry |
| Canonical form (parse inverts render exactly) | — | E1-1 | 1 | — |
| DRY (one place for the key format) | — | E1-1 | 1 | — |
| I5 exactly one outcome (RetryDecision covers every failure) | — | E1-2 | 1 | — |
| Nothing lost on failure paths (§10.2 self-describing DLQ envelope) | — | E1-2 | 1 | — |
| S-4 data hygiene (never log customer content) | — | E1-2 | 1 | — |
| Spec is the closed vocabulary (§10.1 classes, §15 alerts by class) | observability | E1-2 | 1 | — |
| Types that tell the truth (closed set, not strings) | — | E1-2, E3-1, E5-3 | 3 | yes: propose a registry entry |
| Optional never as a field or parameter | — | E1-2 | 1 | — |
| §7.1 breaker open ⇒ BREAKER_PARKED with frozen counters (§11.2) | circuit-breaker | E1-2 | 1 | — |
| Names that say intent | — | E1-2, E1-4, E3-0, E3-3, E4-4, E4-5, E5-0, E5-7, E5-8 | 9 | yes: propose a registry entry |
| DRY | — | E1-2, E4-2, E5-2 | 3 | yes: propose a registry entry |
| §10.1 route by kind first (I5 catch-all classifies correctly) | circuit-breaker | E1-2 | 1 | — |
| YAGNI | — | E1-2, E4-2, E4-3, E4-5 | 4 | yes: propose a registry entry |
| Acceptance criteria met as written | — | E1-4, E4-2, E4-3, E4-4, E5-2, E5-8 | 6 | yes: propose a registry entry |
| Comments for the non-obvious why (CLAUDE.md rule 6) | — | E1-4, E3-3, E4-0 | 3 | yes: propose a registry entry |
| Precise exception types (one contract per package) | — | E1-4 | 1 | — |
| One behaviour per test, in the test class named for it | — | E1-4 | 1 | — |
| Bound untrusted input at the trust boundary | — | E3-0, E5-8 | 2 | yes: propose a registry entry |
| Encapsulation (least visibility) | — | E3-0 | 1 | — |
| A test must fail when the property breaks | — | E3-0, E3-2, E4-0, E4-1, E4-2, E4-3, E4-4, E4-5, E5-0, E5-2, E5-8 | 11 | yes: propose a registry entry |
| ISP (depend only on what you use) and acyclic package dependencies | solid | E3-0 | 1 | — |
| Consistency (one vocabulary per method) | — | E3-0, E4-4 | 2 | yes: propose a registry entry |
| Design for extension or prohibit it | — | E3-0 | 1 | — |
| Test isolation (fixtures must not collide with production wiring) | — | E3-0 | 1 | — |
| A test must fail when the property breaks (AC action matrix exact) | — | E3-1 | 1 | — |
| Types that tell the truth (a `field` parameter carries a field name) | observability | E3-1 | 1 | — |
| Consistency (one typing rule per reader) | — | E3-1 | 1 | — |
| Explicit contracts (no hidden coupling between reader and validator) | — | E3-1 | 1 | — |
| Comments match the code (no unverified claims) | — | E3-1, E4-2, E4-5, E5-3 | 4 | yes: propose a registry entry |
| SRP (counting vs diagnostic logging in one port) | solid | E3-1 | 1 | — |
| §6.1 4d every produce failure is a 503 (closed outcome set) | rest-principles | E3-3 | 1 | — |
| Nothing lost on failure paths | observability | E3-3, E4-2, E4-3, E5-0 | 4 | yes: append to `observability` |
| Injectable clock (no hidden time source) | — | E3-3 | 1 | — |
| Fail fast on malformed input (one definition of valid at the trust boundary) | — | E3-3 | 1 | — |
| I7 / O5 zombie completions are never committed and never contaminate a re-registration | kafka | E4-0 | 1 | — |
| I3 contiguous watermark | — | E4-0 | 1 | — |
| Spec wins (§8.4 O5 dirty tracking since last commit) | — | E4-0 | 1 | — |
| DRY (one classification door, C-2) | — | E4-1 | 1 | — |
| Narrow try scope | — | E4-1, E4-3 | 2 | yes: propose a registry entry |
| I4 permit conservation | concurrency-semaphore | E4-2, E4-5 | 2 | yes: append to `concurrency-semaphore` |
| I5 nothing falls through (outermost catch-all) | — | E4-2 | 1 | — |
| Tests without sleeps or real time | — | E4-2, E4-3, E4-4 | 3 | yes: propose a registry entry |
| A test must fail when the property breaks (I10) | concurrency-chm-compute | E4-2 | 1 | — |
| No swallowed exceptions | observability | E4-2, E5-2, E5-9b | 3 | yes: append to `observability` |
| I9 produce-then-complete | — | E4-2 | 1 | — |
| Interrupt policy (who owns cancellation) | jvm-virtual-threads | E4-2 | 1 | — |
| I5 exactly one terminal outcome | — | E4-3 | 1 | — |
| Shutdown ordering (stop the source of work before its executor) | bean-lifecycle | E4-3 | 1 | — |
| pause_state answers why we are paused (§15 P2-7) | observability | E4-3 | 1 | — |
| Spec is the closed vocabulary | observability | E4-3 | 1 | — |
| Explicit contracts (no hidden lifecycle dependency) | bean-lifecycle | E4-3 | 1 | — |
| Explicit contracts (KafkaConsumer.close re-enters the rebalance listener) | kafka | E4-4 | 1 | — |
| Explicit contracts (a derived time bound covers every path) | bean-lifecycle | E4-4, E5-2 | 2 | yes: append to `bean-lifecycle` |
| Types that tell the truth | — | E4-4, E5-8 | 2 | yes: propose a registry entry |
| I7 zombie progress is never committed (the coordinator's rejection is backstop only) | kafka | E4-4 | 1 | — |
| I7 zombie completions still release the permit (I4) | kafka | E4-5 | 1 | — |
| Tests without sleeps or real time (no hidden timing assumption) | — | E4-5, E5-0 | 2 | yes: propose a registry entry |
| Test isolation | — | E4-5 | 1 | — |
| Reproducible randomized tests (a logged seed must replay the run) | — | E4-5 | 1 | — |
| DRY (one owner for the §5.1 state machine) | — | E5-0 | 1 | — |
| Readable boolean expressions | — | E5-0 | 1 | — |
| Consistent formatting | — | E5-0 | 1 | — |
| Guard scoped to the context that needs it | — | E5-0 | 1 | — |
| I2 per-PR mutual exclusion (a stale retried unlock) | redis | E5-2 | 1 | — |
| Explicit contracts (thread affinity of a lock handle) | — | E5-2 | 1 | — |
| Testability (a collaborator must be replaceable in its caller's unit tests) | solid | E5-2 | 1 | — |
| Nothing enforces a module boundary that only convention protects | — | E5-2 | 1 | — |
| I2 per-PR mutual exclusion (renewal state shared between holds) | redis | E5-2 | 1 | — |
| Explicit contracts (uniqueness scope of a lock token) | — | E5-2 | 1 | — |
| Testability (hidden static dependency) | solid | E5-2 | 1 | — |
| Explicit contracts (sequential callers only) | redis | E5-2 | 1 | — |
| A test must fail when the property breaks (AC golden prompt) | — | E5-3 | 1 | — |
| Acceptance criteria met as written (120 s budget) | — | E5-3 | 1 | — |
| SRP (the repository adapter translates its own infrastructure errors) and DRY | solid | E5-3 | 1 | — |
| Coherent limits (the output cap must fit the time budget) | — | E5-3 | 1 | — |
| §17 row 6 crash recovery (a stale PROCESSING row reconciles itself, Appendix #4) | — | E5-4 | 1 | — |
| §10.1 route by kind first (Postgres op failure is infra, not per-message) | circuit-breaker | E5-4 | 1 | — |
| Explicit contracts (comments match the code) | — | E5-4 | 1 | — |
| §3.3 rule 1 additive-only evolution (a new field is optional with a default) | kafka | E5-4 | 1 | — |
| DRY (one source for each §12 config number) | spring-boot | E5-4 | 1 | — |
| Acceptance criteria met as written (a keyless install costs no GitHub fetch beyond the permission call) | — | E5-4 | 1 | — |
| I2 per-PR mutual exclusion (§7.2 unlock is the handler's last action) | redis | E5-5 | 1 | — |
| Explicit contracts (the result says whether this attempt owns the row) | — | E5-5 | 1 | — |
| Single source of truth (the row's counters win after the claim) | — | E5-5 | 1 | — |
| §7.2 C-6 TERMINAL on a claimed row ends FAILED (the row matches its DLQ entry) | — | E5-5 | 1 | — |
| A test must fail when the property breaks (AC: release under an injected exception at each point after acquisition) | — | E5-5 | 1 | — |
| Explicit contracts (an Outcome says whether its §7.2 actions already ran) | — | E5-5 | 1 | — |
| Nothing lost on failure paths (§7.2 TERMINAL produces to the DLQ before the row goes FAILED, C-6) | observability | E5-5 | 1 | — |
| P1-1 dedup means reviewed-only (the reviewed diff must be the claimed SHA's) | idempotent-consumer | E5-6 | 1 | — |
| DRY (one definition of the estimate) | — | E5-6 | 1 | — |
| Explicit contracts (every outcome a seam can now receive is in its contract) | — | E5-6 | 1 | — |
| Fail fast on malformed input (an absent field is not an empty answer) | — | E5-6 | 1 | — |
| Explicit contracts (a public method states what it is unsafe for) | — | E5-6 | 1 | — |
| DRY (one definition of the body layout) | — | E5-7 | 1 | — |
| §12 bound the work with client timeouts (Postgres ops 5 s) | postgresql | E5-9a | 1 | — |
| Acceptance criteria met as written (AC 2: happy path against compose) | — | E5-9a | 1 | — |
| A test must fail when the property breaks (AC: loud path = log + metric + markComplete) | — | E5-9a | 1 | — |
| Explicit contracts (a bound named for one component governs another) | — | E5-9a | 1 | — |
| Fail fast on missing configuration | fail-fast | E5-9a | 1 | — |
| A test must fail when the property breaks (§7.1 step 3, P1-4: a Postgres op failure parks with no counters) | — | E5-9a | 1 | — |
| I9 produce-then-complete (a hop that cannot be built must not complete the record) | outbox-vs-produce-first | E5-9b | 1 | — |
| §10.2 RAW DLQ keeps the original bytes (lossless key, E4-3 R11/R15) | retry-dlq-topology | E5-9b | 1 | — |
| §7.2 C-6 TERMINAL before any claim upserts FAILED (spec wins) | retry-dlq-topology | E5-9b | 1 | — |
| Acceptance criteria met as written (produce-then-complete and permit held, asserted per hop) | — | E5-9b | 1 | — |
| DRY (one owner for the P1-2 counting rule, C-2) | — | E5-9b | 1 | — |
| Comments match the code (ADR 0001 one deadline) | — | E5-9b | 1 | — |
