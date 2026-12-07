---
name: retro
description: Retro on finished reviewbot tickets (amendment 10). Resumes from docs/learning/retro.md - session 0 inventory, then one cluster per session - the human runs the loop (problem, name, options, trade-offs, choice, transfer) and Claude writes the pattern pages from their words.
argument-hint: "[cluster number, default: the next unchecked]"
disable-model-invocation: true
---

Plan and progress: !`cat "${CLAUDE_PROJECT_DIR}/docs/learning/retro.md"`

---

Follow CLAUDE.md "The learning loop" and the pattern template `docs/learning/templates/pattern-note.md`.

1. **Session 0 not done** → do it silently first (sources: `ctx.py spec <§>`, `docs/adr/`, `.claude/worklog/*.md`,
   `PROGRESS.md`, Notion via `docs/learning/notion.json`). Fill the Inventory table; never read the spec or backlog
   whole. Then show the human only the cluster list with a one-line "why it matters" each, and start cluster 1.
2. **One cluster per session.** For each problem in it, one at a time, anchored in a concrete reviewbot scenario:
   - the human states the **problem** (generic sentence) and its **name**: after one try you may give the name, a
     one-line definition and one other place it appears;
   - the human gives **options**, **trade-offs**, **why reviewbot chose what it did**, **where else it applies**,
     **when not to use it**. Push back with at most 2 scenario questions ("what breaks if…", "why not X?"); wrong or
     vague after one follow-up → explain in ≤ 5 lines, then they restate it in one sentence.
   - Never write their part for them, and never show a filled page before their answer.
3. **After each problem:** write or rewrite the Notion pattern page (`/notes` rules: their sections polished only,
   missed options as `(Claude, missed)` rows, Claude's sections ≤ 4 lines, file:line opened). Set Problem and Kind.
   Status `lite` only when every section is filled. Add ≤ 1 design-defense row per problem.
4. **End of session:** tick the cluster, fill "Named unaided" (k/n), add one Log line (pages written, gaps found).
   Stopping mid-cluster → note where in the Log line; the next `/retro` resumes there.
5. Budget: ~45–60 min of the human's time per cluster. Over it → stop at a problem boundary and log.
