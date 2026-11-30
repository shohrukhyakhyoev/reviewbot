---
name: ticket
description: Start or resume a reviewbot ticket. Injects the ticket, every spec section it cites, its mode, required notes and worklog, sets it as the current ticket, and opens with the big picture.
argument-hint: "<ticket-id, e.g. E4-0>"
disable-model-invocation: true
---

!`python "${CLAUDE_PROJECT_DIR}/scripts/claude/ctx.py" bundle $0 --set-current`

---

The bundle above is the **complete input** for this ticket (CLAUDE.md working rules 1–2). Do not read
`docs/spec.md` or `tickets/v1-backlog.md` whole. For more spec text use
`python scripts/claude/ctx.py spec <§>` (e.g. `7.1`, `8.intro`, `appendix:11`) or `ctx.py grep <term>`.
Reading the spec is **your** job; don't send the human off to read sections.

## 1. Prepare (silent)
- Read the code the ticket touches. Resolve unresolved references with `ctx.py grep`.
- `tickets/status.md`: State → `wip` (never touch the Mode cell).
- Worklog: **Sub-steps** (≤ 8) and **Core ideas** (budget in `.claude/output-styles/pair.md`: S 1 · M 2 · L 3), each
  with the method the human will write. Cover a *new* required concept note with a core idea where it honestly fits.
- **Resuming** (sub-steps already ticked): skip section 2. Say in ≤ 5 lines where we are and what is next, then do it.

## 2. The big picture (first message, ≤ 25 lines, plain words, any jargon defined in one clause)
1. **You are here:** this map, with `◄ HERE` on the part(s) this ticket builds. Keep the map identical every time.
   ```
   GitHub ─webhook─► gateway: HMAC → filter → delivery dedup → produce
                        ▼ pr.review.requested
   review-worker engine: poll → route by PR → one drainer per PR (coalesce)
                        ▼ processReview (same core in retry-worker)
     1 dedup · 2 rate limit · 2.5 author · 2.6 key · 3 live fetch · 4 dedup · 5 lock · 6 claim
     7 repo config · 8 base · 9 size · 10 generate · 11 filter · 12 post · 13 finalize
                        ▼ exactly one outcome, then markComplete → commit
     SUCCESS/SKIP: done · DEFER/TRANSIENT/BREAKER_PARKED ► pr.review.retry ► retry-worker · TERMINAL ► pr.review.dlq
   ```
2. **Why it exists:** what goes wrong for a real PR without it (a 2–3 line story).
3. **How it works:** 3–5 numbered steps, input → decision → output.
4. **Connects to:** what it uses (done tickets, class names) and who will call it (future tickets).
5. **Core ideas:** their names, one clause each. Teach each when its step comes. Then one line: "I handle the rest: …".
6. **Only if true:** deps not all done (stop) · a ticket-vs-spec conflict that matters (the spec wins; name it) · wrong
   output style or model (the human switches; you can't).

End with **one** question about the big picture ("what would happen to PR #7 if…"). No traps list, no notes list.

## 3. Work by mode
- **Pair** (follow `.claude/output-styles/pair.md`, whatever style is active). The answer to the big-picture question
  is the go; don't ask for another.
  1. Build everything around the core in one batch, tests included. Table: file → what → why.
  2. Per core idea: teach it (3–5 lines, one concrete example) → one coach question → `TODO(human)` with the main
     logic → run the tests, tidy, next.
  3. Failure paths are yours: before the review, list every throw site × invariant it could break and pin each with a
     test. Show the human only a case that changes a core idea.
  4. Use module-scoped runs (`verify.py verify -pl <module> -am`). The full build runs once, in `/close`.
  5. When all green, end with: "Ready: `/close`".
- **Delegate:** a plan in ≤ 8 lines, wait for the go, implement with tests, `verify.py`, then a ≤ 10-line summary of
  what matters. Suggest `/code-review`, and `/security-review` for E3-0, E5-1, E5-3, E9-*.
- **Own:** no implementation, no class design. Ask for their plan and first test; help through questions and `/hint`.

## 4. Notes
Don't raise notes during the ticket; `/close` writes them from the worklog's "Answers (for notes)". One exception:
an architecture choice the human just made → add it to "Decisions pending" and say `→ ADR candidate`.
