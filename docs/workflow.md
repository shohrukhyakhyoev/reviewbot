# How I run a ticket (human runbook)

This file is for the human. Claude's rules are in CLAUDE.md, and the reasoning behind this setup is in
`docs/claude-setup-plan.md` (the current loop: amendment 6).

## The loop: two commands
```
/clear  →  /ticket E5-2  →  work  →  /close
```

| Phase | What happens | My part | S | M | L |
|---|---|---|---|---|---|
| Big picture | pipeline map with "you are here", why it exists, how it works, the core ideas | answer 1 question | 10 min | 10 min | 10 min |
| Build | Claude builds everything around the core, tests included (red where my code goes) | nothing | 0 | 0 | 0 |
| Core ideas | per idea: short explanation → 1 question → I write its main logic | answer, write the method | 30 min | 75 min | 2 h |
| `/close` | build, review in the background, teach-back, notes, PROGRESS, merge | answer 2 questions | 15 min | 15 min | 20 min |
| **Total** | | | **~1 h** | **~2 h** | **~3 h** |

**What I should be able to say after a ticket:** where it sits in the pipeline, why it exists, how it works, and the 1–3
decisions that matter with their trade-off. Everything else Claude does, tests, and lists in the worklog under
"Handled by Claude". I can ask about any line there; nobody quizzes me on it.

## One-time setup
- `git config core.hooksPath .githooks`. This turns on the close-commit gate.
- After pulling a change to `.claude/agents/`, `.claude/output-styles/` or `.claude/skills/`: restart Claude Code.

## Starting a ticket
1. `/clear`. Start each ticket with a fresh context.
2. Check the board if unsure: `python scripts/claude/ctx.py next` (or open `tickets/status.md`).
3. Output style: `/output-style pair` (Pair, the normal case) · `coach` (Own) · `default` (Delegate). It persists.
4. `/ticket E5-2`.

## During the ticket, by mode
| Mode | Me | Claude |
|---|---|---|
| Pair | answer the core questions, write the main logic of each core idea | the big picture, everything around the core, all tests |
| Delegate | approve the plan, read the summary and the diff, `/code-review` (and `/security-review` on E3-0, E5-1, E5-3, E9-*) | implements, runs `verify.py` |
| Own (optional) | all production code and tests | asks questions, `/hint` ladder L0 → L4, never the answer |

- **Stuck on my part:** say so. One nudge, then an outline, then Claude offers to write it.
- **Claude asks about a detail that doesn't matter:** say "detail". It decides and moves on.
- **Want more depth:** "go deeper", or `/notes write <slug>` later for a real interview on one note.
- **Side questions:** `/btw <question>`. It doesn't pollute the context.
- **Wrong direction:** Esc, then `/rewind`.
- **Long session:** `/compact focus on <sub-step>`. The SessionStart hook re-injects the ticket and worklog.

## Stopping mid-ticket
`/handoff 1.5` (the hours I spent). Tomorrow `/ticket <ID>` resumes from the worklog. A `wip(E5-2): …` commit is fine.

## What `/close` does
1. Full build + every acceptance criterion matched to a test.
2. Starts the fresh-context reviewer (java-mentor, Opus) in the background, and meanwhile asks me 2 questions: the story of
   the ticket, and one failure or trade-off question. A wrong answer is explained and I restate it; it doesn't
   send me away to study.
3. Review: **two rounds at most.** Claude fixes everything except a must-fix inside a core idea, which is mine. **A
   must-fix always blocks.** A should-fix still open after round 2 is my choice: fix, or
   `python scripts/claude/ctx.py defer <ID> R<n>`. Nits don't block.
4. Notes: written from what I already said, no interview. Existing note → one row, no questions. New note → my words from
   the ticket, at most one extra question. ADR only for an architecture choice I made; Claude drafts it with my
   reasoning and I approve the file.
5. PROGRESS.md, the board, then: feature branch → commit `E5-2: <title>` (no AI-attribution trailer) → push → PR →
   **rebase-merge only on green CI** → back to `main`. Red CI stops it with the PR left open. The commit-msg hook
   re-checks the gate. `--no-verify` exists, and using it is my decision.

## Calibrating
`tickets/status.md` records Est h vs Actual h. If a Pair M ticket still takes more than ~2.5 h, look at where the time
went (questions, review rounds, notes) and tell Claude to cut that, not the core ideas.

## When things break
- **Notion unavailable:** notes go to `docs/learning/inbox/<slug>.md` with `notion: pending`. Run
  `/notes sync` later.
- **A hook misbehaves:** run `python scripts/claude/selftest.py`. `/hooks` shows what's registered.
- **Guard false positive** (an `ask` prompt): read the reason, then approve or deny. A `deny` in Own mode is
  intended.
