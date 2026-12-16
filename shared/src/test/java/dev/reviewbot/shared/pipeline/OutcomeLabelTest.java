package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import dev.reviewbot.shared.failure.DeferReviewException;
import dev.reviewbot.shared.failure.Dependency;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.Outcome;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.failure.TransientReviewException;

class OutcomeLabelTest {

  static Stream<Arguments> everyOutcome() {
    return Stream.of(
        Arguments.of(Outcome.SUCCESS, "SUCCESS", "none", true),
        Arguments.of(Outcome.Skip.NO_CLASS, "SKIP", "none", true),
        Arguments.of(new Outcome.Skip(FailureClass.PR_CLOSED), "SKIP", "PR_CLOSED", true),
        Arguments.of(
            new Outcome.Defer(
                FailureClass.RATE_LIMIT,
                null,
                new DeferReviewException(FailureClass.RATE_LIMIT, "cap", null, null)),
            "DEFER",
            "RATE_LIMIT",
            false),
        Arguments.of(
            new Outcome.Transient(
                FailureClass.GITHUB_UNAVAILABLE,
                new TransientReviewException(FailureClass.GITHUB_UNAVAILABLE, "503")),
            "TRANSIENT",
            "GITHUB_UNAVAILABLE",
            false),
        Arguments.of(
            new Outcome.Terminal(
                FailureClass.PR_NOT_FOUND,
                new TerminalReviewException(FailureClass.PR_NOT_FOUND, "404")),
            "TERMINAL",
            "PR_NOT_FOUND",
            false),
        Arguments.of(new Outcome.BreakerParked(Dependency.POSTGRES), "BREAKER_PARKED", "postgres", false));
  }

  @ParameterizedTest
  @MethodSource("everyOutcome")
  void labelsEveryOutcomeAndKnowsWhichNeedNoAction(
      Outcome outcome, String name, String failureClass, boolean needsNoAction) {
    assertThat(OutcomeLabel.of(outcome)).isEqualTo(new OutcomeLabel(name, failureClass));
    assertThat(OutcomeLabel.needsNoAction(outcome)).isEqualTo(needsNoAction);
  }
}
