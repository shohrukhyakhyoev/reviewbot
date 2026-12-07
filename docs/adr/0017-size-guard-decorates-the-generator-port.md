# 0017: Put the size guard in a decorator on the `ReviewGenerator` port, composed by the factory

- **Date:** 2026-12-07
- **Ticket:** E5-6
- **Status:** accepted
- **Author:** the human's decision; drafted by Claude (Decision and Learning point are the human's reasoning)
- **Problem class:** `gof-decorator` (add a check around a port without changing its callers or its implementation)

## Context
§7.1 step 9 refuses a diff (TERMINAL `DIFF_TOO_LARGE`) when chars/4 > 0.9 × the model's budget, before any LLM call.
The check needs per-model budgets and what the prompt adds around the files, which is provider knowledge, while
§14.2 keeps the pipeline provider-neutral. Both workers run the same core, so every caller of `generate` needs it.

## Options considered
| Option | Pros | Cons |
|---|---|---|
| A: a step inside `ReviewGeneration.run` | visible in the step list | the pipeline learns budgets and prompt allowances; another caller of `generate` must repeat it |
| B: `SizeGuardedReviewGenerator` around the port, wrapped by the factory | no caller can skip it; pipeline stays neutral | estimates from the neutral `Diff`, not the exact provider prompt |
| C: inside the Anthropic adapter, counting the exact prompt | exact | runs after the key decrypt; a second adapter must copy it |

## Decision
B: every generator `AnthropicReviewGeneratorFactory` hands out is wrapped in the guard.

## Consequences
- Positive: refused before the key decrypt, with sizes only in the message; each model measured against its own budget.
- Negative / accepted cost: an estimate (chars/4 rounded up + 2 000 + 32 per file); the provider's 400 stays the backstop.
  `ReviewPromptBuilderTest` pins the real prompt inside the allowances.
- Constraint for future tickets: the guard never catches, reclassifies or has side effects. E8's breaker goes inside the
  guard, so a refusal never counts as a provider failure. A new adapter gets the guard by going through the factory.

## Relation to the spec
Implements §7.1 step 9 and §14.2 within the freedom they leave: the spec fixes the order, not where the check lives.

## Learning point
A decorator around `generate` that checks the size first keeps the prompt and LLM details out of the pipeline, and no
caller can forget the check, the retry worker included. It is a pre-check: like a card limit checked in front of the
bank, two requests can both pass it, so the provider still decides.

## Revisit when
A second provider with a different tokenizer lands, or the DLQ shows `DIFF_TOO_LARGE` for PRs that would have fit.
