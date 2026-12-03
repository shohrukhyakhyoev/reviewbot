package dev.reviewbot.shared.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.reviewbot.shared.failure.FailureClass;
import dev.reviewbot.shared.failure.TerminalReviewException;
import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.review.Severity;

class FindingsParserTest {

  private static final String GOOD =
      "{\"file\":\"A.java\",\"summary\":\"npe\",\"severity\":\"MAJOR\",\"detail\":\"x is null\"}";
  private static final String BLANK_DETAIL =
      "{\"file\":\"A.java\",\"summary\":\"npe\",\"severity\":\"MAJOR\",\"detail\":\" \"}";
  private static final String UNKNOWN_SEVERITY =
      "{\"file\":\"A.java\",\"summary\":\"npe\",\"severity\":\"HIGH\",\"detail\":\"x is null\"}";

  private final FindingsParser parser = new FindingsParser();

  @Test
  void readsEveryField() {
    assertThat(parser.parse(answer("[" + GOOD + "]")).findings())
        .containsExactly(new Finding("A.java", "npe", Severity.MAJOR, "x is null"));
  }

  @Test
  void noFindingsIsAReview() {
    assertThat(parser.parse(answer("[]")).findings()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {BLANK_DETAIL, UNKNOWN_SEVERITY, "{}", "7", "null"})
  void anUnusableFindingIsDroppedAndTheOthersKept(String bad) {
    assertThat(parser.parse(answer("[" + bad + "," + GOOD + "]")).findings()).hasSize(1);
  }

  // Otherwise step 11 would post "no significant issues" about a PR the model did criticise.
  @Test
  void onlyUnusableFindingsIsNotAnAllClear() {
    assertLlmRequest(answer("[" + BLANK_DETAIL + "]"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"", "sure, here it is", "{\"findings\":[", "[]", "{}", "{\"findings\":{}}", "{} x"})
  void textThatIsNotAFindingsObjectIsAnLlmRequestFailure(String text) {
    assertLlmRequest(new Completion(text, "end_turn"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"max_tokens", "refusal", "model_context_window_exceeded", "none"})
  void anAnswerThatDidNotFinishIsAnLlmRequestFailure(String stopReason) {
    assertLlmRequest(new Completion("{\"findings\":[]}", stopReason));
  }

  @Test
  void theFailureDoesNotQuoteTheAnswer() {
    TerminalReviewException e = assertLlmRequest(new Completion("+secretDiffLine", "end_turn"));

    assertThat(e).hasMessageNotContaining("secretDiffLine").hasNoCause();
  }

  @Test
  void textThatCanHoldTheDiffIsNotPrinted() {
    assertThat(new Completion("+diff", "end_turn"))
        .hasToString("Completion[chars=5, stopReason=end_turn]");
    assertThat(new ReviewPrompt("sys", "+diff"))
        .hasToString("ReviewPrompt[systemChars=3, userChars=5]");
  }

  private TerminalReviewException assertLlmRequest(Completion completion) {
    TerminalReviewException e =
        catchThrowableOfType(() -> parser.parse(completion), TerminalReviewException.class);
    assertThat(e.failureClass()).isEqualTo(FailureClass.LLM_REQUEST);
    return e;
  }

  private static Completion answer(String findings) {
    return new Completion("{\"findings\":" + findings + "}", "end_turn");
  }
}
