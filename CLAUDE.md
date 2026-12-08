# CLAUDE.md — reviewbot project rules

**reviewbot** is a GitHub App that posts AI-generated code reviews on pull requests.
The design lives in `docs/spec.md` (v1.2) — it is the source of truth for behavior.
This file holds only what cannot be inferred from the code or the spec.

## Working rules

1. **Read the ticket, then the spec sections it names**, before writing code. Never
   implement from memory of this file. On any ticket-vs-spec conflict, **the spec
   wins** — say so rather than silently choosing.
2. **Load a ticket with `/ticket <ID>`** (or `python scripts/claude/ctx.py bundle <ID>`):
   it prints the ticket plus every spec section it cites, verbatim. Never read
   `docs/spec.md` (~45 pages) or `tickets/v1-backlog.md` (~60 pages) whole — a hook
   asks first. More spec text: `ctx.py spec <§>` or `ctx.py grep <term>`. The ticket
   plus its listed spec sections are the complete input.
3. **Stay in scope.** Build what the ticket asks, nothing more. Something out of
   scope that needs doing → note it in `PROGRESS.md` under "Deferred/noticed".
4. **Never weaken a test to make it pass.** Fix the code, or explain why the test is
   wrong before changing it.
5. **Close every ticket with `/close`** — it gates on build, acceptance criteria, review,
   teach-back and notes, then updates `PROGRESS.md` (what was built, decisions
   the next session must respect, anything noticed) and `tickets/status.md`, then ships it: branch → commit
   `<ID>: <title>` → push → PR → rebase-merge on green CI → back to `main`. Sessions
   start cold; PROGRESS.md and `.claude/worklog/<ID>.md` are the memory.

6. **Comments: sparse.** Write a comment only when the code cannot say it: a non-obvious *why*
   (spec rule, invariant, trap, surprising library behavior). No comments that restate the code,
   no section dividers, no `@throws`/`@param`/`@return` lines that repeat the signature, no spec
   citations on every member. One short Javadoc line per public type or method at most; the spec
   and `PROGRESS.md` hold the design story. Prefer a better name over a comment. Tests need none
   unless an input is surprising (say why it is in the case list).

## Ticket modes (Mode column of `tickets/status.md` — the human's decision, never change it)

| Mode | Who writes the code | Output style | Claude's job |
|---|---|---|---|
| Delegate | Claude | default | plan with the loop filled in → one loop question (which problem, why this option) → human's go → implement → `scripts/claude/verify.py`; human reviews + `/code-review` |
| Pair | the human: design, failure cases and main logic of each core idea, and its debugging; Claude: everything else | `pair` | big picture → the human runs the loop on the main problem (their design) → compare → build around it → per core idea (≤ 3): name the problem + failures first, then tests, then `TODO(human)` |
| Own | the human — production code AND tests | `coach` | the loop before their plan, questions, `/hint` ladder (L0–L4, never the answer), `/review-mine`; test cases as a list only; **no code** — a hook blocks edits under `src/` |
| Own, split (Own scope = package list) | the human writes those packages + their tests; Claude the wiring outside | `pair` → `coach` | wiring first, then coach; the hook blocks edits inside the listed packages |

**Learn what matters, skip what doesn't (all modes).** The human is becoming a middle-level backend engineer and wants
to move efficiently: per ticket the overall picture, where it sits in the pipeline, how it works, and the 1–3
decisions that matter. Three things are never taken from them on a core idea: **deciding the structure, predicting what
fails, debugging their own logic**. `.claude/output-styles/pair.md` defines a core idea, the question budget (S 7 · M 8
· L 9 per ticket, teach-back included) and what is never asked. Over budget → stop asking and finish the rest yourself.
Time is saved on details, notes and waiting, **never on correctness**: reviews repeat until a full round finds no new
correctness problem, and a correctness finding is never deferred.
**The learning loop (all modes, amendment 10).** Every decision that matters runs through **problem → name →
options → trade-offs → justified choice**, plus **transfer** (where else the same problem appears). The human
produces each step; Claude pushes back until the trade-offs are real. **Problem:** one generic sentence, no class
names. **Name:** the problem class or pattern; the human tries first, and after one try Claude may give the name, a
one-line definition and one other place it appears (vocabulary, not reasoning). **Trade-offs, choice,
transfer** are never given before the human's attempt; options only inside a specific question (amendment 12: the
ticket opens with an in-depth story-first lesson, then 4–6 specific numbered questions, never "how would you build it?"). Where the spec already decided, the steps become "what else
could it have been, and what would each break here?". Log each problem in the worklog's "Problems named" (handle ·
problem · pattern; the handle is a 2–3 word name for the problem, e.g. "Lost reply"); no naming score is kept or
shown (the human, 2026-12-08). Notes are pattern pages, one per problem class
(`docs/learning/templates/pattern-note.md`), written clean at `/close` after ≤ 2 scenario questions per new pattern.
**Changing this setup:** check the change against this goal and the worklog history before building it, and report
every rule it loosens.

