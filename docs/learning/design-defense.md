# Design-defense bank (amendment 9)

System-level scenario questions a middle/senior backend interviewer asks, answered from memory, spaced out so the
decisions outlive the code. Claude maintains this file; the human never has to read it.

**How it is used**
- **`/close` recall question:** after the ticket's own teach-back, Claude asks **one** due question here (the oldest
  due first; never one about the ticket being closed). Grade it like a teach-back answer and update its row.
- **Spacing, counted in closed tickets:** a new row is first due 2 tickets after its last "Built in" ticket closes.
  After an answer: solid → due +6 tickets · ok → +3 · weak → explained in ≤ 5 lines, restated by the human, due +2.
- **Epic-end session:** at the `/close` of an epic's last ticket (E5-10, E6-2, E7-2, E8-4, …), offer one ~45 min
  session, held when the human chooses: they draw the pipeline from memory, then defend 2–3 due rows while Claude
  pushes back like an interviewer ("why not X?", "what breaks if…?"). Every answer updates its row.
- **Adding rows:** when a ticket makes a decision an interviewer would probe, `/close` adds a row (≤ 2 per ticket),
  with its pattern slug. The retro (`/retro`) adds rows for the finished tickets.

| ID | Scenario (ask exactly this, with one thing to predict or defend) | Pattern | Built in | Last asked | Result | Next due (close of) |
|---|---|---|---|---|---|---|
| D1 | GitHub delivers the same webhook twice in a minute, and an hour later a different delivery for the same head SHA arrives. Where is each copy absorbed, and why there? | `idempotent-consumer` | E3-2, E5-2, E5-4, E5-0 | E5-6 (2026-12-07) | weak (restated) | E5-8 |
| D2 | Records 10, 11, 12 of one partition run in parallel; 12 and 10 finish, 11 is still running, then the worker crashes. What was committed, what is redelivered, and why? | `arch-parallel-consumer` | E4-0, E4-4 | E5-7 (2026-12-08) | weak (restated) | E5-9a |
| D3 | Two pushes to PR #7 land one second apart, on two different workers. Name everything that keeps them from reviewing at the same time, and what each one covers. | `distributed-lock-fencing` | E4-2, E4-5, E5-2, E5-5 | E5-8 (2026-12-08) | ok ("lock": right for the literal two-worker case, the question's wording pointed at rebalance; the layers were explained) | E5-10 |
| D4 | 200 slow reviews are in flight and the next poll returns 100 records. What does the poller do, and what makes it start again? | `backpressure` | E4-0, E4-3 | E5-9a (2026-12-16) | ok (pause on low permits, resume when they free; missed: poll() keeps running while paused, resume needs both authorities and a higher threshold) | E6-0 |
| D5 | Partition 3 is revoked while PR #7's review is running on this worker. What happens to that review, its permit and its offset? | `arch-parallel-consumer` | E4-4, E4-5 | — | — | E5-8 |
| D6 | Anthropic answers 429 inside the lock for PR #9. Name every row write and every Kafka message, in order, and who does each. | `retry-dlq-topology` | E5-5 (ADR 0015), E5-9b | — | — | after E5-9b |
| D7 | Who decides each outcome (garbage bytes, a gate's rate-limit DEFER, a 429 inside the lock) and which code sends it? Why not one place? | `retry-dlq-topology` | E4-1, E5-5, E5-9a | — | — | E5-10 |
| D8 | We produce to the retry topic, then write the row, and the process dies in between. What happens? Compare with a transactional outbox: why ours, and when would you switch? | `outbox-vs-produce-first` | E3-3, E5-5, E5-9b | — | — | after E5-9b |
| D9 | The worker holding PR #7's lock freezes for 40 s (GC pause). What can go wrong, what does v1 accept, and how would a fencing token close it? | `distributed-lock-fencing` | E5-2 (ADR 0008), E5-5 | — | — | E5-8 |
| D10 | A PR is reviewed at SHA A, pushed to B, then reverted to A. Separately, an event for SHA C is superseded before review and the PR later returns to C. Which gets reviewed, and why does the marker rule decide it? | `idempotent-consumer` | E5-2, E5-4 | — | — | E5-8 |
| D11 | A 900-file PR, a GitHub 503 on the diff comparison, and an Anthropic 400 after the guard passed: which outcome is each, and why is one terminal and one retried? | `retry-dlq-topology` | E1-2, E5-6 | — | — | after E5-6 + 2 |
| D12 | Anthropic is down for 30 minutes. Walk through what the system does, minute by minute, until it recovers. | `circuit-breaker` | E8-0..E8-3 | — | — | after E8-3 |
| D13 | An event has been deferred for RATE_LIMIT for 3 hours. What happens to it, and why is the limit time-based, not count-based? | `retry-dlq-topology` | E1-2, E6-1 | — | — | after E6-1 |
| D14 | The worker crashes after GitHub accepted the review post but before `SUCCEEDED` is written. What does the next attempt do, and why not post again? | `idempotent-consumer` | E5-7, E5-8 | — | — | after E5-8 |
| D15 | PR #17 is being reviewed at `def456` when the author pushes F, then force-pushes back to `def456` a second later. What does the review read, what is posted and recorded, and why does re-checking the head after the read not fix it? | `check-then-act` | E5-6 | — | — | E5-8 |
| D16 | A teammate makes the size guard catch every exception from the generator it wraps and rethrow it as `DIFF_TOO_LARGE`. Anthropic answers 503 for PR #9. What happens to PR #9, and which rule of a decorator did they break? | `gof-decorator` | E5-6 | — | — | E5-8 |
| D17 | Inside PR #7's lock, step 10 throws; later another worker is OOM-killed while holding PR #9's lock. What releases each lock, and why would `withLock(key, work)` not have helped the second case? | `execute-around` | E5-2, E5-5 | — | — | E5-8 |
| D18 | Redis goes down for 5 minutes while webhooks keep arriving. The gateway keeps accepting them but the v1 worker pauses. Why opposite choices, and what must exist before the worker may keep going without Redis? | `caching-strategies` | E3-2, E5-2, E5-5 | — | — | E5-8 |
| D19 | Mallory copies the whole hidden marker of our round-1 review into her own review on PR #17; our round-1 post then times out and the retry's guard runs. What does the marker check say, what stops us adopting her review, and why is an HMAC not enough on its own? | `message-authentication` | E5-7, E5-8 | — | — | after E5-8 + 2 |
| D20 | A card charge through a provider that accepts an idempotency key times out after it was sent; the worker then crashes and restarts. What must already be stored for the retry to be safe, and why is that the same step as reviewbot's `post_attempted_at` stamp? When would you still need to look before retrying? | `ambiguous-outcome` | E5-7, E5-8 | — | — | after E5-8 + 2 |
| D21 | A teammate swaps finalize to write the Redis marker before `SUCCEEDED`, to answer duplicates faster. The worker crashes between the two writes. What do events for the same SHA see 2 days and 8 days later, and what is wrong even though Redis kept the key? | `caching-strategies` | E5-9a | — | — | E5-10 |
