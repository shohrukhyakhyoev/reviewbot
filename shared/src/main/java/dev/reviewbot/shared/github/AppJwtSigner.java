package dev.reviewbot.shared.github;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;

/** Signs the short-lived App JWT that is traded for an installation token. */
final class AppJwtSigner {

  // Backdated so a GitHub clock slightly behind ours does not see a token from the future.
  static final Duration BACKDATE = Duration.ofSeconds(60);
  // GitHub rejects an exp more than 10 minutes after iat; 9 leaves room for clock drift.
  static final Duration LIFETIME = Duration.ofMinutes(9);

  private static final Base64.Encoder BASE64URL = Base64.getUrlEncoder().withoutPadding();
  private static final String HEADER = encode("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");

  private final GitHubAppCredentials credentials;
  private final Clock clock;

  AppJwtSigner(GitHubAppCredentials credentials, Clock clock) {
    this.credentials = credentials;
    this.clock = clock;
  }

  String sign() {
    long issuedAt = clock.instant().getEpochSecond() - BACKDATE.toSeconds();
    long expiresAt = issuedAt + LIFETIME.toSeconds();
    String claims =
        "{\"iat\":%d,\"exp\":%d,\"iss\":\"%d\"}".formatted(issuedAt, expiresAt, credentials.appId());
    String signingInput = HEADER + "." + encode(claims);
    return signingInput + "." + BASE64URL.encodeToString(rs256(signingInput));
  }

  private byte[] rs256(String signingInput) {
    try {
      Signature rsa = Signature.getInstance("SHA256withRSA");
      rsa.initSign(credentials.privateKey());
      rsa.update(signingInput.getBytes(StandardCharsets.US_ASCII));
      return rsa.sign();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("cannot sign the GitHub App JWT", e);
    }
  }

  private static String encode(String json) {
    return BASE64URL.encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }
}
