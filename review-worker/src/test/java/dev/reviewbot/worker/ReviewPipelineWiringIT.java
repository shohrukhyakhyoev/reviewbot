package dev.reviewbot.worker;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import software.amazon.awssdk.services.kms.KmsClient;

import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.crypto.AwsKmsKeyProvider;
import dev.reviewbot.shared.crypto.EncryptedApiKey;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.envelope.EventType;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.headers.HeaderCodec;
import dev.reviewbot.shared.keys.RedisKeys;
import dev.reviewbot.shared.marker.MarkerCodec;
import dev.reviewbot.shared.pipeline.HandledOutcome;
import dev.reviewbot.shared.pipeline.ReviewResult;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.worker.engine.CoalescePlan.Job;
import dev.reviewbot.worker.engine.JobExecutor;
import dev.reviewbot.worker.support.TestPem;

/**
 * The pipeline exactly as PipelineConfig wires it runs one event to a posted review with a valid
 * marker: real Postgres and Redis; GitHub, Anthropic and KMS on WireMock.
 */
@SpringBootTest(properties = "reviewbot.worker.engine-autostart=false")
class ReviewPipelineWiringIT {

  private static final long INSTALLATION = 42L;
  private static final String HEAD = "abc123";
  private static final String PULL = "/repos/acme/shop/pulls/7";
  private static final String MARKER_SECRET = "0123456789abcdef0123456789abcdef";
  private static final byte[] DATA_KEY = new byte[32];
  private static final byte[] WRAPPED_KEY = "wrapped-data-key".getBytes(StandardCharsets.US_ASCII);
  private static final String PEM = TestPem.generate();
  private static final ObjectMapper JSON = new ObjectMapper();

  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
  static final GenericContainer<?> REDIS =
      new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
  static final WireMockServer GITHUB = new WireMockServer(wireMockConfig().dynamicPort());
  static final WireMockServer ANTHROPIC = new WireMockServer(wireMockConfig().dynamicPort());
  static final WireMockServer KMS = new WireMockServer(wireMockConfig().dynamicPort());

  static {
    POSTGRES.start();
    REDIS.start();
    Flyway.configure()
        .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
        .locations("filesystem:" + Path.of("..", "infra", "db", "migration").toAbsolutePath())
        .load()
        .migrate();
    GITHUB.start();
    ANTHROPIC.start();
    KMS.start();
    // The AWS SDK's default chain reads these; the stub ignores the signature.
    System.setProperty("aws.accessKeyId", "test");
    System.setProperty("aws.secretAccessKey", "test");
    stubGitHub();
    stubAnthropic();
    stubKms();
  }

  @DynamicPropertySource
  static void services(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
    registry.add(
        "reviewbot.worker.redis-url",
        () -> "redis://" + REDIS.getHost() + ":" + REDIS.getFirstMappedPort());
    registry.add("reviewbot.pipeline.github-app-id", () -> "123456");
    registry.add("reviewbot.pipeline.github-private-key", () -> PEM);
    registry.add("reviewbot.pipeline.github-base-url", GITHUB::baseUrl);
    registry.add("reviewbot.pipeline.bot-login", () -> "reviewbot[bot]");
    registry.add("reviewbot.pipeline.marker-secret", () -> MARKER_SECRET);
    registry.add("reviewbot.pipeline.anthropic-base-url", ANTHROPIC::baseUrl);
    registry.add("reviewbot.pipeline.kms-endpoint", KMS::baseUrl);
    registry.add("reviewbot.pipeline.kms-master-key-id", () -> "alias/reviewbot-test");
  }

  @Autowired private JobExecutor jobs;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private RedissonClient redisson;
  @Autowired private MarkerCodec markers;
  @Autowired private KmsClient kms;

  @Test
  void oneEventRunsThroughTheWiredPipelineToAPostedMarkedReview() throws Exception {
    storeApiKey();

    ReviewResult result = jobs.execute(job());

    assertThat(result).isEqualTo(new HandledOutcome(Outcome.SUCCESS));
    var live = new ReviewKey(INSTALLATION, "acme/shop", 7, HEAD, 1);
    GITHUB.verify(1, postRequestedFor(urlEqualTo(PULL + "/reviews")));
    String request = GITHUB.findAll(postRequestedFor(urlEqualTo(PULL + "/reviews"))).getFirst().getBodyAsString();
    String body = JSON.readTree(request).get("body").asText();
    assertThat(body).contains("A.java");
    assertThat(markers.verify(body)).contains(live);
    Map<String, Object> row =
        jdbc.queryForMap(
            "SELECT status, github_review_id FROM reviews WHERE installation_id = ? AND head_sha = ?",
            INSTALLATION,
            HEAD);
    assertThat(row).containsEntry("status", "SUCCEEDED").containsEntry("github_review_id", 9001L);
    assertThat(
            redisson
                .getBucket(RedisKeys.dedup(live.prKey(), HEAD, 1), StringCodec.INSTANCE)
                .isExists())
        .isTrue();
  }

