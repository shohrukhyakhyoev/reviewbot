package dev.reviewbot.worker.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * What the review pipeline needs beyond §12's numbers ({@code reviewbot.pipeline.*}): GitHub App
 * identity, the marker secret, provider endpoints and the KMS master key. Startup fails on a missing
 * value, never the first review.
 */
@ConfigurationProperties("reviewbot.pipeline")
public record PipelineProperties(
    long githubAppId,
    String githubPrivateKey,
    @DefaultValue("https://api.github.com") String githubBaseUrl,
    String botLogin,
    String markerSecret,
    @DefaultValue("https://api.anthropic.com") String anthropicBaseUrl,
    @DefaultValue("eu-central-1") String kmsRegion,
    String kmsMasterKeyId,
    String kmsEndpoint) {

  public PipelineProperties {
    if (githubAppId < 1) {
      throw new IllegalArgumentException(
          "reviewbot.pipeline.github-app-id must be set (env GITHUB_APP_ID)");
    }
    requireText(githubPrivateKey, "github-private-key", "GITHUB_APP_PRIVATE_KEY");
    requireText(githubBaseUrl, "github-base-url", "GITHUB_BASE_URL");
    requireText(botLogin, "bot-login", "REVIEWBOT_BOT_LOGIN");
    requireText(markerSecret, "marker-secret", "REVIEWBOT_MARKER_SECRET");
    requireText(anthropicBaseUrl, "anthropic-base-url", "ANTHROPIC_BASE_URL");
    requireText(kmsRegion, "kms-region", "KMS_REGION");
    requireText(kmsMasterKeyId, "kms-master-key-id", "KMS_MASTER_KEY_ID");
  }

  /** The KMS endpoint to use instead of AWS's, e.g. a local emulator; absent in production. */
  boolean hasKmsEndpoint() {
    return kmsEndpoint != null && !kmsEndpoint.isBlank();
  }

  private static void requireText(String value, String name, String env) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(
          "reviewbot.pipeline." + name + " must be set (env " + env + ")");
    }
  }

  // The private key and the marker secret never reach a log line.
  @Override
  public String toString() {
    return "PipelineProperties[githubAppId="
        + githubAppId
        + ", githubBaseUrl="
        + githubBaseUrl
        + ", botLogin="
        + botLogin
        + ", anthropicBaseUrl="
        + anthropicBaseUrl
        + ", kmsRegion="
        + kmsRegion
        + ", kmsMasterKeyId="
        + kmsMasterKeyId
        + ", kmsEndpoint="
        + kmsEndpoint
        + "]";
  }
}
