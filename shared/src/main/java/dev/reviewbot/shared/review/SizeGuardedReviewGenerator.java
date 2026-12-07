package dev.reviewbot.shared.review;

import java.util.Objects;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;

/**
 * §7.1 step 9 as a decorator: refuses a diff whose prompt would not fit the model's budget before
 * the delegate spends anything on it (key decrypt, LLM call).
 */
public final class SizeGuardedReviewGenerator implements ReviewGenerator {

  // Room for what every prompt adds around the files; ReviewPromptBuilderTest keeps the adapter inside it.
  public static final int PROMPT_ALLOWANCE_CHARS = 2_000;
  public static final int PER_FILE_ALLOWANCE_CHARS = 32;

  private final ReviewGenerator delegate;
  private final TokenBudget budget;

  public SizeGuardedReviewGenerator(ReviewGenerator delegate, TokenBudget budget) {
    this.delegate = Objects.requireNonNull(delegate, "delegate");
    this.budget = Objects.requireNonNull(budget, "budget");
  }

  @Override
  public Review generate(Diff diff, ReviewContext context, ModelRef model) {
    long estimatedTokens = estimatedTokens(diff);
    long thresholdTokens = budget.guardThresholdTokens(model.id());
    if (estimatedTokens > thresholdTokens) {
      throw new TerminalReviewException(
          FailureClass.DIFF_TOO_LARGE,
          "estimated " + estimatedTokens + " tokens, over the " + thresholdTokens + " allowed for " + model.id());
    }
    return delegate.generate(diff, context, model);
  }

  // Rounds up: 540 001 chars is 135 000.25 tokens, over a 135 000 threshold, not on it.
  private long estimatedTokens(Diff diff) {
    return Math.ceilDiv(estimatedChars(diff), budget.charsPerToken());
  }

  private static long estimatedChars(Diff diff) {
    long chars = PROMPT_ALLOWANCE_CHARS;
    for (DiffFile file : diff.files()) {
      chars += file.path().length() + file.status().length() + file.patch().length() + PER_FILE_ALLOWANCE_CHARS;
    }
    return chars;
  }
}
