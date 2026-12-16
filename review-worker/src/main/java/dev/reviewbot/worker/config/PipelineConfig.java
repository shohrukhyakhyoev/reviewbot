package dev.reviewbot.worker.config;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

import com.github.benmanes.caffeine.cache.Ticker;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.kms.KmsClient;

import dev.reviewbot.shared.anthropic.AnthropicMessagesClient;
import dev.reviewbot.shared.anthropic.AnthropicReviewGeneratorFactory;
import dev.reviewbot.shared.anthropic.ReviewPromptBuilder;
import dev.reviewbot.shared.config.RepoConfigSource;
import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.crypto.AwsKmsKeyProvider;
import dev.reviewbot.shared.crypto.KeyCryptoService;
import dev.reviewbot.shared.github.BotIdentity;
import dev.reviewbot.shared.github.GitHubAppCredentials;
import dev.reviewbot.shared.github.GitHubClient;
import dev.reviewbot.shared.github.LoggingGitHubMetrics;
import dev.reviewbot.shared.installations.InstallationRepository;
import dev.reviewbot.shared.kafka.KafkaHopProducer;
import dev.reviewbot.shared.kafka.ProducerSettings;
import dev.reviewbot.shared.marker.MarkerCodec;
import dev.reviewbot.shared.marker.MarkerSearch;
import dev.reviewbot.shared.pipeline.AuthorGate;
import dev.reviewbot.shared.pipeline.AuthorPermissionCache;
import dev.reviewbot.shared.pipeline.BlindPost;
import dev.reviewbot.shared.pipeline.ClaimStep;
import dev.reviewbot.shared.pipeline.FullPrDiffSource;
import dev.reviewbot.shared.pipeline.HopDecision;
import dev.reviewbot.shared.pipeline.LandingProducer;
import dev.reviewbot.shared.pipeline.LockedReview;
import dev.reviewbot.shared.pipeline.LoggingOutcomeMetrics;
import dev.reviewbot.shared.pipeline.OutcomeActions;
import dev.reviewbot.shared.pipeline.OutcomeMetrics;
import dev.reviewbot.shared.pipeline.RetryDlqActions;
import dev.reviewbot.shared.pipeline.ReviewBody;
import dev.reviewbot.shared.pipeline.ReviewFinalize;
import dev.reviewbot.shared.pipeline.ReviewGates;
import dev.reviewbot.shared.pipeline.ReviewGeneration;
import dev.reviewbot.shared.pipeline.ReviewPipeline;
import dev.reviewbot.shared.pipeline.UnhandledFiling;
import dev.reviewbot.shared.provider.CallDecorator;
import dev.reviewbot.shared.redis.DedupService;
import dev.reviewbot.shared.redis.ReviewLockService;
import dev.reviewbot.shared.reviews.ReviewRepository;
import dev.reviewbot.worker.engine.JobExecutor;
import dev.reviewbot.worker.engine.OutcomeHandler;
import dev.reviewbot.worker.review.CompletionHandler;
import dev.reviewbot.worker.review.ReviewJobExecutor;

/** Assembles {@code processReview} (§7.1) and the engine's job and outcome seams around it. */
@Configuration
@EnableConfigurationProperties(PipelineProperties.class)
class PipelineConfig {

  // Not in the spec (§17 row 37 says only "with backoff"): short enough to drain fast after a broker
  // blip, capped so a long outage does not hammer it.
  private static final Duration HOP_RETRY_FIRST_WAIT = Duration.ofMillis(200);
  private static final Duration HOP_RETRY_MAX_WAIT = Duration.ofSeconds(30);


  // §12 has no KMS row (E5-3 follow-up for E11); one decrypt is a small call, so the Postgres
  // budget is the closest bound we have.
  private static Duration kmsCallTimeout(ReviewbotProperties reviewbot) {
    return reviewbot.timeouts().postgres();
  }

  @Bean
  ReviewRepository reviewRepository(JdbcTemplate jdbc, ReviewbotProperties reviewbot) {
    return new ReviewRepository(jdbc, reviewbot.limits().staleProcessing());
  }

  @Bean
  InstallationRepository installationRepository(JdbcTemplate jdbc) {
    return new InstallationRepository(jdbc);
  }

  @Bean
  DedupService dedupService(RedissonClient redisson, ReviewRepository reviews) {
    return new DedupService(redisson, reviews);
  }

  @Bean
  ReviewLockService reviewLockService(RedissonClient redisson, ReviewbotProperties reviewbot) {
    return new ReviewLockService(redisson, reviewbot.timeouts());
  }

  @Bean(destroyMethod = "close")
  GitHubClient gitHubClient(PipelineProperties pipeline, ReviewbotProperties reviewbot) {
    return new GitHubClient(
        GitHubAppCredentials.fromPem(pipeline.githubAppId(), pipeline.githubPrivateKey()),
        pipeline.githubBaseUrl(),
        reviewbot.timeouts(),
        Clock.systemUTC(),
        CallDecorator.none(),
        new LoggingGitHubMetrics());
  }

  /** O9: a wrong login fails the boot here, never the marker filter on a live retry (E5-8). */
  @Bean
  BotIdentity botIdentity(PipelineProperties pipeline, GitHubClient github) {
    return BotIdentity.verified(pipeline.botLogin(), github);
  }

