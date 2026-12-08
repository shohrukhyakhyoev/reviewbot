---
name: notes
description: Show which concept notes, tech pages and ADR the current ticket requires and whether each exists (Notion, or the local inbox fallback). Harvest notes from the answers the human already gave, draft an ADR from a decision the human made, deepen one by interview on request, check one, or sync inbox notes to Notion.
argument-hint: "[status | harvest | adr <title> | write <slug> | check <slug or ADR file> | sync]"
disable-model-invocation: true
---

Current ticket: !`python "${CLAUDE_PROJECT_DIR}/scripts/claude/ctx.py" current`

!`python "${CLAUDE_PROJECT_DIR}/scripts/claude/ctx.py" notes`

Notion config (`docs/learning/notion.json`): !`cat "${CLAUDE_PROJECT_DIR}/docs/learning/notion.json" 2>/dev/null || echo "(missing)"`
Inbox fallback (`docs/learning/inbox/`): !`ls "${CLAUDE_PROJECT_DIR}/docs/learning/inbox" 2>/dev/null || echo "(empty)"`

---

Rules: `docs/learning/ticket-notes.md`. Templates: `docs/learning/templates/` (pattern notes: `pattern-note.md`, the
loop of CLAUDE.md amendment 10; one page per problem class). A note is a one-screen reminder, not a
chapter. It has **two parts**:
- **The human's sections** (pattern: Problem + signal, Options, reviewbot's choice and why, Where else it applies,
  When not to use it, interview answers; tech: "Problems it solves here", "Mental model", interview answers): every
  idea there is the human's; you fix only grammar, spelling, word choice and structure. An option they missed goes
  into the Options table as a row marked `(Claude, missed)`, never as their sentence.
- **Claude's sections** (everything else, headed `(Claude)`): **≤ 4 lines or one small table each**. Facts only, from the
  spec (`ctx.py spec`), the code (open the file; real file:line) and official docs, with one concrete reviewbot
  example; "unverified" for what you could not check. Never invent a guarantee or a number.

## Where to look
- **Notion first:** load the Notion tools with ToolSearch (`notion query data sources`, `notion fetch`,
  `notion create pages`, `notion update page`). Query the `concepts_data_source` / `tech_data_source`
  from `notion.json` by the **Slug** property (e.g. rows mode filtered on Slug). Read **Status** and
  **Tickets** from the properties, then fetch the page to confirm "Where it shows up" mentions the ticket.
  New pages go into those data sources with Name, Slug, Status=draft, Roadmap area/Version and Tickets set.
- **Fallback:** if `notion.json` has null IDs, the tools are missing, or a call errors, use
  `docs/learning/inbox/<slug>.md` (frontmatter `notion: pending`). Say that the fallback was used.

## `status` (default)
Print one table: note · kind · exists? · status (`draft`/`lite`/`understood`) · mentions this ticket? ·
location. A note passes `/close` only with status lite or understood **and** a mention of the ticket ID.
For an ADR row: `required` → a `docs/adr/*.md` file naming the ticket; `if: …` → did that choice come up?

## `harvest` (what `/close` runs): no interview
For each required note:
1. **It exists and is `lite` or better** → append this ticket's "Where it shows up" row (real file:line, invariant or §)
   or tech section, and add the ticket to Tickets. Add a sentence of the human's only if a logged answer says
   something new. **No questions.**
2. **It is new** → create it from the template. Fill the human's sections from the worklog's "Answers (for notes)",
   "Problems named" and the teach-back, polished only. Set the Problem and Kind properties. Fill your sections, including "What I missed at first" from the logged "Missed" lines.
3. **Fact-check** every human sentence against the spec and the code (spec wins). A wrong one gets a
   `Correction (Claude):` line directly under it, with the right answer and its source. Never leave a wrong answer
   standing alone, and never put your own words into the human's section.
4. **A new note with no human sentence** → ask one question at middle-interview level, **one per ticket in total**: pick the
   note that matters most. Any other such note stays `draft`; list it and say the gate needs its answer.
5. Set Status `lite` and Last reviewed only **after** the write succeeded and one fetch shows: no template prompt left,
   no mangled markup, "Where it shows up" names the ticket with a file:line you opened. Put file names such as
   `CLAUDE.md` in backticks (Notion turns a bare one into a broken link); write table headers as "Code location
   (file, line)", not "file:line". Notion unreachable → the inbox file.
6. Report one line per note. Don't print the notes here; `/close`'s recap (step 5b) says what each note now holds.

## `adr <title>`
Only for an architecture or backend choice the human made between ≥ 2 real options. **≤ 30 lines**, from
`docs/learning/templates/adr.md`. You draft Context, Options, Consequences and Relation to the spec. **Decision and
Learning point are the human's reasoning from the chat**, polished only; no reason given yet → ask one question: "Why this
one, and what did you give up?" Set Author to "the human's decision; drafted by Claude", and add the index row in
`docs/adr/README.md`. The guard asks the human before the file is written; that approval is the sign-off.

## `write <slug>` (optional, only when the human runs it)
Deepen one concept note or tech page by interview: at most 3 questions, one at a time, grounded in file:line or §.
Polish, fact-check and `Correction (Claude)` as in `harvest`. Write it, show the exact text, apply corrections.
`understood` only when every section is verified.

## `check <slug>` (or `check docs/adr/NNNN-*.md`)
**Read-only: never edit, append to or rewrite it.** Get the text (Notion by Slug, the inbox file or the ADR file).
Compare it with the template, check each technical claim against the spec and the code, and open every "Where it shows
up" file:line. Report at most 5 problems, the ones that would hurt in an interview, as questions:
`[missing|wrong|vague|unlinked] <section>: <question that makes them find it>`.
End with: "Status claim `<lite|understood>`: supported / not yet supported".

## `sync`
For each inbox file with `notion: pending`, create the Notion page with its content, then set
`notion: synced <url>` in the file. Report what was synced.
