package dev.reviewbot.shared.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;

import org.commonmark.node.HtmlBlock;
import org.commonmark.node.Node;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class OutputDefangTest {

  private static final String MARKER = "<!-- reviewbot:v1 test -->";

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiterString = " => ",
      quoteCharacter = '"',
      value = {
        "ping a user => ask @alice to look => ask `@alice` to look",
        "ping a team => cc @acme/security now => cc `@acme/security` now",
        "bare https link => see https://evil.example/login => see `https://evil.example/login`",
        "bare www link => visit www.evil.example today => visit `www.evil.example` today",
        "email link => mail bob@evil.example => mail `bob@evil.example`",
        "mixed => @alice: https://x.example/a, ok => `@alice`: `https://x.example/a,` ok",
        "mention after paren => (@alice) => (`@alice`)",
        "mention in emphasis => _@alice_ => _`@alice`_",
        "mention right after an email => bob@evil.example@alice => `bob@evil.example` `@alice`",
        "mention right after code => ``x``@alice => ``x`` `@alice`",
        "not a mention => user@host has no dot => user@host has no dot",
        "inline code kept => call `@Override foo()` here => call `@Override foo()` here",
        "html escaped => <a href=x>click</a> => &lt;a href=x>click&lt;/a>",
        "link syntax escaped => [click](javascript:alert) => \\[click\\](javascript:alert)",
        "entity escaped => &#64;alice => &amp;#64;alice",
        "stray backtick => a ` b @alice => a \\` b `@alice`",
        "escaped mention => \\@alice => \\\\`@alice`",
        "table pipe => a | b => a \\| b",
      })
  void aLineKeepsCodeAndMakesEverythingElseInert(String name, String llm, String expected) {
    assertThat(OutputDefang.line(llm)).isEqualTo(expected);
    assertThat(MarkdownProbe.exposures(OutputDefang.line(llm))).isEmpty();
  }

  @Test
  void aLineBreakInALineBecomesASpace() {
    assertThat(OutputDefang.line("first\nsecond\r\nthird")).isEqualTo("first second third");
  }

  @Test
  void fencedCodeStaysExactlyAsWritten() {
    String llm =
        """
        Use this instead:
        ```java
        @Override
        public String toString() { return "<a href=\\"https://x.example\\">" + user@host; }
        ```
        ~~~
        @alice | [x](y)
        ~~~
        Thanks @alice""";

    assertThat(OutputDefang.text(llm))
        .isEqualTo(
            """
            Use this instead:
            ```java
            @Override
            public String toString() { return "<a href=\\"https://x.example\\">" + user@host; }
            ```
            ~~~
            @alice | [x](y)
            ~~~
            Thanks `@alice`""");
  }

  @Test
  void anUnclosedFenceIsClosedSoItCannotSwallowWhatFollows() {
    String defanged = OutputDefang.text("````\nstill code");

    assertThat(defanged).isEqualTo("````\nstill code\n````");
    assertThat(MarkdownProbe.lastBlock(defanged + "\n\n" + MARKER)).isInstanceOf(HtmlBlock.class);
  }

  @Test
  void aShorterFenceInsideALongerOneDoesNotCloseIt() {
    String llm = "````\n```\n@alice\n````\n@bob";

    assertThat(OutputDefang.text(llm)).isEqualTo("````\n```\n@alice\n````\n`@bob`");
  }

  @Test
  void aBacktickInTheInfoStringMeansNoFence() {
    assertThat(OutputDefang.text("```a`b @alice")).isEqualTo("\\`\\`\\`a\\`b `@alice`");
  }

  // GitHub's parser opens a fence on these lines and commonmark-java does not; whichever is right,
  // a line that is a fence for one parser only must become a fence for none.
  @ParameterizedTest
  @CsvSource(
      delimiterString = " => ",
      value = {
        "````~~~@alice => \\`\\`\\`\\`~~~`@alice`",
        "~~~`x @alice => \\~~~\\`x `@alice`",
        "~~~ a~b => \\~~~ a~b",
      })
  void aFenceLineWithMixedFenceCharactersIsAFenceForNoParser(String llm, String expected) {
    String defanged = OutputDefang.text(llm + "\n@bob");

    assertThat(defanged).isEqualTo(expected + "\n`@bob`");
    assertThat(MarkdownProbe.exposures(defanged)).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "bullet       | - @alice      | \\- `@alice`",
        "plus bullet  | + x           | \\+ x",
        "star bullet  | * x           | \\* x",
        "numbered     | 12. x         | 12\\. x",
        "paren number | 3) x          | 3\\) x",
        "quote        | >quoted       | \\>quoted",
        "indented     | '  - x'       | '  \\- x'",
        "dash in text | a - b         | a - b",
        "rule         | ---           | ---",
      })
  void aContainerMarkerAtTheStartOfALineIsEscaped(String name, String llm, String expected) {
    assertThat(OutputDefang.text(llm)).isEqualTo(expected);
  }

  // A fence inside a list item ends where the item ends, not at its closing line: a mention
  // after the item would be prose to GitHub while a fence-only reader still thinks it is code.
  @Test
  void aFenceInsideAListItemCannotHideAMention() {
    String llm = "- item\n  ```\n@alice\n```";

    assertThat(MarkdownProbe.exposures(OutputDefang.text(llm))).isEmpty();
  }

  @Test
  void aTableCannotSplitACodeSpanApart() {
    String llm = "| `a | @alice` |\n|---|---|";

    assertThat(MarkdownProbe.exposures(OutputDefang.text(llm))).isEmpty();
  }

  @Test
  void aCodeSpanIsFencedLongerThanAnyBacktickRunInside() {
    assertThat(OutputDefang.codeSpan("src/Pay.java")).isEqualTo("`src/Pay.java`");
    assertThat(OutputDefang.codeSpan("a``b")).isEqualTo("```a``b```");
    assertThat(OutputDefang.codeSpan("`edge`")).isEqualTo("`` `edge` ``");
  }

  static LongStream seeds() {
    return LongStream.range(0, 200);
  }

  // Random mixes of every markdown construct that can move text in or out of code: whatever the
  // model writes, the parsed result must hold no link, no HTML and no mention outside code, and
  // must leave the marker after it a hidden block.
  @ParameterizedTest(name = "seed {0}")
  @MethodSource("seeds")
  void noMixOfMarkdownExposesAnythingOrHidesTheMarker(long seed) {
    Random random = new Random(seed);
    for (int i = 0; i < 20; i++) {
      String llm = randomMarkdown(random);
      String defanged = OutputDefang.text(llm);

      assertThat(MarkdownProbe.exposures(defanged))
          .as("seed %d, case %d, input %s", seed, i, quoted(llm))
          .isEmpty();
      Node last = MarkdownProbe.lastBlock(defanged + "\n\n" + MARKER);
      assertThat(last)
          .as("seed %d, case %d, input %s", seed, i, quoted(llm))
          .isInstanceOfSatisfying(
              HtmlBlock.class, html -> assertThat(html.getLiteral()).startsWith(MARKER));
      assertThat(MarkdownProbe.exposures("**MAJOR:** " + OutputDefang.line(llm)))
          .as("one line, seed %d, case %d, input %s", seed, i, quoted(llm))
          .isEmpty();
    }
  }

  private static final List<String> FRAGMENTS =
      List.of(
          "@alice", "@acme/team", "bob@evil.example", "https://evil.example/p", "www.evil.example",
          "mailto:x@y.example", "`", "``", "```", "````", "~~~", "\n", "\n\n", " ", "  ", "    ",
          "\t", "- ", "* ", "+ ", "1. ", "2) ", "> ", ">", "|", "|---|", "[", "]", "(", ")", "![",
          "](", "<", ">", "<!--", "-->", "<a href=\"https://evil.example\">", "</a>",
          "<https://evil.example>", "[x]: https://evil.example", "[x](https://evil.example)", "!",
          "\\", "&", "&#64;", "&commat;", "#", "_", "*", "text", "java", "a", "1");

  private static String randomMarkdown(Random random) {
    StringBuilder text = new StringBuilder();
    int fragments = 1 + random.nextInt(30);
    for (int i = 0; i < fragments; i++) {
      text.append(FRAGMENTS.get(random.nextInt(FRAGMENTS.size())));
    }
    return text.toString();
  }

  private static String quoted(String text) {
    return '"' + text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t") + '"';
  }
}
