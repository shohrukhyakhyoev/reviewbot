# 0016: Read the review's diff by commit SHA (compare base...head), never by PR number

- **Date:** 2026-12-07
- **Ticket:** E5-6
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)
- **Problem class:** `check-then-act` (a value checked at one moment, used later after it may have moved; ABA)

## Context
The post, the row and the dedup marker all name the head SHA that steps 3 and 6 fixed, so step 8 must read exactly
that commit's code. The PR files listing is addressed by PR number and follows every push, even between its pages.
A push after step 3 produced a review recorded as X that covered Y (R1): X was never reviewed and is later skipped by
its marker (P1-1), and Y is reviewed twice. §7.1 step 8's fallback says "full PR diff" without naming the call.

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A: re-check the head after the listing; skip as superseded if it moved | keeps the 3 000-file listing | still check-then-act: a head that goes X → Y → X passes with Y's files (ABA); a skip after the claim had no contract (R3) |
| B: `compare/{base.sha}...{liveHead}`, pinned by SHA | the content is the named commit's, nothing left to race; one call | ≤ 300 files per comparison, so bigger PRs are cut and flagged (ADR 0018) |

## Decision
B. A was chosen after review round 1 and replaced after round 2 found its ABA hole.

## Consequences
- Positive: what is posted and recorded is always the named commit's code; a newer push is reviewed by its own event.
- Negative / accepted cost: PRs over 300 changed files are reviewed in part; a comparison without `files` fails UNCLASSIFIED (R4).
- Constraint for future tickets: every diff source reads by SHA (E9-3 included). `getPullRequestFiles` is deleted; the
  backlog's wording for step 8 (L715, L860) is overridden. VERIFY before the first deploy: `pull_request.base.sha`
  refreshes on push, and three-dot compares from the merge base (§19 #10).

## Relation to the spec
Implements §7.1 step 8's full-PR fallback within the freedom it leaves; upholds P1-1. Overrides the backlog, not the spec.

## Learning point
Our live fetch was only check-then-act: between the live fetch at step 3 and the diff fetch a new commit may come.
Reading by SHA makes the label and the content match, and the newer commit gets its own review.

## Revisit when
The share of PRs cut at 300 files becomes noticeable, or GitHub changes the comparison's file limit.
