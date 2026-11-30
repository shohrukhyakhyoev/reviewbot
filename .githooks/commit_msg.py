#!/usr/bin/env python3
"""commit-msg gate: a ticket-close commit ("E4-0: title") must carry a passed learning gate.

Checks the STAGED versions of PROGRESS.md and tickets/status.md:
  - PROGRESS.md has a "### [E4-0] ..." Completed entry
  - that entry has a "- Learning:" line with no unchecked "[ ]" item and "teach-back: pass"
  - tickets/status.md row for E4-0 has State "done"
  - .claude/worklog/E4-0.md has no must-fix / should-fix review finding that blocks (same rule as ctx.blocks;
    selftest.py checks that the two agree)
/close writes all of that only after the gate passed. Other commit subjects are not checked.
"""
from __future__ import annotations

import re
import subprocess
import sys

try:
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
except Exception:
    pass


def staged(path: str) -> str:
    r = subprocess.run(["git", "show", f":{path}"], capture_output=True)
    if r.returncode == 0:
        return r.stdout.decode("utf-8", "replace")
    try:
        with open(path, encoding="utf-8") as f:
            return f.read()
    except OSError:
        return ""


def fail(msg: str) -> int:
    print(f"\n✗ commit-msg gate: {msg}\n  Run /close in Claude Code (it writes the PROGRESS entry only after the "
          f"learning gate passes), or use 'wip(<ID>): ...' for an intermediate commit.\n", file=sys.stderr)
    return 1


def blocks(severity: str, stage: str, status: str) -> bool:
    if severity not in ("must-fix", "should-fix"):
        return False
    if status == "deferred":
        return severity == "must-fix" or stage == "correctness"
    return status not in ("fixed", "withdrawn")


def main(msg_file: str) -> int:
    with open(msg_file, encoding="utf-8") as f:
        subject = next((l for l in f.read().splitlines() if l.strip() and not l.startswith("#")), "")
    m = re.match(r"^(E\d+-\d+[ab]?):\s", subject)
    if not m:
        return 0
    tid = m.group(1)
    progress = staged("PROGRESS.md")
    entry = re.search(rf"^### \[{re.escape(tid)}\].*?(?=^### |^## |^---\s*$|\Z)", progress, re.M | re.S)
    if not entry:
        return fail(f"PROGRESS.md (staged) has no '### [{tid}] ...' Completed entry.")
    learning = re.search(r"^- Learning:(.*)$", entry.group(0), re.M)
    if not learning:
        return fail(f"the [{tid}] entry in PROGRESS.md has no '- Learning:' line.")
    line = learning.group(1)
    if "[ ]" in line:
        return fail(f"the [{tid}] Learning line still has unchecked items: {line.strip()}")
    if not re.search(r"teach-back:\s*pass", line, re.I):
        return fail(f"the [{tid}] Learning line does not record 'teach-back: pass'.")
    header, state = None, None
    for l in staged("tickets/status.md").splitlines():
        cells = [c.strip() for c in l.strip().strip("|").split("|")]
        if header is None and "State" in cells:
            header = cells
        elif header and cells and cells[0] == tid:
            state = dict(zip(header, cells)).get("State")
            break
    if state != "done":
        return fail(f"tickets/status.md (staged) does not mark {tid} as done (State={state}).")
    # review gate: nothing blocking in the worklog's Review findings table
    wl, on, blocking = staged(f".claude/worklog/{tid}.md"), False, []
    for l in wl.splitlines():
        if l.startswith("## "):
            on = l.startswith("## Review findings")
            continue
        cells = [c.strip() for c in l.strip().strip("|").split("|")]
        if on and len(cells) >= 8 and re.fullmatch(r"R\d+", cells[0]):
            if blocks(cells[1], cells[2], cells[7]):
                blocking.append(f"{cells[0]} ({cells[1]})")
    if blocking:
        return fail(f"blocking review findings in .claude/worklog/{tid}.md: {', '.join(blocking)}. "
                    "Fix them and re-run /review-mine.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
