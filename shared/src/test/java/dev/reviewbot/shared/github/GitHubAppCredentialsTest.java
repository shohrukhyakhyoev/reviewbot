package dev.reviewbot.shared.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GitHubAppCredentialsTest {

  @Test
  void readsTheKeyAsGitHubDownloadsIt() {
    GitHubAppCredentials credentials = GitHubAppCredentials.fromPem(123, TestKeys.PKCS1_PEM);

    assertThat(credentials.privateKey().getEncoded()).isEqualTo(TestKeys.PAIR.getPrivate().getEncoded());
  }

  @Test
  void readsAPkcs8Key() {
    GitHubAppCredentials credentials = GitHubAppCredentials.fromPem(123, TestKeys.PKCS8_PEM);

    assertThat(credentials.privateKey().getEncoded()).isEqualTo(TestKeys.PAIR.getPrivate().getEncoded());
  }

  @Test
  void readsAKeyPastedOnOneLineWithEscapedNewlines() {
    String oneLine = TestKeys.PKCS1_PEM.strip().replace("\r", "").replace("\n", "\\n");

    GitHubAppCredentials credentials = GitHubAppCredentials.fromPem(123, oneLine);

    assertThat(credentials.privateKey().getEncoded()).isEqualTo(TestKeys.PAIR.getPrivate().getEncoded());
  }

  @Test
  void ignoresTextAroundTheKeyBlock() {
    String exported = "Bag Attributes\n    localKeyID: 01 02 03\n" + TestKeys.PKCS1_PEM + "\n# rotated 2026-12\n";

    GitHubAppCredentials credentials = GitHubAppCredentials.fromPem(123, exported);

    assertThat(credentials.privateKey().getEncoded()).isEqualTo(TestKeys.PAIR.getPrivate().getEncoded());
  }

  @Test
  void theFormatIsTakenFromTheBlockThatIsRead() {
    String pkcs8ThenOldPkcs1 = TestKeys.PKCS8_PEM + "\n" + TestKeys.PKCS1_PEM;

    GitHubAppCredentials credentials = GitHubAppCredentials.fromPem(123, pkcs8ThenOldPkcs1);

    assertThat(credentials.privateKey().getEncoded()).isEqualTo(TestKeys.PAIR.getPrivate().getEncoded());
  }

  @Test
  void printsWithoutTheKey() {
    String printed = GitHubAppCredentials.fromPem(123, TestKeys.PKCS1_PEM).toString();

    assertThat(printed).isEqualTo("GitHubAppCredentials[appId=123, privateKey=***]");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   ", "just text", "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----"})
  void rejectsWhatIsNoRsaKey(String pem) {
    assertThatThrownBy(() -> GitHubAppCredentials.fromPem(123, pem))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsAMissingKey() {
    assertThatThrownBy(() -> GitHubAppCredentials.fromPem(123, null))
        .hasMessage("GitHub App private key is missing");
  }

  @Test
  void aDamagedKeyFailsWithoutQuotingIt() {
    String damaged = TestKeys.PKCS1_PEM.replace(TestKeys.PEM_FRAGMENT, TestKeys.PEM_FRAGMENT.substring(10));

    assertThatThrownBy(() -> GitHubAppCredentials.fromPem(123, damaged))
        .hasMessage("GitHub App private key cannot be read")
        .hasNoCause();
  }

  @Test
  void aBadAppIdIsReportedAsAnAppIdNotAsABadKey() {
    assertThatThrownBy(() -> GitHubAppCredentials.fromPem(0, TestKeys.PKCS1_PEM))
        .hasMessage("appId must be >= 1, got 0");
  }
}