Session loop: SessionStart injects the current ticket, mode and worklog → `/ticket` → work → `/close`, which runs the
review, the teach-back, the notes, the recap (`docs/learning/recaps/<ID>.md`) and the merge. `/handoff` only when stopping mid-ticket. `/review-mine`, `/notes`,
`/tidy` and `/hint` are optional extras. `/retro` runs the retro on finished tickets (`docs/learning/retro.md`). Build check: `python scripts/claude/verify.py` (full log in `target/`); inner loop:
`verify.py quick <module> <TestClass>` (~40 s, hung tests killed at 60 s). Module and full builds run in the
`build-runner` subagent (Sonnet, background); tidies in `code-tidier` (Opus, background) — amendment 13.

**Notes** are written by `/close` (`/notes harvest`) from what the human already said; don't raise them during a ticket.
**ADR focus:** ADRs are the human's interview defense, so spend them on architecture and backend choices
(messaging and delivery semantics, storage and consistency, concurrency model, failure handling, deployment).
When the human makes such a choice, add it to the worklog's "Decisions pending" and say `→ ADR candidate`; `/close`
drafts the ADR (≤ 30 lines) with the human's own reasoning and the human approves the file. Test-tooling and
code-style choices get one line in PROGRESS.md "Key decisions log" instead. Choices the spec Appendix already made
(e.g. Kafka over the alternatives) are defended in a pattern note linking "Appendix #n", not in an ADR.

## Tech stack (do not substitute)

- **Java 21** — virtual threads, `ReentrantLock`. No Java 24+ features (JEP 491's
  synchronized-pinning fix does not apply here).
- **Spring Boot 3.x**, **Maven** multi-module (parent POM + `shared`,
  `webhook-gateway`, `review-worker`, `retry-worker`; `infra/` is a plain directory,
  not a module). Versions and plugins managed in the parent POM, never repeated in
  children. Build: `./mvnw clean verify`.
- **PostgreSQL 16** (Flyway), **Redis 7** (Redisson), **Apache Kafka** (plain
  `KafkaConsumer`/`KafkaProducer` — the parallel consumer is HAND-BUILT; do not add
  Confluent Parallel Consumer).
- **Resilience4j** circuit breakers. **Jackson** JSON. **Testcontainers + WireMock**
  for integration tests.
- Anthropic API behind a `ReviewGenerator` port (one adapter in v1).

## INVARIANTS — correctness laws, never violate

Not inferable from the code. Violating any is a correctness bug even if tests pass.

- **I1** Exactly one thread (the poller) touches the `KafkaConsumer` (poll, commit,
  pause, resume). It is not thread-safe.
- **I2** Two events for the same PR (`installation:repo:pr`) never process
  concurrently — per-PR drainer locally, Redisson lock across instances.
- **I3** Commit only the highest offset N where every offset ≤ N has reached a
  terminal outcome (contiguous watermark). Committing past a gap silently loses the
  gapped record. The most dangerous bug in the system — property-test it.
- **I4** Semaphore permits: acquire at dispatch, release inside `markComplete`. One
  door. A permit must never leak.
- **I5** Every record reaches exactly one terminal outcome (SUCCESS | SKIP | DEFER |
  TRANSIENT | TERMINAL | BREAKER_PARKED) before `markComplete`. The drainer's
  catch-all classifies and routes — nothing falls through silently.
- **I6** Pause/resume composes two authorities:
  `wantPause = dependencyPause || availablePermits() < MAX_POLL_RECORDS`;
  `canResume = !dependencyPause && availablePermits() >= RESUME_THRESHOLD`.
  Pause if either demands; resume only if both permit.