  private void storeApiKey() {
    EncryptedApiKey key =
        new KeyCryptoService(new AwsKmsKeyProvider(kms, "alias/reviewbot-test"))
            .encrypt(INSTALLATION, "sk-ant-test", 1);
    jdbc.update(
        """
        INSERT INTO installations (installation_id, api_key_encrypted_dek, api_key_nonce,
                                   api_key_ciphertext, api_key_version)
        VALUES (?, ?, ?, ?, ?)
        """,
        INSTALLATION,
        key.encryptedDek(),
        key.nonce(),
        key.ciphertext(),
        key.keyVersion());
  }

  private static Job job() {
    var event =
        new ReviewRequestedEnvelope(
            1, "event-1", "delivery-1", EventType.REVIEW_REQUESTED, Instant.now(), INSTALLATION,
            "acme/shop", 7, HEAD, false, false, "alice", "COLLABORATOR");
    var headers = new RecordHeaders();
    headers.add(
        HeaderCodec.FIRST_RECEIVED_AT.name(), HeaderCodec.FIRST_RECEIVED_AT.encode(Instant.now()));
    var record =
        new ConsumerRecord<>(
            Topics.REVIEW_REQUESTED, 0, 1L, Instant.now().toEpochMilli(), TimestampType.CREATE_TIME,
            -1, -1, "42:acme/shop:7", new byte[0], headers, Optional.<Integer>empty());
    return new Job(record, event);
  }

  private static void stubGitHub() {
    GITHUB.stubFor(get(urlEqualTo("/app")).willReturn(json(200, "{\"slug\":\"reviewbot\"}")));
    GITHUB.stubFor(
        post(urlEqualTo("/app/installations/42/access_tokens"))
            .willReturn(
                json(
                    201,
                    "{\"token\":\"ghs_test\",\"expires_at\":\""
                        + Instant.now().plusSeconds(3600)
                        + "\"}")));
    GITHUB.stubFor(
        get(urlEqualTo(PULL))
            .willReturn(
                json(
                    200,
                    """
                    {"number":7,"state":"open","merged":false,"draft":false,
                     "head":{"sha":"abc123","ref":"feature"},"base":{"sha":"base000","ref":"main"},
                     "updated_at":"2026-12-16T09:30:00Z","user":{"login":"alice"},
                     "author_association":"COLLABORATOR"}
                    """)));
    GITHUB.stubFor(
        get(urlEqualTo("/repos/acme/shop/collaborators/alice/permission"))
            .willReturn(json(200, "{\"permission\":\"write\"}")));
    GITHUB.stubFor(
        get(urlPathEqualTo("/repos/acme/shop/compare/base000...abc123"))
            .willReturn(
                json(
                    200,
                    "{\"status\":\"ahead\",\"commits\":[],\"files\":[{\"filename\":\"A.java\","
                        + "\"status\":\"modified\",\"changes\":2,\"patch\":\"@@ -1 +1 @@\"}]}")));
    GITHUB.stubFor(post(urlEqualTo(PULL + "/reviews")).willReturn(json(200, "{\"id\":9001}")));
  }

  private static void stubAnthropic() {
    String findings =
        "{\"findings\":[{\"file\":\"A.java\",\"summary\":\"npe\",\"severity\":\"MAJOR\","
            + "\"detail\":\"x may be null\"}]}";
    try {
      String body =
          JSON.writeValueAsString(
              Map.of(
                  "id", "msg_1",
                  "type", "message",
                  "role", "assistant",
                  "model", "claude-sonnet-4-6",
                  "content", List.of(Map.of("type", "text", "text", findings)),
                  "stop_reason", "end_turn",
                  "usage", Map.of("input_tokens", 1, "output_tokens", 1)));
      ANTHROPIC.stubFor(post(urlPathEqualTo("/v1/messages")).willReturn(json(200, body)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static void stubKms() {
    String dataKey = Base64.getEncoder().encodeToString(DATA_KEY);
    String wrapped = Base64.getEncoder().encodeToString(WRAPPED_KEY);
    KMS.stubFor(
        post(urlPathEqualTo("/"))
            .withHeader("X-Amz-Target", equalTo("TrentService.GenerateDataKey"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(
                        "{\"Plaintext\":\"" + dataKey + "\",\"CiphertextBlob\":\"" + wrapped + "\"}")));
    KMS.stubFor(
        post(urlPathEqualTo("/"))
            .withHeader("X-Amz-Target", equalTo("TrentService.Decrypt"))
            .willReturn(aResponse().withStatus(200).withBody("{\"Plaintext\":\"" + dataKey + "\"}")));
  }

  private static ResponseDefinitionBuilder json(int status, String body) {
    return aResponse()
        .withStatus(status)
        .withHeader("Content-Type", "application/json")
        .withBody(body);
  }
}
