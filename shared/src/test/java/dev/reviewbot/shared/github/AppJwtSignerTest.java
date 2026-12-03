package dev.reviewbot.shared.github;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class AppJwtSignerTest {

  private static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");

  private final String jwt =
      new AppJwtSigner(GitHubAppCredentials.fromPem(123456, TestKeys.PKCS1_PEM), new MutableClock(NOW))
          .sign();
  private final String[] parts = jwt.split("\\.");

  @Test
  void headerNamesRs256() throws Exception {
    JsonNode header = decode(parts[0]);

    assertThat(header.get("alg").asText()).isEqualTo("RS256");
    assertThat(header.get("typ").asText()).isEqualTo("JWT");
  }

  @Test
  void claimsAreBackdatedAndLiveUnderTenMinutes() throws Exception {
    JsonNode claims = decode(parts[1]);

    assertThat(claims.get("iss").asText()).isEqualTo("123456");
    assertThat(claims.get("iat").asLong()).isEqualTo(NOW.getEpochSecond() - 60);
    assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isEqualTo(540);
    assertThat(claims.get("exp").asLong()).isLessThan(NOW.plusSeconds(600).getEpochSecond());
  }

  @Test
  void theSignatureVerifiesWithThePublicKeyOnly() throws Exception {
    assertThat(TestKeys.verifiesRs256(parts[0] + "." + parts[1], parts[2])).isTrue();
  }

  @Test
  void aClaimEditedToLiveLongerNoLongerVerifies() throws Exception {
    String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
    long exp = decode(parts[1]).get("exp").asLong();
    String longer = claims.replace(Long.toString(exp), Long.toString(exp + 365L * 24 * 3600));
    String forged =
        Base64.getUrlEncoder().withoutPadding().encodeToString(longer.getBytes(StandardCharsets.UTF_8));

    assertThat(TestKeys.verifiesRs256(parts[0] + "." + forged, parts[2])).isFalse();
  }

  private static JsonNode decode(String part) throws Exception {
    return new ObjectMapper().readTree(Base64.getUrlDecoder().decode(part));
  }
}
