package dev.reviewbot.shared.pipeline;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Test double for {@link OutcomeMetrics}; the review-worker reaches it through the test-jar. */
public final class RecordingOutcomeMetrics implements OutcomeMetrics {

  public final List<OutcomeLabel> outcomes = new CopyOnWriteArrayList<>();
  public final List<OutcomeLabel> unimplemented = new CopyOnWriteArrayList<>();

  @Override
  public void outcome(OutcomeLabel label) {
    outcomes.add(label);
  }

  @Override
  public void handlerUnimplemented(OutcomeLabel label) {
    unimplemented.add(label);
  }
}
