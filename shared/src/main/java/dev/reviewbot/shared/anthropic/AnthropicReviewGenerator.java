package dev.reviewbot.shared.anthropic;

import dev.reviewbot.shared.crypto.EncryptedApiKey;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.review.Diff;
import dev.reviewbot.shared.review.ModelRef;
import dev.reviewbot.shared.review.Review;
import dev.reviewbot.shared.review.ReviewContext;
import dev.reviewbot.shared.review.ReviewGenerator;

/** The v1 adapter (§14.2), one per installation. It holds no key: {@code generate} decrypts it. */
final class AnthropicReviewGenerator implements ReviewGenerator {

  private final long installationId;
  private final InstallationRepository installations;
  private final KeyCryptoService crypto;
  private final ReviewPromptBuilder prompts;
  private final AnthropicMessagesClient client;
  private final CallDecorator decorator;
  private final FindingsParser parser = new FindingsParser();

  AnthropicReviewGenerator(
      long installationId,
      InstallationRepository installations,
      KeyCryptoService crypto,
      ReviewPromptBuilder prompts,
      AnthropicMessagesClient client,
      CallDecorator decorator) {
    this.installationId = installationId;
    this.installations = installations;
    this.crypto = crypto;
    this.prompts = prompts;
    this.client = client;
    this.decorator = decorator;
  }

  @Override
  public Review generate(Diff diff, ReviewContext context, ModelRef model) {
    requireOwnPr(context);
    String apiKey = crypto.decrypt(installationId, storedKey());
    ReviewPrompt prompt = prompts.build(diff);
    Completion answer = decorator.call(() -> client.send(apiKey, prompt, model));
    return parser.parse(answer);
  }

  private void requireOwnPr(ReviewContext context) {
    long prInstallation = context.pr().installationId();
    if (prInstallation != installationId) {
      throw new IllegalArgumentException(
          "generator of installation " + installationId + " got a PR of " + prInstallation);
    }
  }

  private EncryptedApiKey storedKey() {
    return installations
        .findEncryptedApiKey(installationId)
        .orElseThrow(
            () ->
                new TerminalReviewException(
                    FailureClass.MISSING_OR_INVALID_API_KEY, "no API key stored"));
  }
}
