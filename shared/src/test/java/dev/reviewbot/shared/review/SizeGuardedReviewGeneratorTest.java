package dev.reviewbot.shared.review;

import static dev.reviewbot.shared.review.SizeGuardedReviewGenerator.PER_FILE_ALLOWANCE_CHARS;
import static dev.reviewbot.shared.review.SizeGuardedReviewGenerator.PROMPT_ALLOWANCE_CHARS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.reviewbot.shared.config.LimitsFixtures;
import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.failure.TransientReviewException;
import dev.reviewbot.shared.keys.PrKey;

@ExtendWith(MockitoExtension.class)
class SizeGuardedReviewGeneratorTest {

  // 0.9 × 150 000 tokens × 4 chars per token.
  private static final int ON_THE_LINE = 540_000;

  private static final ModelRef SONNET = new ModelRef("claude-sonnet-4-6");
  private static final ModelRef HAIKU = new ModelRef("claude-haiku-4-5");
  private static final ReviewContext CONTEXT =
      new ReviewContext(new PrKey(42L, "acme/app", 7), null, "abc123", 1);
  private static final Review REVIEW =
      new Review(List.of(new Finding("src/Pay.java", "tax dropped", Severity.MAJOR, "add it back")));

  @Mock private ReviewGenerator delegate;

  @ParameterizedTest
  @ValueSource(ints = {ON_THE_LINE - 1, ON_THE_LINE})
  void aDiffUpToTheLineGoesThrough(int estimatedChars) {
    Diff diff = diffEstimatedAt(estimatedChars);
    when(delegate.generate(diff, CONTEXT, SONNET)).thenReturn(REVIEW);

    assertThat(guarded().generate(diff, CONTEXT, SONNET)).isSameAs(REVIEW);
  }

  // 540 001 and 540 003 chars both round down to exactly 135 000 tokens.
  @ParameterizedTest
  @ValueSource(ints = {ON_THE_LINE + 1, ON_THE_LINE + 3, 2_400_000})
  void aDiffOverTheLineIsRefusedBeforeTheDelegate(int estimatedChars) {
    TerminalReviewException e =
        catchThrowableOfType(
            () -> guarded().generate(diffEstimatedAt(estimatedChars), CONTEXT, SONNET),
            TerminalReviewException.class);

    assertThat(e.failureClass()).isEqualTo(FailureClass.DIFF_TOO_LARGE);
    verifyNoInteractions(delegate);
  }

  // GitHub sends no lines for generated or binary files, but their names still go into the prompt.
  @Test
  void filesWithoutLinesStillCountTheirNames() {
    DiffFile generated = new DiffFile("vendor/" + "a".repeat(143), "", "modified", true);
    Diff diff = new Diff(Collections.nCopies(3_000, generated));

    assertThatThrownBy(() -> guarded().generate(diff, CONTEXT, SONNET))
        .isInstanceOf(TerminalReviewException.class);
    verifyNoInteractions(delegate);
  }

  @Test
  void eachModelIsMeasuredAgainstItsOwnBudget() {
    SizeGuardedReviewGenerator guard =
        new SizeGuardedReviewGenerator(
            delegate, LimitsFixtures.withBudgets(150_000, Map.of(HAIKU.id(), 10_000)));
    Diff diff = diffEstimatedAt(40_000);
    when(delegate.generate(diff, CONTEXT, SONNET)).thenReturn(REVIEW);

    assertThat(guard.generate(diff, CONTEXT, SONNET)).isSameAs(REVIEW);
    assertThatThrownBy(() -> guard.generate(diff, CONTEXT, HAIKU))
        .isInstanceOf(TerminalReviewException.class);
  }

  @Test
  void theDelegatesFailurePassesThroughUnchanged() {
    Diff diff = diffEstimatedAt(10_000);
    TransientReviewException outage =
        new TransientReviewException(FailureClass.ANTHROPIC_UNAVAILABLE, "503");
    when(delegate.generate(diff, CONTEXT, SONNET)).thenThrow(outage);

    assertThatThrownBy(() -> guarded().generate(diff, CONTEXT, SONNET)).isSameAs(outage);
  }

  // The message reaches logs and the DLQ envelope: sizes only, never the customer's code.
  @Test
  void theRefusalSaysHowBigNotWhat() {
    TerminalReviewException e =
        catchThrowableOfType(
            () -> guarded().generate(diffEstimatedAt(ON_THE_LINE + 1), CONTEXT, SONNET),
            TerminalReviewException.class);

    assertThat(e.getMessage()).doesNotContain("src/Pay.java", "package-lock.json", "+++");
  }

  private SizeGuardedReviewGenerator guarded() {
    return new SizeGuardedReviewGenerator(delegate, LimitsFixtures.defaults());
  }

  /** A changed file and a file without lines, sized so the whole prompt estimate is {@code chars}. */
  private static Diff diffEstimatedAt(int chars) {
    DiffFile lockfile = new DiffFile("package-lock.json", "", "modified", true);
    int fixed =
        PROMPT_ALLOWANCE_CHARS + header("src/Pay.java", "modified") + header(lockfile.path(), lockfile.status());
    DiffFile pay = new DiffFile("src/Pay.java", "+".repeat(chars - fixed), "modified");
    return new Diff(List.of(pay, lockfile));
  }

  private static int header(String path, String status) {
    return path.length() + status.length() + PER_FILE_ALLOWANCE_CHARS;
  }
}
