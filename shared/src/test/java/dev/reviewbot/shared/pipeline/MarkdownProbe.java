package dev.reviewbot.shared.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.Parser;

/**
 * Reads markdown the way GitHub does (CommonMark + GFM autolinks and tables), independently of
 * {@link OutputDefang}, and reports what a reader of the rendered comment would be exposed to.
 */
final class MarkdownProbe {

  // GitHub's mention filter: an @handle at the start of a text run or after a non-word character.
  private static final Pattern MENTION = Pattern.compile("(?:^|[^A-Za-z0-9_])@[A-Za-z0-9]");

  private static final Parser PARSER =
      Parser.builder()
          .extensions(List.of(AutolinkExtension.create(), TablesExtension.create()))
          .build();

  private MarkdownProbe() {}

  static Node parse(String markdown) {
    return PARSER.parse(markdown);
  }

  /** Everything in {@code markdown} that pings, links, or is raw HTML; empty means inert. */
  static List<String> exposures(String markdown) {
    List<String> found = new ArrayList<>();
    parse(markdown)
        .accept(
            new AbstractVisitor() {
              @Override
              public void visit(Link link) {
                found.add("link to " + link.getDestination());
              }

              @Override
              public void visit(Image image) {
                found.add("image from " + image.getDestination());
              }

              @Override
              public void visit(LinkReferenceDefinition definition) {
                found.add("link definition " + definition.getDestination());
              }

              @Override
              public void visit(HtmlInline html) {
                found.add("inline HTML " + html.getLiteral());
              }

              @Override
              public void visit(HtmlBlock html) {
                found.add("HTML block " + html.getLiteral());
              }

              @Override
              public void visit(Text text) {
                if (MENTION.matcher(text.getLiteral()).find()) {
                  found.add("mention in text '" + text.getLiteral() + "'");
                }
              }
            });
    return found;
  }

  /** The last top-level block, where the marker must sit. */
  static Node lastBlock(String markdown) {
    return parse(markdown).getLastChild();
  }
}
