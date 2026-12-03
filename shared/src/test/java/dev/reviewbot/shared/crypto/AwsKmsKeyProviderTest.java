package dev.reviewbot.shared.crypto;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.net.URI;
import java.time.Duration;
import java.util.Base64;

import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.retry.RetryMode;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.kms.KmsClient;

class AwsKmsKeyProviderTest {

  private static final byte[] PLAIN = new byte[32];
  private static final byte[] BLOB = {1, 2, 3};

  @RegisterExtension
  static final WireMockExtension KMS =
      WireMockExtension.newInstance()
          .options(WireMockConfiguration.wireMockConfig().dynamicPort())
          .build();

  private final AwsKmsKeyProvider provider = new AwsKmsKeyProvider(kmsClient(), "master-1");

  @Test
  void generatesAnAes256KeyUnderTheMasterKey() {
    answer(200, "{\"Plaintext\":\"" + b64(PLAIN) + "\",\"CiphertextBlob\":\"" + b64(BLOB) + "\"}");

    DataKey key = provider.generateDataKey();

    assertThat(key.plaintext()).isEqualTo(PLAIN);
    assertThat(key.encrypted()).isEqualTo(BLOB);
    KMS.verify(
        postRequestedFor(urlPathEqualTo("/"))
            .withHeader("X-Amz-Target", equalTo("TrentService.GenerateDataKey"))
            .withRequestBody(matchingJsonPath("$.KeyId", equalTo("master-1")))
            .withRequestBody(matchingJsonPath("$.KeySpec", equalTo("AES_256"))));
  }

  @Test
  void decryptsOnlyUnderTheMasterKey() {
    answer(200, "{\"Plaintext\":\"" + b64(PLAIN) + "\"}");

    assertThat(provider.decryptDataKey(BLOB)).isEqualTo(PLAIN);
    KMS.verify(
        postRequestedFor(urlPathEqualTo("/"))
            .withHeader("X-Amz-Target", equalTo("TrentService.Decrypt"))
            .withRequestBody(matchingJsonPath("$.KeyId", equalTo("master-1")))
            .withRequestBody(matchingJsonPath("$.CiphertextBlob", equalTo(b64(BLOB)))));
  }

  @ParameterizedTest
  @ValueSource(strings = {"InvalidCiphertextException", "IncorrectKeyException"})
  void aBlobKmsRefusesIsInvalid(String type) {
    answer(400, error(type));

    assertThatExceptionOfType(InvalidDataKeyException.class)
        .isThrownBy(() -> provider.decryptDataKey(BLOB));
  }

  // Throttling and our own permissions say nothing about the customer's key.
  @ParameterizedTest
  @CsvSource({
    "400, ThrottlingException",
    "400, AccessDeniedException",
    "400, DisabledException",
    "500, KMSInternalException",
    "503, DependencyTimeoutException"
  })
  void everythingElseMeansKmsGaveNoVerdict(int status, String type) {
    answer(status, error(type));

    assertThatExceptionOfType(KmsUnavailableException.class)
        .isThrownBy(() -> provider.decryptDataKey(BLOB));
    assertThatExceptionOfType(KmsUnavailableException.class)
        .isThrownBy(provider::generateDataKey);
  }

  @Test
  void aKmsThatDoesNotAnswerIsUnavailable() {
    KMS.stubFor(post(urlPathEqualTo("/")).willReturn(aResponse().withFixedDelay(5_000)));

    assertThatExceptionOfType(KmsUnavailableException.class)
        .isThrownBy(() -> provider.decryptDataKey(BLOB));
  }

  @Test
  void closingADataKeyWipesThePlainOne() {
    byte[] plain = {1, 2, 3};

    new DataKey(plain, BLOB).close();

    assertThat(plain).containsOnly(0);
  }

  private static KmsClient kmsClient() {
    return KmsClient.builder()
        .endpointOverride(URI.create(KMS.baseUrl()))
        .region(Region.EU_CENTRAL_1)
        .credentialsProvider(
            StaticCredentialsProvider.create(AwsBasicCredentials.create("id", "secret")))
        .httpClient(UrlConnectionHttpClient.create())
        .overrideConfiguration(
            c -> c.apiCallTimeout(Duration.ofSeconds(2)).retryStrategy(RetryMode.STANDARD))
        .build();
  }

  private static void answer(int status, String body) {
    KMS.stubFor(
        post(urlPathEqualTo("/")).willReturn(aResponse().withStatus(status).withBody(body)));
  }

  private static String error(String type) {
    return "{\"__type\":\"" + type + "\",\"message\":\"no\"}";
  }

  private static String b64(byte[] bytes) {
    return Base64.getEncoder().encodeToString(bytes);
  }
}
