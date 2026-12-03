# 0011: The GitHub client reports a partial diff; the pipeline decides what to do with it

- **Date:** 2026-12-03
- **Ticket:** E5-1
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)

## Context
GitHub's PR files listing leaves out the patch of a text file whose diff is too large, and it stops listing at 3000
files. Read naively, both look like "no change", and the model would review code it never saw, without anyone
knowing. The spec says nothing about a partial diff.

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A: the client fails the PR (e.g. DIFF_TOO_LARGE) | simple; never reviews half a diff | a PR with one huge lockfile can never be reviewed |
| B: the client reports it (`patchOmitted`, `listingCut`), the pipeline decides | review the rest and say what was skipped; policy stays in one place | every consumer of `Diff` must check `isComplete()` |

## Decision
B: the client reports it and the pipeline decides (`DiffFile.patchOmitted`, `Diff.listingCut`, `Diff.isComplete()`;
`GitHubClient.java:77`). A missing patch counts as omitted unless GitHub says 0 changes (fail closed).

## Consequences
- Positive: a huge generated file no longer blocks a PR's review; the client stays a mechanism, not a policy.
- Negative / accepted cost: until step 9 handles the flags, the prompt builder renders an omitted file as an empty patch.
- Constraint for future tickets: the step-9 ticket must render "(changes not shown)" or decide on `!isComplete()`.

## Relation to the spec
No spec coverage: implementation detail of §7.1 steps 3 and 9. Spec-update candidate (partial-diff policy).

## Learning point
Failing the PR inside the client means one huge lockfile blocks its review forever; when the client only reports
the gap, the pipeline can review the rest and say what it skipped.

## Revisit when
The step-9 ticket chooses the policy, or GitHub changes its file and patch limits.
