---
name: review-mine
description: Fresh-context code review of the current Own/Pair ticket by the java-mentor subagent, two rounds at most. Findings are recorded verbatim; the close gate stays blocked while any must-fix or should-fix is open. /close runs it automatically.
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
   > Ticket <ID>, mode <mode>, fingerprint <fp>, round <1|2>. Review the changes:
   > <`$ARGUMENTS` if given, else "`git diff HEAD` plus untracked files under src/">.
   > [Pair only] Human-written: <the main-logic methods>. Everything else is Claude's.
   > [round 2 only] Changed since round 1: <files>. Verify the open findings and review only those changes.
   > [if true] Tests are green, do not build.
   > Write your report to .review/<ID>.md.
3. **Record it verbatim:** run `python scripts/claude/ctx.py record-review <ID>`. The script copies every finding
   row byte-for-byte into the worklog, changes only Status cells for re-reviewed findings, logs the review at
   this fingerprint, and updates `docs/learning/principles.md`. You never retype, merge, soften or drop a
   finding. If the script rejects the report (malformed row), send the mentor its error message, ask it to
   rewrite the file, and record again.
4. **Show the human** the script's gate line and one row per must-fix / should-fix: ID · what is wrong, in plain
   words · who fixes it. The full report stays in `.review/<ID>.md`. Don't list nits or open a discussion on them.
5. **Fix, two rounds at most:**
   - **Own:** the human fixes; `/hint R<n>` per finding.
   - **Pair:** fix everything in one batch without asking, including should-fix findings in the human's methods (tell
     them the principle in one line). **Exception:** a must-fix inside a core idea is theirs; give it as a
     `TODO(human)` with steps. Take a nit only when it is a one-line change in a file you are fixing anyway.
   - Before round 2, re-read each fix against the invariants and run the module's tests. Fixes that opened new holes
     are what made earlier tickets take 4–8 rounds.
   - **After round 2:** an open `must-fix` is always fixed and verified again. For an open `should-fix`, give the
     human one line and let them choose: fix, or defer with `python scripts/claude/ctx.py defer <ID> R<n>` (it
     refuses before two recorded reviews, and refuses anything but a should-fix) plus one line in PROGRESS.md
     "Deferred / noticed". Deferring is always the human's choice.
   - Nits the human declines: `python scripts/claude/ctx.py skip-nit <ID> R<n>`. Open nits never block.