  @Bean
  MarkerCodec markerCodec(PipelineProperties pipeline) {
    return new MarkerCodec(pipeline.markerSecret().getBytes(StandardCharsets.UTF_8));
  }

  @Bean(destroyMethod = "close")
  KmsClient kmsClient(PipelineProperties pipeline, ReviewbotProperties reviewbot) {
    var builder =
        KmsClient.builder()
            .region(Region.of(pipeline.kmsRegion()))
            .httpClient(UrlConnectionHttpClient.create())
            .overrideConfiguration(c -> c.apiCallTimeout(kmsCallTimeout(reviewbot)));
    if (pipeline.hasKmsEndpoint()) {
      builder.endpointOverride(URI.create(pipeline.kmsEndpoint()));
    }
    return builder.build();
  }

  @Bean
  AnthropicReviewGeneratorFactory reviewGenerators(
      PipelineProperties pipeline,
      ReviewbotProperties reviewbot,
      InstallationRepository installations,
      KmsClient kms) {
    return new AnthropicReviewGeneratorFactory(
        installations,
        new KeyCryptoService(new AwsKmsKeyProvider(kms, pipeline.kmsMasterKeyId())),
        new ReviewPromptBuilder(),
        AnthropicMessagesClient.forReviews(
            pipeline.anthropicBaseUrl(), reviewbot.timeouts(), Clock.systemUTC()),
        CallDecorator.none(),
        reviewbot.limits());
  }

  @Bean
  ReviewGates reviewGates(
      DedupService dedup,
      ReviewRepository reviews,
      InstallationRepository installations,
      GitHubClient github,
      ReviewbotProperties reviewbot) {
    var limits = reviewbot.limits();
    var permissions =
        new AuthorPermissionCache(
            github::getCollaboratorPermission,
            limits.authorCacheTtl(),
            limits.authorCacheMaxEntries(),
            Ticker.systemTicker());
    return new ReviewGates(
        dedup,
        reviews,
        new AuthorGate(permissions),
        installations,
        github,
        limits.rateCapPerInstallation());
  }

  @Bean
  OutcomeMetrics outcomeMetrics() {
    return new LoggingOutcomeMetrics();
  }

  @Bean
  ReviewPipeline reviewPipeline(
      ReviewGates gates,
      ReviewLockService locks,
      ReviewRepository reviews,
      DedupService dedup,
      GitHubClient github,
      BotIdentity bot,
      MarkerCodec markers,
      AnthropicReviewGeneratorFactory generators,
      OutcomeActions actions) {
    var post =
        new BlindPost(
            new ReviewBody(markers),
            reviews,
            github,
            new MarkerSearch(github, markers, bot),
            new ReviewFinalize(reviews, dedup));
    var generation = new ReviewGeneration(generators, new FullPrDiffSource(github), post);
    var locked =
        new LockedReview(locks, new ClaimStep(reviews, dedup), generation, actions);
    return new ReviewPipeline(gates, locked);
  }

  @Bean
  JobExecutor jobExecutor(ReviewPipeline pipeline) {
    // E9-2 replaces the defaults with the repo's .reviewbot.yml.
    return new ReviewJobExecutor(pipeline, RepoConfigSource.defaults());
  }

  /** V-2: retries a hop's produce while holding the permit; the alert fires on every failure. */
  @Bean
  LandingProducer landingProducer(
      Producer<String, byte[]> hopProducer, ReviewbotProperties reviewbot, OutcomeMetrics metrics) {
    return new LandingProducer(
        new KafkaHopProducer(hopProducer, reviewbot.timeouts().gatewayProduce()),
        HOP_RETRY_FIRST_WAIT,
        HOP_RETRY_MAX_WAIT,
        Thread::sleep,
        metrics);
  }

  @Bean
  OutcomeActions outcomeActions(
      ReviewbotProperties reviewbot, LandingProducer landing, ReviewRepository reviews) {
    return new RetryDlqActions(
        new HopDecision(reviewbot.backoff()), landing, reviews, Clock.systemUTC());
  }

  @Bean
  OutcomeHandler outcomeHandler(
      OutcomeMetrics metrics, OutcomeActions actions, LandingProducer landing) {
    return new CompletionHandler(
        metrics, new UnhandledFiling(actions, landing, Clock.systemUTC()));
  }

  /**
   * §4.2 producer for the retry and DLQ hops (E5-9b). Same one-deadline rule as the gateway (ADR
   * 0001); destroyMethod "" because close() would wait without limit for unsent records.
   */
  @Bean(destroyMethod = "")
  Producer<String, byte[]> hopProducer(WorkerProperties worker, ReviewbotProperties reviewbot) {
    return new KafkaProducer<>(
        ProducerSettings.reliable(
            worker.kafkaBootstrapServers(), reviewbot.timeouts().gatewayProduce()));
  }

  @Bean
  DisposableBean hopProducerCloser(
      Producer<String, byte[]> hopProducer, ReviewbotProperties reviewbot) {
    return () -> hopProducer.close(reviewbot.timeouts().gatewayProduce());
  }
}
