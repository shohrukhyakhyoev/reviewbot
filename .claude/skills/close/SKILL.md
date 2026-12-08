---
name: close
description: Ticket close gate. Build, acceptance criteria, review, teach-back, notes and ADR in one pass; then it writes PROGRESS.md and the board and ships - feature branch, commit, push, PR, rebase-merge on green CI, back to main.
argument-hint: "[ticket-id, default: current]"
disable-model-invocation: true
---

!`python "${CLAUDE_PROJECT_DIR}/scripts/claude/ctx.py" close-check $0`

---

Target: **25 minutes of the human's time** (Delegate: 10), plus 10–15 minutes reading the recap while CI runs. They
answer the teach-back; you do the rest. Don't write PROGRESS.md or
the board until step 6. If a step really blocks, say what is missing and leave the ticket `wip`.

1. **Build + acceptance criteria (silent).** `python scripts/claude/verify.py`, run by the `build-runner` subagent
   (Sonnet, background; match the criteria meanwhile), must end in BUILD SUCCESS with the coverage gate passing. Match every criterion above to evidence (test class#method, or a recorded manual check).
   Missing evidence → write the test yourself (Pair/Delegate) and rerun; in Own, say which and stop. A criterion the
   code really fails is a bug: fix yours; one in the human's logic goes to them as a symptom. Report one line.
2. **Review (Pair/Own), in the background.** No review at the current fingerprint → do steps 2–3 of
   `.claude/skills/review-mine/SKILL.md` now, and go on to step 3 while the mentor runs. Tell it "tests are green, do
   not build". Don't change code until the report is in.
3. **Teach-back,** one question at a time, as many as shown above. **Every question is specific** (the human's request,
   amendment 8): a concrete scenario from this ticket (a named PR, author, SHA, failure, interleaving, or a line of their
   own code) and one thing to predict or explain. Never "explain the ticket", "what is X?" or "why is X important?".
   - **Q1, the flow:** one concrete event walked through this ticket's part of the pipeline: what happens at each step,
     what is written, what outcome it ends in. This covers where it sits, why and how.
   - **The rest:** at least one per core idea (a failure or interleaving to predict), at least one on what the logged
     "Missed" lines show, and one **trade-off + transfer** tied to a choice made in this ticket ("here, why X and not Y,
     what does Y break? The same problem in <another system, e.g. a payment webhook or a chat service>: does X still
     win?"). No detail recall (names, signatures, config values), no yes/no, no hint in the question.

   Grade pass / partial / wrong in one sentence. Partial or wrong → explain the gap in ≤ 5 lines, then one sentence
   back from the human closes it. Record it honestly: `pass (5/5)`, `pass (4/5; Q3 explained and restated)`. Only
   a declined answer blocks. Log the answers in the worklog's "Answers (for notes)".
   - **Then one recall question** (amendment 9) from `docs/learning/design-defense.md`: the oldest row due at this
     close, never one about this ticket. Same style and grading; update the row (Last asked, Result, Next due by the
     spacing rule there). Add ≤ 2 rows for this ticket's interview-worthy decisions. Last ticket of an epic → offer
     the epic-end defense session (the human picks when). Not part of the teach-back count; it never blocks.
4. **Findings:** step 5 of `/review-mine`. Full reviews repeat until one finds no new correctness problem; there is no
   round limit on correctness. At the **final** fingerprint a review must be recorded and the gate must say
   `REVIEW GATE: clear`. Never edit a finding's status yourself; only `ctx.py record-review`, `skip-nit` and `defer` do.
5. **Notes + ADR.** Do `harvest` from `.claude/skills/notes/SKILL.md` for the required notes above: written from the logged
   answers, at most **one** extra question in total. Each note must end up `lite` or `understood` and name this ticket.
   **Pattern pages (the human, 2026-12-08):** for every row of the worklog's "Problems named": an existing page gets this
   ticket's row (and a sentence of theirs if a logged answer adds one); a **new** pattern gets the retro's treatment
   here, while it is fresh: ≤ 2 scenario questions, one at a time, aimed at the "(mine)" sections the logged answers do
   not cover yet (signal, where else ≥ 2 systems, when NOT to use it, an interview answer), then the page is written
   complete from the template, `lite`, never left `draft`. Nothing from the retro is dropped; the retro keeps covering
   older tickets.
   ADR `required`, an `if: …` choice that came up, or an entry under "Decisions pending" → do `adr` from the same
   skill. None of those → `adr:n/a`, don't ask.
5b. **Recap** (amendment 11): write `docs/learning/recaps/<ID>.md` from `docs/learning/templates/recap.md`, so the
   human can re-read the ticket later and recap it. Sources: the worklog (answers, "Missed" lines, failing tests,
   teach-back grades, problems named), the review findings in their code, the ADRs and notes just written, and the code
   (real file:line). No new questions. **≤ 2 screens (~120 lines):** core ideas, their mistakes and what each note and
   ADR now says; a detail appears only if it was their mistake. Their reasoning is quoted as theirs; your explanations
   are marked `(Claude)`. It ships in step 7's commit.
6. **Write** (don't show it first; the report in step 7 summarizes it):
   - `PROGRESS.md` › Completed (newest first), the template there, **≤ 10 lines**: what it does, not a diary. Include
     `- Hours: est <Est h> / actual <sum of worklog sessions; ask for one number if there is none>` and
     `- Learning: [x] concept:<slug> (<link>) · [x] tech:<slug> · [x] adr:<NNNN or n/a> · teach-back: pass (<k>/<N>) · recall: <ID> <solid|ok|weak>`.
     Update **Current state** (last, next from `python scripts/claude/ctx.py next`, build status). **Key decisions log:**
     only what would make a future ticket wrong if forgotten, ≤ 2 lines each. **Deferred / noticed:** one line per
     item, only if a future ticket must act on it.
   - More than 5 Completed entries → move the oldest verbatim to the top of `docs/progress-archive.md`.
   - `tickets/status.md`: State `done`, Actual h. Never touch Mode. Worklog: `- <date> — 0h — closed`.
   - The commit-msg hook re-checks the Learning line, the board and the findings when step 7 commits.
7. **Ship (git flow).** Only after step 6 is saved. The human running `/close` is the explicit request to commit,
   push, open the PR and merge it. Do all of this, in order, without asking again:
   1. **Start clean.** Must be on `main`. Run `git fetch` and `git pull --ff-only`. Check `git status`: every
      changed file must belong to this ticket (code, tests, docs, `PROGRESS.md`, `tickets/status.md`, the
      worklog). Anything unrelated → list it and ask. Stage files by path, never `git add -A` or `git add .`.
   2. **Branch.** `git switch -c <branch>` from `main`. Name: ticket ID in lowercase, then 2–4 kebab-case words
      from the title, e.g. `e2-3-flyway-v1`, `e5-0-reviews-claim`. Never a branch that already exists.
   3. **Commit.** Subject exactly `<ID>: <ticket title>` (e.g. `E2-3: Flyway V1 migration`); body: a few bullets
      of what changed and why. **No `Co-Authored-By` or any AI-attribution trailer** (the human's saved
      preference overrides the default). Never `--no-verify`. If the hook refuses, fix the cause and stop if
      it is a real gate failure; do not work around it.
   4. **Push → PR → CI → merge → back to `main`: delegate to the `ci-runner` subagent** (Agent tool,
      `subagent_type: "ci-runner"`, runs on Sonnet). Send only:
      > Branch `<branch>`. PR title: `<commit subject>`. green runs: `<N>`. PR body:
      > <short body: Built / Tests from the PROGRESS entry, plus any risk worth watching in CI>

      `N` = the number of consecutive green CI runs an acceptance criterion demands (e.g. "3 consecutive CI
      runs"), else 1. Run it in the background and, while it runs, tell the human to read the recap
      (`docs/learning/recaps/<ID>.md`, a clickable path). The agent stops on red without merging; relay its report
      unchanged. The human decides the next move.
   5. **Report** in ≤ 8 lines: the ticket in two sentences (what the pipeline can do now that it couldn't before), its
      core ideas, deferred findings if any, the PR link, the new `main` commit, `Next: /ticket <next id>`.
      Then, **always** (the human's request, 2026-12-08), outside the 8 lines: (a) a **problem → pattern → solution**
      table, one row per entry in the worklog's "Problems named": handle (2–3 words) · problem (one sentence) · pattern
      · solution here · pattern page (link, new or updated); (b) one line each for notes, ADRs and recall rows
      written, saying plainly when none was written.

   If any command fails unexpectedly, stop at that point and say exactly where the repo is left (branch, pushed or
   not, PR open or not).
