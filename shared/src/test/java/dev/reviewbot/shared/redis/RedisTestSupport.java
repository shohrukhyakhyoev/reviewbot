package dev.reviewbot.shared.redis;

import java.io.IOException;
import java.net.BindException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.testcontainers.containers.GenericContainer;

import dev.reviewbot.shared.config.ReviewbotProperties;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.keys.RedisKeys;
import dev.reviewbot.shared.reviews.PostgresTestSupport;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/** One Redis 7 per test JVM (Ryuk stops it); clients are closed after each test. */
public abstract class RedisTestSupport extends PostgresTestSupport {

  protected static final ReviewbotProperties.Timeouts TIMEOUTS =
      new Binder(new MapConfigurationPropertySource(Map.of()))
          .bindOrCreate("reviewbot", ReviewbotProperties.class)
          .timeouts();

  protected static final ReviewKey KEY = new ReviewKey(42L, "octo/repo", 7, "abc123", 1);
  protected static final PrKey PR = KEY.prKey();

  protected static final GenericContainer<?> REDIS = newRedis();

  static {
    REDIS.start();
  }

  private final List<RedissonClient> clients = new ArrayList<>();

  @AfterEach
  void closeClients() {
    clients.forEach(RedissonClient::shutdown);
  }

  protected static GenericContainer<?> newRedis() {
    return new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
  }

  /** A paused container still accepts the TCP connection but never replies: the timeout case. */
  protected static GenericContainer<?> startPausedRedis() {
    GenericContainer<?> redis = newRedis();
    redis.start();
    pause(redis);
    return redis;
  }

  protected static void pause(GenericContainer<?> redis) {
    redis.getDockerClient().pauseContainerCmd(redis.getContainerId()).exec();
  }

  protected static void unpause(GenericContainer<?> redis) {
    redis.getDockerClient().unpauseContainerCmd(redis.getContainerId()).exec();
  }

  /** Built by the production factory, so the timeouts under test are the real ones. */
  protected RedissonClient clientFor(GenericContainer<?> redis) {
    return clientFor("redis://" + redis.getHost() + ":" + redis.getFirstMappedPort());
  }

  protected RedissonClient clientFor(String redisUrl) {
    RedissonClient client = RedissonClients.failFast(redisUrl, TIMEOUTS.redis());
    clients.add(client);
    return client;
  }

  protected DedupService dedupOn(GenericContainer<?> redis) {
    return new DedupService(clientFor(redis), new ReviewRepository(JDBC, STALE_PROCESSING));
  }

  protected ReviewLockService locksOn(GenericContainer<?> redis) {
    return new ReviewLockService(clientFor(redis), TIMEOUTS);
  }

  protected static Duration timed(Runnable action) {
    long start = System.nanoTime();
    action.run();
    return Duration.ofNanos(System.nanoTime() - start);
  }

  protected static ReviewKey round(int round) {
    return new ReviewKey(
        KEY.installationId(), KEY.repoFullName(), KEY.prNumber(), KEY.headSha(), round);
  }

  protected static RBucket<String> marker(RedissonClient redisson, ReviewKey key) {
    return redisson.getBucket(
        RedisKeys.dedup(key.prKey(), key.headSha(), key.round()), StringCodec.INSTANCE);
  }

  protected static String urlOfClosedPort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0)) {
      return "redis://localhost:" + socket.getLocalPort();
    }
  }

  // Below the ephemeral range: Windows reserves parts of that range for Hyper-V, and a container
  // cannot bind them.
  protected static int freePort() throws IOException {
    for (int port = ThreadLocalRandom.current().nextInt(20_000, 30_000); ; port++) {
      try (ServerSocket socket = new ServerSocket(port)) {
        return socket.getLocalPort();
      } catch (BindException e) {
        if (port >= 30_100) {
          throw e;
        }
      }
    }
  }

  /** Redis on a port that was refusing connections until now. */
  protected static GenericContainer<?> redisOnPort(int port) {
    return new FixedPortRedis(port);
  }

  private static final class FixedPortRedis extends GenericContainer<FixedPortRedis> {
    FixedPortRedis(int port) {
      super("redis:7-alpine");
      addFixedExposedPort(port, 6379);
    }
  }
}
