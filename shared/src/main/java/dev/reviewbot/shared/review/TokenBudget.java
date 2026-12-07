package dev.reviewbot.shared.review;

/** How large a review request may be (§7.1 step 9, O8). */
public interface TokenBudget {

  int charsPerToken();

  /** Estimated tokens above this trip the size guard. */
  long guardThresholdTokens(String modelId);
}
