package dev.reviewbot.shared.pipeline;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Test double for {@link OutcomeMetrics}; the review-worker reaches it through the test-jar. */
public final class RecordingOutcomeMetrics implements OutcomeMetrics {

  public final List<OutcomeLabel> outcomes = new CopyOnWriteArrayList<>();
  public final List<String> produceFailures = new CopyOnWriteArrayList<>();

  @Override
  public void outcome(OutcomeLabel label) {
    outcomes.add(label);
  }

  @Override
  public void handlerProduceFailure(String topic) {
    produceFailures.add(topic);
  }
}
