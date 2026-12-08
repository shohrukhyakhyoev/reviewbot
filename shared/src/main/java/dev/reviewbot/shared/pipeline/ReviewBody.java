package dev.reviewbot.shared.pipeline;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import dev.reviewbot.shared.marker.MarkerCodec;
import dev.reviewbot.shared.review.Finding;
import dev.reviewbot.shared.reviews.ReviewKey;

/** §7.1 12c: the comment we post: findings per file, most severe first, and the marker last. */
public final class ReviewBody {

  // GitHub's documented cap for a comment body (⚠ VERIFY for reviews): a longer body is a 422,
  // and a 422 after the paid model call would dead-letter the review.
  static final int MAX_CHARS = 65_536;
  static final int MAX_DETAIL_CHARS = 6_000;
  static final int MAX_LINE_CHARS = 300;
  static final String PARTIAL_NOTE =
      "> **Partial review:** GitHub did not show every file of this change, so some were not"
          + " reviewed.";
  private static final String GAP = "\n\n";
  private static final int SHORT_SHA = 7;

  private final MarkerCodec markers;

  public ReviewBody(MarkerCodec markers) {
    this.markers = Objects.requireNonNull(markers, "markers");
  }

  public String render(ReviewKey key, FilteredReview review) {
    String marker = markers.render(key);
    List<Finding> bySeverity =
        review.findings().stream()
            .sorted(Comparator.comparing(Finding::severity).reversed())
            .toList();
    StringBuilder body = new StringBuilder(header(key, bySeverity.size()));
    if (!review.diffComplete()) {
      body.append(GAP).append(PARTIAL_NOTE);
    }
    int budget = MAX_CHARS - body.length() - tail(Integer.MAX_VALUE, marker).length();
    Map<String, StringBuilder> byFile = new LinkedHashMap<>();
    int used = 0;
    int shown = 0;
    for (Finding finding : bySeverity) {
      String file = OutputDefang.codeSpan(capped(finding.file(), MAX_LINE_CHARS).replaceAll("\\R", " "));
      String block = block(finding);
      String heading = byFile.containsKey(file) ? "" : GAP + "### " + file;
      if (used + heading.length() + block.length() > budget) {
        break;
      }
      byFile.computeIfAbsent(file, unused -> new StringBuilder(heading)).append(block);
      used += heading.length() + block.length();
      shown++;
    }
    byFile.values().forEach(body::append);
    return body.append(tail(bySeverity.size() - shown, marker)).toString();
  }

  // The one definition of what follows the findings; render reserves its worst case up front.
  private static String tail(int omitted, String marker) {
    return (omitted > 0 ? GAP + omittedLine(omitted) : "") + GAP + marker;
  }

  private static String header(ReviewKey key, int findings) {
    String sha = key.headSha().substring(0, Math.min(SHORT_SHA, key.headSha().length()));
    String verdict =
        switch (findings) {
          case 0 -> "no significant issues.";
          case 1 -> "1 finding.";
          default -> findings + " findings.";
        };
    return "**reviewbot** reviewed `" + sha + "`: " + verdict;
  }

  private static String block(Finding finding) {
    return GAP
        + "**"
        + finding.severity()
        + ":** "
        + OutputDefang.line(capped(finding.summary(), MAX_LINE_CHARS))
        + GAP
        + OutputDefang.text(capped(finding.detail(), MAX_DETAIL_CHARS));
  }

  private static String omittedLine(int omitted) {
    return "_" + omitted + " more not shown: the comment would exceed GitHub's size limit._";
  }

  private static String capped(String text, int max) {
    if (text.length() <= max) {
      return text;
    }
    int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
    return text.substring(0, end) + "…";
  }
}
