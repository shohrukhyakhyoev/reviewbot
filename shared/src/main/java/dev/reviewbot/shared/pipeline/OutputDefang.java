package dev.reviewbot.shared.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * S-3: model output can be steered by whoever wrote the diff, so before it is posted under the
 * bot's name every @mention, link and email in it is wrapped in a code span, where it neither
 * pings nor links. Code the model wrote (fences, inline spans) stays as written. Everything around
 * it that could make GitHub read the text differently than this class does (HTML, entities, link
 * syntax, stray backticks, lists, quotes, tables) is escaped, so no wrapper can be undone.
 */
final class OutputDefang {

  private static final Pattern FENCE = Pattern.compile(" {0,3}(`{3,}|~{3,})(.*)");
  // The tilde case: a fence line too odd to be one for every markdown parser is made one for none.
  private static final Pattern BLOCK_MARKER =
      Pattern.compile(" {0,3}(?:>|[-+*](?=[ \\t]|$)|[0-9]{1,9}[.)](?=[ \\t]|$)|~(?=~~))");
  // An @ right after a letter or digit pings nobody; after anything else (an emphasis "_", a
  // wrapped token) it may start a text run, which is where GitHub's mention filter looks.
  private static final Pattern INERT =
      Pattern.compile(
          "(?i:https?://|ftp://|mailto:|xmpp:|www\\.)[^\\s<>`]+"
              + "|[A-Za-z0-9._%+-]+@[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)+"
              + "|(?<![A-Za-z0-9])@[A-Za-z0-9][A-Za-z0-9-]*(?:/[A-Za-z0-9][A-Za-z0-9_.-]*)?");

  private OutputDefang() {}

  /** Text of many lines: fenced blocks kept and always closed, every other line as {@link #line}. */
  static String text(String text) {
    List<String> out = new ArrayList<>();
    Fence open = null;
    for (String line : text.split("\\R", -1)) {
      if (open != null) {
        out.add(line);
        if (open.isClosedBy(line)) {
          open = null;
        }
        continue;
      }
      Optional<Fence> opened = Fence.openedBy(line);
      out.add(opened.isPresent() ? line : withoutBlockMarker(line));
      open = opened.orElse(null);
    }
    if (open != null) {
      out.add(open.closingLine());
    }
    return String.join("\n", out);
  }

  /** Text for one line of the comment: line breaks become spaces, code spans stay. */
  static String line(String text) {
    String line = text.replaceAll("\\R", " ");
    StringBuilder out = new StringBuilder(line.length() + 16);
    int proseStart = 0;
    int i = 0;
    while (i < line.length()) {
      if (line.charAt(i) != '`') {
        i++;
        continue;
      }
      int run = backtickRun(line, i);
      int close = closingRun(line, i + run, run);
      if (close < 0) {
        i += run;
        continue;
      }
      appendApart(out, inert(line.substring(proseStart, i)));
      appendApart(out, line.substring(i, close + run));
      i = close + run;
      proseStart = i;
    }
    appendApart(out, inert(line.substring(proseStart)));
    return out.toString();
  }

  /** {@code content} as one inline code span, whatever backticks it holds. */
  static String codeSpan(String content) {
    String fence = "`".repeat(longestBacktickRun(content) + 1);
    boolean pad = content.startsWith("`") || content.endsWith("`");
    return pad ? fence + " " + content + " " + fence : fence + content + fence;
  }

  // A list item, quote or numbered item would be a container whose code GitHub sees elsewhere.
  private static String withoutBlockMarker(String line) {
    Matcher marker = BLOCK_MARKER.matcher(line);
    if (!marker.lookingAt()) {
      return line(line);
    }
    int last = marker.end() - 1;
    return line.substring(0, last) + "\\" + line.charAt(last) + line(line.substring(marker.end()));
  }

  private static String inert(String prose) {
    StringBuilder out = new StringBuilder(prose.length() + 16);
    Matcher token = INERT.matcher(prose);
    int from = 0;
    // The lookbehind cannot see past the region start: a wrapped token shields no @ after it.
    while (token.region(from, prose.length()).find()) {
      appendApart(out, escaped(prose.substring(from, token.start())));
      appendApart(out, codeSpan(token.group()));
      from = token.end();
    }
    appendApart(out, escaped(prose.substring(from)));
    return out.toString();
  }

  // Two code spans side by side would fuse into one backtick run that closes neither of them.
  private static void appendApart(StringBuilder out, String piece) {
    boolean touching =
        !piece.isEmpty()
            && piece.charAt(0) == '`'
            && !out.isEmpty()
            && out.charAt(out.length() - 1) == '`';
    out.append(touching ? " " : "").append(piece);
  }

  private static String escaped(String prose) {
    StringBuilder out = new StringBuilder(prose.length() + 8);
    for (int i = 0; i < prose.length(); i++) {
      char c = prose.charAt(i);
      switch (c) {
        case '<' -> out.append("&lt;");
        case '&' -> out.append("&amp;");
        case '\\', '`', '[', ']', '|' -> out.append('\\').append(c);
        default -> out.append(c);
      }
    }
    return out.toString();
  }

  private static int backtickRun(String line, int start) {
    int end = start;
    while (end < line.length() && line.charAt(end) == '`') {
      end++;
    }
    return end - start;
  }

  private static int closingRun(String line, int from, int length) {
    int i = from;
    while (i < line.length()) {
      if (line.charAt(i) != '`') {
        i++;
        continue;
      }
      int run = backtickRun(line, i);
      if (run == length) {
        return i;
      }
      i += run;
    }
    return -1;
  }

  private static int longestBacktickRun(String text) {
    int longest = 0;
    int i = 0;
    while (i < text.length()) {
      int run = backtickRun(text, i);
      longest = Math.max(longest, run);
      i += Math.max(run, 1);
    }
    return longest;
  }

  private record Fence(char mark, int length) {

    static Optional<Fence> openedBy(String line) {
      Matcher fence = FENCE.matcher(line);
      if (!fence.matches()) {
        return Optional.empty();
      }
      // Parsers disagree on an info string holding a fence character (CommonMark forbids only a
      // backtick after backticks; some also reject ~~~`), so such a line is never a fence here.
      String info = fence.group(2);
      if (info.indexOf('`') >= 0 || info.indexOf('~') >= 0) {
        return Optional.empty();
      }
      return Optional.of(new Fence(fence.group(1).charAt(0), fence.group(1).length()));
    }

    boolean isClosedBy(String line) {
      String run = Pattern.quote(String.valueOf(mark)) + "{" + length + ",}";
      return line.matches(" {0,3}" + run + "[ \\t]*");
    }

    String closingLine() {
      return String.valueOf(mark).repeat(length);
    }
  }
}
