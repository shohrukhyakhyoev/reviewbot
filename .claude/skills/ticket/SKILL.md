---
name: ticket
description: Start or resume a reviewbot ticket. Injects the ticket, every spec section it cites, its mode, required notes and worklog, sets it as the current ticket, and opens with the big picture and a design question.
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
- **Read the worklogs of the tickets it depends on** (`.claude/worklog/<dep>.md`: "Problems named", "Answers", teach-back). A problem, decision or case the human already answered there is never asked again: build on it ("in E5-7 you said …; what's new here is …") and ask only what is new (amendment 12).
- `tickets/status.md`: State → `wip` (never touch the Mode cell).
- Worklog: **Sub-steps** (≤ 8) and **Core ideas** (budget in `.claude/output-styles/pair.md`: S 1 · M 2 · L 3), each
  with the method the human will write. Cover a *new* required concept note with a core idea where it honestly fits.
- **Resuming** (sub-steps already ticked): skip section 2. Say in ≤ 5 lines where we are and what is next, then do it.

## 2. The big picture (first message, unprompted: an in-depth lesson, no line cap, plain words, zero context assumed)
0. **The story first (amendment 12):** one everyday story with a story→code mapping table; each case (the failure
   this ticket closes, the second way to reach it) as a short story in that same picture; then the event's timeline
   through our pipeline step by step; then a table of what already exists (class · what it does · ticket); then what
   the spec fixes as constraints (not the solution). Any jargon gets a story equivalent first.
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
3. **What it must do:** what goes in, what comes out, what it must guarantee. **Not how.**
4. **Connects to:** what it can use (done tickets, class names) and who will call it (future tickets).
5. **Only if true:** deps not all done (stop) · a ticket-vs-spec conflict that matters (the spec wins; name it, unless
   that gives the design away: then raise it in the comparison) · wrong output style or model (the human switches; you
   can't).

**Pair:** end with the first of **4–6 specific numbered questions**, asked one per message (the next after each answer) (`.claude/output-styles/pair.md` §1), never "how would you
build it?": each one concrete decision in the story's terms with a scenario to reason from. Together they cover the
loop: the problem in one sentence + its name; options (a question may name 2–3 to weigh; the human gives each one's
cost); their choice and why; what happens when a step fails; what happens next on each branch. Don't give the
answers, the name, the trade-offs or the spec's choice before they answer. "idk" on one → explain it, story first.
**Own:** end with the same specific questions, then section 3's. **Delegate:** add "How it works" in 3–5 steps and the plan
with the loop filled in (problem · name · options · choice · why); end with one question: "which other option would
you have picked, and what would it break here?".

## 3. Work by mode
- **Pair** (follow `.claude/output-styles/pair.md`, whatever style is active). The design answer is the go; don't ask
  for another.
  1. **Compare:** what is right in their design, at most 3 differences from the spec with reasons. Then "how it works" in
     3–5 steps, the core ideas by name, and one line: "I handle the rest: …".
  2. **Build** everything around the core in one batch, with tests for your own code. The core's tests do **not** exist
     yet. Table: file → what → why.
  3. **Per core idea:** what it must guarantee → "What could break here?" → their cases plus the missed ones as red tests
     (one table) → `TODO(human)` with the main logic → "done": red = symptom only, green = tidy, next.
  4. **The remaining failure paths are yours:** before the review, list every throw site × invariant it could break and pin
     each with a test. Show the human only a case that changes a core idea. If it exposes a bug in their logic, it is
     theirs: give the symptom.
  5. **Runs cost the human's time.** Inner loop = `verify.py quick <module> <TestClass>[,...]` (offline, no
     format/coverage, hung JVM killed after 60 s): one run after writing a core idea's red tests, one per "done".
     No scratch-copy reference solution to prove red tests; if the human's logic looks right and a test still
     fails, check the test first. `verify.py verify -pl <module> -am` once at the failure-path step; the full
     build once, in `/close`. Module and full builds run in the **`build-runner` subagent** (Sonnet,
     `run_in_background: true`) so the conversation goes on; don't touch `src/` while one runs (its result
     would describe another tree); on a failure, read `target/verify.log` yourself before acting. Quick runs
     stay inline: their result is the next step (amendment 13).
  6. When all green, end with: "Ready: `/close`".
- **Delegate:** a plan in ≤ 8 lines (the loop filled in, see section 2), wait for the human's loop answer and go, implement with tests, `verify.py`, then a ≤ 10-line summary of
  what matters. Suggest `/code-review`, and `/security-review` for E3-0, E5-1, E5-3, E9-*.
- **Own:** no implementation, no class design. Ask for their plan and first test; help through questions and `/hint`.

## 4. Notes
Don't raise notes during the ticket; `/close` writes them from the worklog's "Answers (for notes)". One exception:
an architecture choice the human just made → add it to "Decisions pending" and say `→ ADR candidate`.
