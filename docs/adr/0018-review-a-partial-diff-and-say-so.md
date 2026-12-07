# 0018: Review a partial diff, and tell the model and the user what was left out

- **Date:** 2026-12-07
- **Ticket:** E5-6
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)
- **Problem class:** `retry-dlq-topology` (which failures are terminal; a partial input is not a failure)

## Context
ADR 0011 left the partial-diff policy to the step that consumes the diff. A diff is partial when GitHub leaves out a
file's patch (too large, generated) or cuts the comparison at 300 files (ADR 0016). The spec has no partial-diff rule.

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A: refuse a partial diff (TERMINAL) | never half a review | one lockfile blocks the PR's review forever |
| B: review what is there, silently | simplest | the model judges files it never saw; the user thinks the whole PR was reviewed |
| C: review what is there; tell the model (prompt notes) and the user (comment note) | useful review, honest scope | E5-7 must render the note; the prompt grows by a few lines |

## Decision
C. Review anyway; the user must know, and the model is informed so it writes a short note.

## Consequences
- Positive: a huge generated file no longer blocks a review, and nobody mistakes a partial review for a full one.
- Negative / accepted cost: an issue that spans an omitted file can be missed.
- Constraint for future tickets: `FilteredReview.diffComplete` carries the flag; E5-7 renders the incomplete note, also
  on a zero-findings post. The prompt marks an omitted file "changes not shown" and adds `OMITTED_NOTE` / `CUT_NOTE`
  (trusted text, no PR data).

## Relation to the spec
No spec coverage: closes ADR 0011's open point within §7.1 steps 9–12. Spec-update candidate (partial-diff policy).

## Learning point
First I thought only the user must know and the model needn't. The model has to be told too, so it writes a short note.

## Revisit when
The spec adds a partial-diff rule, or v2 chunking (§14.5) reviews big PRs whole.
