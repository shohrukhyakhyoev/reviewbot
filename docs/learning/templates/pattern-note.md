---
slug: <slug from the pattern registry in docs/learning/ticket-notes.md>
title: <pattern or problem-class name, e.g. "Idempotent consumer">
problem: <one generic sentence, no reviewbot names: "a message can arrive more than once; its effect must happen once">
kind: <System design | Concurrency | Data | Code design | Security | Ops | Java & Spring internals>
roadmap-area: <e.g. Async Messaging>
status: draft            # draft → lite (every section filled) → understood (every claim verified)
notion: pending          # inbox fallback only: pending | synced <url>
last-reviewed: YYYY-MM-DD
---

<!-- One page per PROBLEM CLASS (CLAUDE.md amendment 10: problem → name → options → trade-offs → choice → transfer).
     The page must stay true if reviewbot disappears: reviewbot is one example, not the subject.
     TWO PARTS. The human's sections carry every idea of theirs (Claude fixes grammar only and adds
     "Correction (Claude):" under a wrong sentence). Claude's sections are headed "(Claude)", ≤ 4 lines or one small
     table each, facts from the spec, the code (real file:line) and official docs, "unverified" if unchecked.
     An option the human missed is a row marked "(Claude, missed)" in their Options table, never their sentence. -->

## Problem and the signal (mine)
<The problem in general terms, 2–3 sentences. Then the signal: "when I see …, I should think of this".>

## Options (mine)
| Option | How it works (one line) | What it costs | When it's the right one |
|---|---|---|---|
| | | | |

## reviewbot's choice and why (mine)
<Which option(s) reviewbot uses, why here, and what it accepts in exchange. Link the ADR or "spec Appendix #n".>

## Where else it applies (mine: at least two systems outside reviewbot)
- <e.g. payment webhooks: …>
- <e.g. email sending from an order service: …>

## When NOT to use it (mine)
<The situation where this solution is wrong or overkill, and what to do instead.>

## Mechanism (Claude)
<The moving parts and the guarantee, ≤ 4 lines; a small diagram is fine.>

## Where it shows up in reviewbot (Claude)
| Ticket | Code location (file, line) | Invariant / spec § | What it does there |
|---|---|---|---|

## What I missed at first (Claude)
<From the worklogs' "Answers (for notes)" and "Problems named": what the human got wrong or did not see, one line
 each with the right answer. Their weak spots are the interview risk, so name them plainly.>

## Interview questions I can now answer (mine: at least one)
1. <scenario question>: <my answer in 2–3 sentences>

## Sources
- spec §…
- <official docs / book chapter>
