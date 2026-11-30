package dev.reviewbot.shared.redis;

import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.codec.StringCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.DependencyUnavailableException;
import dev.reviewbot.shared.keys.RedisKeys;
import dev.reviewbot.shared.reviews.ReviewKey;
import dev.reviewbot.shared.reviews.ReviewRepository;

/** Semantic dedup (§7.1 steps 1 and 4): Redis answers fast, the {@code reviews} table truthfully. */
public class DedupService {

  public enum Verdict {
    ALREADY_REVIEWED,
    PROCEED
  }

  private static final Logger log = LoggerFactory.getLogger(DedupService.class);

  private static final String FLAG = "1";

  private final RedissonClient redisson;
  private final ReviewRepository reviews;

  public DedupService(RedissonClient redisson, ReviewRepository reviews) {
    this.redisson = redisson;
    this.reviews = reviews;
  }

  public Verdict check(ReviewKey key) {
    if (hasMarker(key)) {
      return Verdict.ALREADY_REVIEWED;
    }
    if (!isReviewedInDatabase(key)) {
      return Verdict.PROCEED;
    }
    markReviewed(key);
    return Verdict.ALREADY_REVIEWED;
  }

  /** Best-effort. Only for a SHA that was reviewed and posted, never a skipped one (P1-1). */
  public void markReviewed(ReviewKey key) {
    try {
      marker(key).set(FLAG, RedisKeys.DEDUP_TTL);
    } catch (RedisException e) {
      log.warn("dedup marker not written for {} ({})", key, e.getClass().getSimpleName());
    }
  }

  private boolean hasMarker(ReviewKey key) {
    try {
      return marker(key).isExists();
    } catch (RedisException e) {
      log.warn("dedup marker not read for {} ({})", key, e.getClass().getSimpleName());
      return false;
    }
  }

  private boolean isReviewedInDatabase(ReviewKey key) {
    try {
      return reviews.isReviewed(key);
    } catch (DataAccessException e) {
      throw new DependencyUnavailableException(Dependency.POSTGRES, e);
    }
  }

  private RBucket<String> marker(ReviewKey key) {
    return redisson.getBucket(
        RedisKeys.dedup(key.prKey(), key.headSha(), key.round()), StringCodec.INSTANCE);
  }
}
