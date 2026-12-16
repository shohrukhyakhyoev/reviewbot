package dev.reviewbot.worker.review;

import java.time.Instant;
import java.util.Objects;

import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;

import dev.reviewbot.shared.config.RepoConfigSource;
import dev.reviewbot.shared.envelope.ReviewRequestedEnvelope;
import dev.reviewbot.shared.headers.HeaderCodec;
import dev.reviewbot.shared.keys.PrKey;
import dev.reviewbot.shared.pipeline.AttemptContext;
import dev.reviewbot.shared.pipeline.RetryCounters;
import dev.reviewbot.shared.pipeline.ReviewPipeline;
import dev.reviewbot.shared.pipeline.ReviewResult;
import dev.reviewbot.worker.engine.CoalescePlan.Job;
import dev.reviewbot.worker.engine.JobExecutor;

/** The engine's job: one coalesced event through {@code processReview} with its header context. */
public final class ReviewJobExecutor implements JobExecutor {

  private final ReviewPipeline pipeline;
  private final RepoConfigSource repoConfigs;

  public ReviewJobExecutor(ReviewPipeline pipeline, RepoConfigSource repoConfigs) {
    this.pipeline = Objects.requireNonNull(pipeline, "pipeline");
    this.repoConfigs = Objects.requireNonNull(repoConfigs, "repoConfigs");
  }

  @Override
  public ReviewResult execute(Job job) {
    ReviewRequestedEnvelope event = job.envelope();
    Headers headers = job.record().headers();
    var ctx =
        new AttemptContext(
            firstReceivedAt(headers, job.record().timestamp()),
            RetryCounters.fromHeaders(name -> lastValue(headers, name)),
            repoConfigs.load(
                new PrKey(event.installationId(), event.repoFullName(), event.prNumber())));
    return pipeline.process(event, ctx);
  }

  // The gateway always stamps the header (§3.2); the broker timestamp only covers a record without
  // one, which can then at worst start its defer clock a little late.
  private static Instant firstReceivedAt(Headers headers, long recordTimestampMs) {
    byte[] value = lastValue(headers, HeaderCodec.FIRST_RECEIVED_AT.name());
    return value == null
        ? Instant.ofEpochMilli(recordTimestampMs)
        : HeaderCodec.FIRST_RECEIVED_AT.decode(value);
  }

  private static byte[] lastValue(Headers headers, String name) {
    Header header = headers.lastHeader(name);
    return header == null ? null : header.value();
  }
}
