package org.voxrox.mailbackend.feature.mail.service;

import java.util.Set;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeVisitor;

/**
 * The plain text of a message body, for the quote of a reply or a forward: the
 * compose editor holds text alone. The lines are the ones a browser shows. A
 * block starts a line and ends one, {@code <br>
 * } ends one, a paragraph has an empty line around it, the cells of a row stand
 * apart by a blank, and white space of the source is one blank, except in
 * {@code
 *
 *

<pre>
 * }. At most one empty line is left.
 *
 * <p>
 * White space of the source is no line break because the body the app stores is
 * laid out by the sanitizer, with line breaks and indents of its own around
 * each block and {@code <br>
 * }. Counted as lines, they set the lines of every quote apart by empty ones
 * (content rendering audit F11).
 *
 * <p>
 * The rules are those of {@code mailHtmlToPlainText} in
 * {@code frontend/src/lib/mail/content-sanitizer.ts}, which opens a draft; the
 * vectors in {@code text/html-to-text-vectors.json} (test resources) run on
 * both.
 */
final class HtmlPlainText {

    /** The elements that start a line and end one, of those the sanitizer keeps. */
    private static final Set<String> BLOCKS = Set.of("blockquote", "caption", "dd", "div", "dl", "dt", "h1", "h2", "h3",
            "h4", "h5", "h6", "li", "ol", "pre", "table", "tr", "ul");

    /**
     * The end of a line, with the blanks before it. Tried only where a run of
     * blanks begins, so a body of blanks alone takes linear time.
     */
    private static final Pattern LINE_END = Pattern.compile("(?<![ \\t])[ \\t]*+\\r?\\n");

    /** More than one empty line. */
    private static final Pattern EMPTY_LINES = Pattern.compile("\\n{3,}");

    private HtmlPlainText() {
    }

    static String of(String html) {
        // As the HTML standard has a parser read its input, which jsoup does not do: a
        // lone carriage return is a line end in <pre> too.
        String source = html.replace("\r\n", "\n").replace('\r', '\n');
        Element body = Jsoup.parse(source).body();
        body.select("script, style").remove();
        Lines lines = new Lines();
        body.traverse(lines);
        String text = LINE_END.matcher(lines.text).replaceAll("\n");
        return EMPTY_LINES.matcher(text).replaceAll("\n\n").strip();
    }

    /** Writes the lines down on one walk of the tree. */
    private static final class Lines implements NodeVisitor {

        private final StringBuilder text = new StringBuilder();
        /** White space was read and not written yet: it counts only inside a line. */
        private boolean blank;
        private int preformatted;

        @Override
        public void head(Node node, int depth) {
            if (node instanceof TextNode textNode) {
                if (preformatted > 0) {
                    writeBlank();
                    text.append(textNode.getWholeText());
                } else {
                    append(textNode.getWholeText());
                }
                return;
            }
            String name = node.normalName();
            switch (name) {
                case "br" -> newLine();
                case "p" -> emptyLine();
                case "td", "th" -> blank = true;
                default -> {
                    if (BLOCKS.contains(name)) {
                        startLine();
                    }
                }
            }
            if (name.equals("pre")) {
                preformatted++;
            }
        }

        @Override
        public void tail(Node node, int depth) {
            String name = node.normalName();
            if (name.equals("pre")) {
                preformatted--;
            }
            if (name.equals("p")) {
                emptyLine();
            } else if (BLOCKS.contains(name)) {
                startLine();
            }
        }

        private void append(String source) {
            for (int i = 0; i < source.length(); i++) {
                char c = source.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f') {
                    blank = true;
                } else {
                    writeBlank();
                    text.append(c);
                }
            }
        }

        private void writeBlank() {
            if (blank && !atLineStart()) {
                text.append(' ');
            }
            blank = false;
        }

        private void newLine() {
            blank = false;
            text.append('\n');
        }

        private void startLine() {
            blank = false;
            if (!atLineStart()) {
                text.append('\n');
            }
        }

        private void emptyLine() {
            startLine();
            if (text.length() > 1 && text.charAt(text.length() - 2) != '\n') {
                text.append('\n');
            }
        }

        private boolean atLineStart() {
            return text.isEmpty() || text.charAt(text.length() - 1) == '\n';
        }
    }
}
