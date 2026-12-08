package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Text;
import org.junit.jupiter.api.Test;

import dev.reviewbot.shared.marker.MarkerCodec;
import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.review.Severity;
import dev.reviewbot.shared.reviews.ReviewKey;

class ReviewBodyTest {

  private static final byte[] SECRET =
      "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
  private static final ReviewKey KEY =
      new ReviewKey(12345L, "acme/app", 17, "0123456789abcdef0123456789abcdef01234567", 2);
  private static final MarkerCodec MARKERS = new MarkerCodec(SECRET);
  private static final String MARKER = MARKERS.render(KEY);

  private final ReviewBody bodies = new ReviewBody(MARKERS);

  @Test
  void findingsAreGroupedPerFileMostSevereFirstWithTheMarkerLast() {
    List<Finding> modelOrder =
        List.of(
            new Finding("src/Cart.java", "Unused import", Severity.MINOR, "Remove `java.util.List`."),
            new Finding("src/Pay.java", "Card number logged", Severity.CRITICAL, "Never log PANs; ask @alice."),
            new Finding("src/Cart.java", "Total ignores discounts", Severity.MAJOR, "See https://evil.example/fix."));

    String body = bodies.render(KEY, new FilteredReview(modelOrder, true));

    assertThat(body)
        .isEqualTo(
            """
            **reviewbot** reviewed `0123456`: 3 findings.

            ### `src/Pay.java`

            **CRITICAL:** Card number logged

            Never log PANs; ask `@alice`.

            ### `src/Cart.java`

            **MAJOR:** Total ignores discounts

            See `https://evil.example/fix.`

            **MINOR:** Unused import

            Remove `java.util.List`.

            """
                + MARKER);
  }

  @Test
  void noFindingsStillSaysTheBotRan() {
    String body = bodies.render(KEY, new FilteredReview(List.of(), true));

    assertThat(body)
        .isEqualTo("**reviewbot** reviewed `0123456`: no significant issues.\n\n" + MARKER);
  }

  @Test
  void aPartialDiffIsSaidRightUnderTheHeaderAlsoWithNoFindings() {
    String body = bodies.render(KEY, new FilteredReview(List.of(), false));

    assertThat(body)
        .isEqualTo(
            "**reviewbot** reviewed `0123456`: no significant issues.\n\n"
                + ReviewBody.PARTIAL_NOTE
                + "\n\n"
                + MARKER);
  }

  @Test
  void oneFindingIsSingular() {
    String body =
        bodies.render(KEY, new FilteredReview(List.of(finding("a.java", Severity.NIT, "d")), true));

    assertThat(body).startsWith("**reviewbot** reviewed `0123456`: 1 finding.\n\n");
  }

  @Test
  void theMarkerIsAHiddenBlockAndTheOnlyHtml() {
    String body =
        bodies.render(
            KEY,
            new FilteredReview(
                List.of(finding("a.java", Severity.MAJOR, "```\nunclosed fence @alice")), false));

    assertThat(MarkdownProbe.exposures(body)).containsExactly("HTML block " + MARKER);
    assertThat(MarkdownProbe.lastBlock(body))
        .isInstanceOfSatisfying(HtmlBlock.class, html -> assertThat(html.getLiteral()).isEqualTo(MARKER));
    assertThat(visibleText(body)).doesNotContain("reviewbot:v1").doesNotContain("sig=");
  }

  @Test
  void everyModelFieldIsDefangedTheFileNameToo() {
    Finding hostile =
        new Finding("src/`x`/@a.ts", "ping @alice", Severity.MAJOR, "[click](https://evil.example)");

    String body = bodies.render(KEY, new FilteredReview(List.of(hostile), true));

    assertThat(body).contains("### ``src/`x`/@a.ts``", "**MAJOR:** ping `@alice`");
    assertThat(MarkdownProbe.exposures(body)).containsExactly("HTML block " + MARKER);
  }

  @Test
  void aLineBreakInAFileNameCannotBreakTheHeading() {
    String body =
        bodies.render(
            KEY, new FilteredReview(List.of(finding("a.java\n# injected", Severity.NIT, "d")), true));

    assertThat(body).contains("### `a.java # injected`");
  }

  @Test
  void aTooLongBodyDropsTheLeastSevereFindingsAndKeepsTheMarker() {
    List<Finding> findings = new ArrayList<>();
    for (int i = 0; i < 290; i++) {
      findings.add(finding("f" + (i % 7) + ".java", Severity.NIT, "x".repeat(1_000)));
    }
    for (int i = 0; i < 10; i++) {
      findings.add(finding("crit" + i + ".java", Severity.CRITICAL, "y".repeat(1_000)));
    }

    String body = bodies.render(KEY, new FilteredReview(findings, true));

    assertThat(body.length()).isLessThanOrEqualTo(ReviewBody.MAX_CHARS);
    assertThat(body).endsWith("\n\n" + MARKER).startsWith("**reviewbot** reviewed `0123456`: 300 findings.");
    assertThat(count(body, "**CRITICAL:**")).isEqualTo(10);
    int shown = count(body, "**CRITICAL:**") + count(body, "**NIT:**");
    assertThat(body).contains("_" + (300 - shown) + " more not shown: the comment would exceed GitHub's size limit._");
    assertThat(MarkdownProbe.lastBlock(body)).isInstanceOf(HtmlBlock.class);
  }

  @Test
  void aHugeDetailIsCutWithAnEllipsis() {
    String body =
        bodies.render(
            KEY, new FilteredReview(List.of(finding("a.java", Severity.MAJOR, "z".repeat(10_000))), true));

    assertThat(body).contains("z".repeat(ReviewBody.MAX_DETAIL_CHARS) + "…").doesNotContain("z".repeat(ReviewBody.MAX_DETAIL_CHARS + 1));
  }

  @Test
  void aCutNeverSplitsACharacterInTwo() {
    String detail = "a".repeat(ReviewBody.MAX_DETAIL_CHARS - 1) + "😀" + "tail";

    String body = bodies.render(KEY, new FilteredReview(List.of(finding("a.java", Severity.MAJOR, detail)), true));

    assertThat(body).contains("a".repeat(ReviewBody.MAX_DETAIL_CHARS - 1) + "…");
    assertThat(StandardCharsets.UTF_8.newEncoder().canEncode(body)).isTrue();
  }

  private static Finding finding(String file, Severity severity, String detail) {
    return new Finding(file, "summary", severity, detail);
  }

  private static int count(String text, String part) {
    return (int) Pattern.compile(Pattern.quote(part)).matcher(text).results().count();
  }

  private static String visibleText(String markdown) {
    StringBuilder seen = new StringBuilder();
    MarkdownProbe.parse(markdown)
        .accept(
            new AbstractVisitor() {
              @Override
              public void visit(Text text) {
                seen.append(text.getLiteral());
              }

              @Override
              public void visit(Code code) {
                seen.append(code.getLiteral());
              }

              @Override
              public void visit(FencedCodeBlock block) {
                seen.append(block.getLiteral());
              }

              @Override
              public void visit(IndentedCodeBlock block) {
                seen.append(block.getLiteral());
              }
            });
    return seen.toString();
  }
}
