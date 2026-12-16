package dev.reviewbot.shared.pipeline;

import java.util.Locale;

import dev.reviewbot.shared.failure.Outcome;

/** §15's {@code outcome × class} labels; {@code none} where an outcome carries no class. */
public record OutcomeLabel(String outcome, String failureClass) {

  static final String NONE = "none";

  public static OutcomeLabel of(Outcome outcome) {
    return switch (outcome) {
      case Outcome.Success success -> new OutcomeLabel("SUCCESS", NONE);
      case Outcome.Skip skip ->
          new OutcomeLabel("SKIP", skip.classIfAny().map(c -> c.wire()).orElse(NONE));
      case Outcome.Defer defer -> new OutcomeLabel("DEFER", defer.failureClass().wire());
      case Outcome.Transient failed -> new OutcomeLabel("TRANSIENT", failed.failureClass().wire());
      case Outcome.Terminal failed -> new OutcomeLabel("TERMINAL", failed.failureClass().wire());
      case Outcome.BreakerParked parked ->
          new OutcomeLabel("BREAKER_PARKED", parked.dependency().name().toLowerCase(Locale.ROOT));
    };
  }

  /** SUCCESS and SKIP: §7.2's "nothing further"; every other outcome has actions to run. */
  public static boolean needsNoAction(Outcome outcome) {
    return outcome instanceof Outcome.Success || outcome instanceof Outcome.Skip;
  }
}
