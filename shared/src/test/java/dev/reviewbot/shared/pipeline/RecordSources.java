package dev.reviewbot.shared.pipeline;

import java.nio.charset.StandardCharsets;

import dev.reviewbot.shared.config.Topics;
import dev.reviewbot.shared.dlq.Origin;

/** Test fixture: a record source for tests that never produce a hop from it. */
public final class RecordSources {

  public static final RecordSource ANY =
      new RecordSource(
          "{}".getBytes(StandardCharsets.UTF_8), new Origin(Topics.REVIEW_REQUESTED, 0, 0), null);

  private RecordSources() {}
}
