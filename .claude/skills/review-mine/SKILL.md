---
name: review-mine
description: Fresh-context code review of the current Own/Pair ticket by the java-mentor subagent, repeated until a full round finds no new correctness problem. Findings are recorded verbatim; the close gate stays blocked while any must-fix or should-fix is open. /close runs it automatically.
argument-hint: "[git range or files, default: working tree vs HEAD]"
disable-model-invocation: true
---

Current ticket: !`python "${CLAUDE_PROJECT_DIR}/scripts/claude/ctx.py" current`
Fingerprint now: !`python "${CLAUDE_PROJECT_DIR}/scripts/claude/ctx.py" fingerprint`

```!
git status --short
git diff HEAD --stat
```

---

Normally `/close` does this in the background. Run it by hand only for an early review.

1. **No current ticket:** stop. **Delegate mode:** the code is Claude's, so suggest `/code-review` instead and stop.
2. **Delegate to the `java-mentor` subagent** (Agent tool, `subagent_type: "java-mentor"`). Never a fork: the
   reviewer must not see this conversation. Send only this message:
   > Ticket <ID>, mode <mode>, fingerprint <fp>, round <n>. Review the whole ticket:
   > <`$ARGUMENTS` if given, else "`git diff HEAD` plus untracked files under src/">.
   > [Pair only] Human-written: <the main-logic methods>. Everything else is Claude's.
   > [if true] Tests are green, do not build.
   > Write your report to .review/<ID>.md.
3. **Record it verbatim:** run `python scripts/claude/ctx.py record-review <ID>`. The script copies every finding
   row byte-for-byte into the worklog, changes only Status cells for re-reviewed findings, logs the review at
   this fingerprint, and updates `docs/learning/principles.md`. You never retype, merge, soften or drop a
   finding. If the script rejects the report (malformed row), send the mentor its error message, ask it to
   rewrite the file, and record again.
4. **Show the human** the script's gate line and one row per must-fix / should-fix: ID · what goes wrong, in plain
   words · who fixes it. For a correctness finding in their logic show only the **symptom** (scenario, expected,
   actual): no line, no cause. The full report stays in `.review/<ID>.md`. Don't list nits or discuss them.
5. **Fix:**
   - **Own:** the human fixes; `/hint R<n>` per finding.
   - **Pair, in your code:** fix everything in one batch without asking.
   - **Pair, in the human's main logic:** a **correctness** finding (must-fix or should-fix) is theirs to debug. Write a
     failing test that reproduces it if you can, and give the symptom as `.claude/output-styles/pair.md` section 3 says.
     Clean-code, design and other findings there: you fix them and name the principle in one line.
   - Take a nit only when it is a one-line change in a file you are fixing anyway.
   - Re-read each fix against the invariants and run the module's tests before the next round.
6. **Repeat with a fresh mentor.** After any code change, run another **full** round (the whole ticket, not just the
   changed lines). Stop when a round at the final fingerprint has no new correctness finding and the gate is clear.
   History is why: 14 of 56 must/should findings came after round 1, and 7 after round 2, among them an I9 and an I7
   break. The rounds run in the background, so they cost the human nothing unless their own logic is wrong.
7. **What may stay open:** nits, and a **non-correctness** should-fix the human chooses to defer:
   `python scripts/claude/ctx.py defer <ID> R<n>` (the script refuses must-fix, refuses every correctness finding, and
   refuses before two recorded reviews), plus one line in PROGRESS.md "Deferred / noticed".
   Nits the human declines: `python scripts/claude/ctx.py skip-nit <ID> R<n>`. Open nits never block.
