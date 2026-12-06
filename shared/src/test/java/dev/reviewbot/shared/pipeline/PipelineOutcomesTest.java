package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.FailureClassifier;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.reviews.ClaimResult;

class PipelineOutcomesTest {

  @Test
  void aHeldLockAndALostRaceBothDeferAsLockHeld() {
    assertThat(PipelineOutcomes.lockHeld())
        .isInstanceOfSatisfying(
            Outcome.Defer.class, d -> assertThat(d.failureClass()).isEqualTo(FailureClass.LOCK_HELD));
    assertThat(PipelineOutcomes.raceLost())
        .isInstanceOfSatisfying(
            Outcome.Defer.class, d -> assertThat(d.failureClass()).isEqualTo(FailureClass.LOCK_HELD));
  }

  @Test
  void redisDownParksOnRedis() {
    assertThat(PipelineOutcomes.redisDown()).isEqualTo(new Outcome.BreakerParked(Dependency.REDIS));
  }

  @Test
  void exhaustedPoisonAndForceAreTerminal() {
    assertThat(PipelineOutcomes.exhaustedPoison())
        .isInstanceOfSatisfying(
            Outcome.Terminal.class,
            t -> assertThat(t.failureClass()).isEqualTo(FailureClass.EXHAUSTED_POISON));
    assertThat(PipelineOutcomes.forceRejected())
        .isInstanceOfSatisfying(
            Outcome.Terminal.class,
            t -> assertThat(t.failureClass()).isEqualTo(FailureClass.UNCLASSIFIED));
  }

  static Stream<Outcome> outcomesCarryingAnException() {
    return Stream.of(
        PipelineOutcomes.lockHeld(),
        PipelineOutcomes.raceLost(),
        PipelineOutcomes.exhaustedPoison(),
        PipelineOutcomes.forceRejected());
  }

  @ParameterizedTest
  @MethodSource("outcomesCarryingAnException")
  void eachOutcomesExceptionClassifiesBackToThatSameOutcome(Outcome outcome) {
    Throwable exception =
        switch (outcome) {
          case Outcome.Defer d -> d.exception();
          case Outcome.Terminal t -> t.exception();
          default -> throw new AssertionError(outcome);
        };

    assertThat(FailureClassifier.classify(exception)).isEqualTo(outcome);
  }

  @Test
  void aClaimCannotEndInSuccessOrNull() {
    assertThatThrownBy(() -> new ClaimDecision.Stop(new Outcome.Success()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ClaimDecision.Stop(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new ClaimDecision.Continue(null))
        .isInstanceOf(NullPointerException.class);
    ClaimResult.Claimed row = new ClaimResult.Claimed(42L, 6, 0, null, null);
    assertThatThrownBy(() -> new ClaimDecision.StopOnOwnRow(new Outcome.Success(), row))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ClaimDecision.StopOnOwnRow(PipelineOutcomes.exhaustedPoison(), null))
        .isInstanceOf(NullPointerException.class);
  }
}
