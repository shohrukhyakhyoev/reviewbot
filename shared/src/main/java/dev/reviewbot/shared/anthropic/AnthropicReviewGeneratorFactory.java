package dev.reviewbot.shared.anthropic;

import dev.reviewbot.shared.config.ModelDefaults;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.ReviewGenerator;
import dev.reviewbot.shared.review.ReviewGeneratorFactory;
import dev.reviewbot.shared.review.SizeGuardedReviewGenerator;
import dev.reviewbot.shared.review.TokenBudget;

/** The v1 factory (§14.2); every generator it hands out is size-guarded (step 9). */
public final class AnthropicReviewGeneratorFactory implements ReviewGeneratorFactory {

  private final InstallationRepository installations;
  private final KeyCryptoService crypto;
  private final ReviewPromptBuilder prompts;
  private final AnthropicMessagesClient client;
  private final CallDecorator decorator;
  private final TokenBudget budget;

  public AnthropicReviewGeneratorFactory(
      InstallationRepository installations,
      KeyCryptoService crypto,
      ReviewPromptBuilder prompts,
      AnthropicMessagesClient client,
      CallDecorator decorator,
      TokenBudget budget) {
    this.installations = installations;
    this.crypto = crypto;
    this.prompts = prompts;
    this.client = client;
    this.decorator = decorator;
    this.budget = budget;
  }

  @Override
  public ReviewGenerator generatorFor(long installationId) {
    return new SizeGuardedReviewGenerator(
        new AnthropicReviewGenerator(installationId, installations, crypto, prompts, client, decorator),
        budget);
  }

  @Override
  public ModelRef modelFor(long installationId, String repoOverride) {
    if (repoOverride != null && !repoOverride.isBlank()) {
      return new ModelRef(repoOverride);
    }
    return new ModelRef(
        installations.findDefaultModel(installationId).orElse(ModelDefaults.DEFAULT_MODEL));
  }
}
