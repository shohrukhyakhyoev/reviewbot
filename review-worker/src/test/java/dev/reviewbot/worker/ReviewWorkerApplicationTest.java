package dev.reviewbot.worker;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.moreThanOrExactly;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import dev.reviewbot.shared.pipeline.ReviewPipeline;
import dev.reviewbot.worker.engine.Engine;
import dev.reviewbot.worker.engine.JobExecutor;
import dev.reviewbot.worker.engine.OutcomeHandler;
import dev.reviewbot.worker.review.CompletionHandler;
import dev.reviewbot.worker.review.ReviewJobExecutor;
import dev.reviewbot.worker.support.TestPem;

/**
 * The context must load with no Kafka, Postgres or Redis running, so the engine is not started.
 * GitHub is stubbed: the bot-login check calls it at boot (O9).
 */
@SpringBootTest(properties = "reviewbot.worker.engine-autostart=false")
class ReviewWorkerApplicationTest {

  static final WireMockServer GITHUB = new WireMockServer(wireMockConfig().dynamicPort());
  static final String PEM = TestPem.generate();

  static {
    GITHUB.start();
    GITHUB.stubFor(
        get(urlEqualTo("/app"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"slug\":\"reviewbot\"}")));
  }

  @DynamicPropertySource
  static void pipeline(DynamicPropertyRegistry registry) {
    // Never contacted: the pool connects on first use, and the engine is not started.
    registry.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:1/none");
    registry.add("spring.datasource.username", () -> "none");
    registry.add("spring.datasource.password", () -> "none");
    registry.add("reviewbot.pipeline.github-app-id", () -> "123456");
    registry.add("reviewbot.pipeline.github-private-key", () -> PEM);
    registry.add("reviewbot.pipeline.github-base-url", GITHUB::baseUrl);
    registry.add("reviewbot.pipeline.bot-login", () -> "reviewbot[bot]");
    registry.add("reviewbot.pipeline.marker-secret", () -> "0123456789abcdef0123456789abcdef");
    registry.add("reviewbot.pipeline.kms-master-key-id", () -> "alias/reviewbot-test");
  }

  @Autowired private ApplicationContext context;

  @Test
  void contextLoads() {
    assertThat(context).isNotNull();
    assertThat(context.getEnvironment().getProperty("spring.application.name"))
        .isEqualTo("review-worker");
  }

  @Test
  void theEngineIsAssembledButLeftStoppedWhenAutostartIsOff() {
    assertThat(context.getBean(Engine.class)).isNotNull();
    assertThat(context.getBeansOfType(SmartLifecycle.class).get("engineLifecycle").isRunning())
        .isFalse();
  }

  @Test
  void theEngineRunsTheRealPipelineNotTheStubs() {
    assertThat(context.getBean(ReviewPipeline.class)).isNotNull();
    assertThat(context.getBean(JobExecutor.class)).isInstanceOf(ReviewJobExecutor.class);
    assertThat(context.getBean(OutcomeHandler.class)).isInstanceOf(CompletionHandler.class);
  }

  @Test
  void theBotLoginWasCheckedAgainstGitHubAtBoot() {
    GITHUB.verify(moreThanOrExactly(1), getRequestedFor(urlEqualTo("/app")));
  }

  @Test
  void aBotLoginThatIsNotOursFailsTheBoot() {
    Throwable thrown =
        catchThrowable(
            () ->
                new SpringApplicationBuilder(ReviewWorkerApplication.class)
                    .run(
                        "--reviewbot.worker.engine-autostart=false",
                        "--spring.datasource.url=jdbc:postgresql://localhost:1/none",
                        "--spring.datasource.username=none",
                        "--spring.datasource.password=none",
                        "--reviewbot.pipeline.github-app-id=123456",
                        "--reviewbot.pipeline.github-private-key=" + PEM,
                        "--reviewbot.pipeline.github-base-url=" + GITHUB.baseUrl(),
                        "--reviewbot.pipeline.bot-login=someone-else[bot]",
                        "--reviewbot.pipeline.marker-secret=0123456789abcdef0123456789abcdef",
                        "--reviewbot.pipeline.kms-master-key-id=alias/reviewbot-test")
                    .close());

    assertThat(thrown).hasRootCauseInstanceOf(IllegalStateException.class);
    assertThat(rootMessage(thrown)).contains("someone-else[bot]").contains("reviewbot[bot]");
  }

  private static String rootMessage(Throwable thrown) {
    Throwable root = thrown;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }
}