- **I7** On partition revocation: stop dispatching to revoked partitions, brief
  grace, commit their watermark, unregister them. In-flight zombies run on; their
  `markComplete` is recorded but never committed (generation fencing) — it still
  releases the permit. The new owner reconciles.
- **I8** Finalize order: DB (`SUCCEEDED`) → Redis dedup marker → unlock. Kafka
  commit last, via watermark after `markComplete`. Reordering reopens a
  designed-out failure.
- **I9** Produce-then-complete on every hop (main→retry, retry→retry, →DLQ): produce
  to the destination topic BEFORE `markComplete`. A crash between them redelivers
  (safe); the reverse loses events.
- **I10** Drainer retirement re-checks queue emptiness INSIDE `map.compute()`, so a
  racing record either re-loops the drainer or spawns a fresh one — no lost wakeup.

## Traps — where plausible code is wrong

- **Virtual-thread pinning:** `ReentrantLock`, not `synchronized`, around anything
  that may block. The `OffsetTracker`'s tiny synchronized block is fine (pure
  computation, no I/O).
- **Commit `watermark + 1`:** Kafka's committed offset means "next record to
  deliver," not "last processed."
- **Redisson lock:** `tryLock` WITHOUT a leaseTime (enables watchdog auto-renewal).
  A leaseTime disables renewal and reintroduces the fixed-TTL zombie. Release in
  `finally`.
- **Dedup marker means reviewed-and-posted only** — never written for a skipped or
  superseded SHA, or a later revert to that SHA is silently suppressed.
- **Marker matching:** filter the GitHub review listing to the app's own bot user
  first (an unfiltered match is forgeable), verify the marker HMAC, and paginate to
  exhaustion.
- **Jackson:** `FAIL_ON_UNKNOWN_PROPERTIES = false`; explicit required-field
  validation after binding (missing required field → POISON → DLQ).
- **HMAC:** constant-time compare (`MessageDigest.isEqual`).
- **GCM nonce:** a fresh random 96-bit nonce per encryption. Reuse under one key
  forfeits confidentiality and authenticity.
- **Header codecs** live in `shared`; both workers use them. A codec mismatch is a
  silent interop bug.
- **Secrets:** BYOK keys and the App PEM — encrypted at rest, decrypted only in the
  adapter call path, never logged, never in `.reviewbot.yml`. Never log diff or
  prompt content; log sizes and hashes.

## Definition of done

- Implements the ticket's acceptance criteria and matches the referenced spec section.
- Unit tests for the logic; engine classes (poller, dispatcher, drainer,
  OffsetTracker) ~100% branch coverage; OffsetTracker property-tested over
  randomized completion orders.
- Integration tests where the ticket spans components (Testcontainers for
  Kafka/Postgres/Redis, WireMock for GitHub/Anthropic).
- `./mvnw clean verify` green, lint clean, JaCoCo ≥ 80% overall.
- `PROGRESS.md` updated; one-line summary of what changed and why.

## Repo layout

```
shared/                  envelope, DLQ envelope, PrKey + Redis key builders, header codecs,
                         ReviewGenerator port, failure classifier, config models
webhook-gateway/         HMAC verify, delivery dedup, produce, /settings/**
review-worker/           parallel consumer engine + review pipeline + DLQ indexer + admin
retry-worker/            delay-aware retry consumer (calls the same core)
docs/spec-map.md         topic → § → ticket index (navigation only; no spec content)
docs/workflow.md         how the human runs a ticket (not instructions for you)
docs/claude-setup-plan.md  Claude Code setup decisions (approved 2026-11-12)
docs/adr/                implementation decision records — the human's decisions
docs/learning/           ticket → required notes mapping, note templates, Notion-offline inbox
```

## Local dev

Single-broker KRaft cannot host RF=3 / min.insync.replicas=2. Local compose uses
RF=1, ISR=1; production (k8s/MSK) uses RF=3 / ISR=2. Don't chase phantom
`NOT_ENOUGH_REPLICAS` errors locally.

## Compact instructions

When compacting, preserve: the current ticket ID and mode; sub-steps done and next;
core ideas and which were asked/answered; failing test names and their causes; decisions
made this session and ADR candidates; files changed. Drop ticket/spec text and build logs —
they reload via `ctx.py` and `verify.py`.
