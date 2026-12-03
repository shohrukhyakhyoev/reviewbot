package dev.reviewbot.shared.anthropic;

import dev.reviewbot.shared.config.ModelDefaults;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.ReviewGenerator;

/** Resolves the generator and the model for one installation and repo (§14.2). */
public final class AnthropicReviewGeneratorFactory {

  private final InstallationRepository installations;
  private final KeyCryptoService crypto;
  private final ReviewPromptBuilder prompts;
  private final AnthropicMessagesClient client;
  private final CallDecorator decorator;

  public AnthropicReviewGeneratorFactory(
      InstallationRepository installations,
      KeyCryptoService crypto,
      ReviewPromptBuilder prompts,
      AnthropicMessagesClient client,
      CallDecorator decorator) {
    this.installations = installations;
    this.crypto = crypto;
    this.prompts = prompts;
    this.client = client;
    this.decorator = decorator;
  }

  public ReviewGenerator generatorFor(long installationId) {
    return new AnthropicReviewGenerator(
        installationId, installations, crypto, prompts, client, decorator);
  }

  /** {@code repoOverride} is null or blank when the repo config names no model. */
  public ModelRef modelFor(long installationId, String repoOverride) {
    if (repoOverride != null && !repoOverride.isBlank()) {
      return new ModelRef(repoOverride);
    }
    return new ModelRef(
        installations.findDefaultModel(installationId).orElse(ModelDefaults.DEFAULT_MODEL));
  }
}
