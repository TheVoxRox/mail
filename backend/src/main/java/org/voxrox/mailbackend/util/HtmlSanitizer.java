package org.voxrox.mailbackend.util;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;
import org.jsoup.parser.StreamParser;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class HtmlSanitizer {

    private static final Pattern SAFE_DATA_IMAGE = Pattern
            .compile("^data:image/(?:gif|png|jpe?g|webp|bmp);base64,[a-z0-9+/=\\s]+$", Pattern.CASE_INSENSITIVE);

    /**
     * Matches {@code cid:} references in the raw body, capturing the Content-ID: up
     * to the next quote where one opens it, since the name may hold a space there.
     */
    private static final Pattern CID_REFERENCE = Pattern.compile("(?<=[\"'])\\s*+cid:([^\"'<>]+)|cid:([^\\s\"'<>()]+)",
            Pattern.CASE_INSENSITIVE);

    /**
     * Inert attribute that carries a remote {@code https} image URL through the
     * sanitizer WITHOUT it ever being a live {@code src}. The stored body is thus
     * "inert at rest" — no tracking pixel can fire from persisted content — while
     * the client can still promote it to a real {@code src} under an explicit "load
     * remote images" gesture (content-rendering audit finding F2).
     */
    private static final String REMOTE_SRC_ATTR = "data-voxrox-remote-src";

    /**
     * Matches a bare {@code http(s)} URL inside a plain-text body. The trailing
     * character class ends the match on a character a URL plausibly ends with, so
     * sentence punctuation ({@code see https://example.com.}) and a bracket the
     * author wrapped the address in stay out of the link, while a path ending in
     * {@code /} or a query ending in {@code =} is kept whole. Neither a quote nor
     * an angle bracket can ever be part of a match.
     */
    private static final Pattern PLAIN_TEXT_URL = Pattern.compile("https?://[^\\s<>\"']*[\\w/=+_~%#-]",
            Pattern.CASE_INSENSITIVE);

    /*
     * What one message may grow to in memory, all its texts together (IMAP/SMTP
     * audit finding B1-37): they are stored as one body, which is parsed again for
     * the search and for a reply. The cap of its bytes does not bound that: the
     * parser makes a dozen elements out of the four characters of a "<p>x" while as
     * many formatting elements are open, the escaping makes five characters out of
     * one, and a picture is written out again for each <img> that names it. The
     * first counts elements with their attributes, the second characters.
     */
    static final int MAX_ELEMENTS = 300_000;
    private static final int MAX_BODY_CHARS = 20 * 1024 * 1024;
    /**
     * The addresses of the plain texts of one message that become links. Each is an
     * element too; one past them stays text, so no text is refused for them.
     */
    private static final int MAX_PLAIN_LINKS = 100_000;
    /**
     * What the pictures may add to one message: all that
     * {@link MimePartExtractor#collectInlineImages} keeps, once each, with some
     * room for those shown again.
     */
    private static final int MAX_PICTURE_CHARS = 12 * 1024 * 1024;

    /**
     * How far around a picture the words beside it are looked for, in steps from
     * one node to the next: a message can nest its elements deep around each of
     * many pictures.
     */
    private static final int MAX_STEPS_BESIDE = 16;

    /** The scheme of an address, as far as the colon. */
    private static final Pattern LINK_SCHEME = Pattern.compile("^([a-z][a-z0-9+.-]*):", Pattern.CASE_INSENSITIVE);
    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto", "tel");
    /** ASCII a URI holds as it is; the brackets and the percent have rules. */
    private static final String URI_PUNCTUATION = "-_.!~*'();:@&=+$,/?";

    private static final Logger log = LoggerFactory.getLogger(HtmlSanitizer.class);

    /**
     * The backend is the canonical policy: it does not let user inline CSS or
     * remote images through. The frontend may be stricter, but must not be the only
     * safeguard.
     *
     * Static because sanitize runs per content fetch: the policy never changes
     * after init and Jsoup's Cleaner only reads the Safelist, so sharing one
     * instance across threads is safe. OutputSettings stays per call — Jsoup
     * attaches it to the output Document.
     *
     * cid: is kept through clean() so a matching embedded image can be rewritten to
     * its inlined data: URI below (an unmatched cid: is then dropped). data:image
     * is a local inline resource. Remote images are a tracking / privacy risk, so a
     * live http/https src is never allowed through clean(); a remote https URL is
     * instead carried inertly in {@link #REMOTE_SRC_ATTR} (see prepare) so the
     * client can offer an explicit opt-in without the default ever loading it. http
     * (cleartext) and other schemes stay dropped entirely.
     */
    private static final Safelist SAFELIST = new QuickPhoneLinks(Safelist.relaxed()).preserveRelativeLinks(true)
            .removeAttributes(":all", "style").addProtocols("a", "href", "http", "https", "mailto", "tel")
            .removeProtocols("a", "href", "ftp").addProtocols("img", "src", "cid", "data")
            .removeProtocols("img", "src", "http", "https").addAttributes("img", REMOTE_SRC_ATTR)
            .addAttributes("table", "align", "width", "bgcolor", "cellpadding", "cellspacing")
            .addAttributes("td", "align", "valign", "width", "height");

    /**
     * Knows a {@code tel:} link by its first characters. Jsoup asks
     * {@link java.net.URL}, which looks for a handler of the scheme anew at every
     * link, and there is none for {@code tel}: tens of thousands of them took
     * seconds. It would ask a second time for the absolute form of the address,
     * which {@code preserveRelativeLinks} leaves out. No relative link gets through
     * with it: an address still has to begin with an allowed scheme, and
     * {@link #linkAddress} has dropped any other link before.
     */
    private static final class QuickPhoneLinks extends Safelist {
        private QuickPhoneLinks(Safelist base) {
            super(base);
        }

        @Override
        public boolean isSafeAttribute(String tagName, Element el, Attribute attr) {
            return ("a".equals(tagName) && "href".equals(attr.getKey()) && attr.getValue().startsWith("tel:"))
                    || super.isSafeAttribute(tagName, el, attr);
        }
    }

    /** A body that would take more memory than a message may. */
    public static final class BodyTooLargeException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private BodyTooLargeException(String message) {
            super(message);
        }
    }

    /**
     * What the texts of one message may still grow to, with the embedded images
     * they may show. An {@code <img>} past the room for images is dropped as one
     * with no image is; a text past the rest is a {@link BodyTooLargeException}.
     */
    public static final class MessageRoom {
        private final Map<String, String> dataUris;
        private int pictureCharsLeft = MAX_PICTURE_CHARS;
        private int charsLeft = MAX_BODY_CHARS;
        private int elementsLeft = MAX_ELEMENTS;
        private int plainLinksLeft = MAX_PLAIN_LINKS;

        /**
         * @param dataUris
         *            normalized Content-ID → {@code data:} URI, as collected by
         *            {@link MimePartExtractor#collectInlineImages}
         */
        public MessageRoom(Map<String, String> dataUris) {
            this.dataUris = Map.copyOf(dataUris);
        }

        /**
         * @param cids
         *            the forms of one Content-ID, of which the first found is taken
         */
        private @Nullable String take(List<String> cids) {
            String dataUri = cids.stream().map(dataUris::get).filter(Objects::nonNull).findFirst().orElse(null);
            if (dataUri == null || dataUri.length() > pictureCharsLeft) {
                return null;
            }
            pictureCharsLeft -= dataUri.length();
            return dataUri;
        }

        /** Takes the room of a finished text and returns it. */
        private String keep(BoundedText text, int elements) {
            requireFits(text.length(), charsLeft);
            charsLeft -= text.length();
            elementsLeft -= elements;
            return text.toString();
        }
    }

    /**
     * Counts what the parses of one text make. A text is parsed three times, and
     * the parse that makes the most is what it is charged for.
     */
    private static final class ElementCount {
        private final int limit;
        private int most;

        private ElementCount(int limit) {
            this.limit = limit;
        }

        private void require(int elements) {
            if (elements > limit) {
                throw new BodyTooLargeException("HTML with too many elements");
            }
            most = Math.max(most, elements);
        }
    }

    /**
     * Sanitizes with no embedded images — any {@code cid:} reference is dropped.
     */
    public static String sanitize(String rawHtml) {
        return sanitize(rawHtml, new MessageRoom(Map.of()));
    }

    /**
     * Sanitizes untrusted message HTML, inlining the embedded images it is given.
     *
     * @param room
     *            shared by the texts of one message. A {@code cid:} reference is
     *            rewritten to its data URI when the room has one and dropped
     *            otherwise, so no unresolved {@code cid:} ever reaches the client.
     * @throws BodyTooLargeException
     *             when the text does not fit in what the texts before it left
     */
    public static String sanitize(String rawHtml, MessageRoom room) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return "";
        }

        try {
            /*
             * No step keeps the document or the text of the one before it: each can be as
             * large as a message may be.
             */
            ElementCount count = new ElementCount(room.elementsLeft);
            Document doc = parse(clean(prepare(rawHtml, count), count), count);

            // External links leave the app without a referrer and without window.opener.
            for (Element link : doc.select("a[href]")) {
                if (isSafeLink(link.attr("href"))) {
                    link.attr("target", "_blank");
                    link.attr("rel", "nofollow noopener noreferrer");
                } else {
                    link.removeAttr("href");
                }
            }

            /*
             * Untrusted inline styles are never allowed in the output. The Jsoup safelist
             * already strips them in clean(); this pass is a defensive fallback in case the
             * safelist is later relaxed.
             */
            for (Element styled : doc.select("[style]")) {
                styled.removeAttr("style");
            }

            /*
             * Embedded cid: images are rewritten to their inlined data: URI (or dropped
             * when we have no matching part); inline data:image is kept; a remote https
             * image kept inertly in REMOTE_SRC_ATTR survives with no live src (client
             * opt-in only); everything else (http, non-image data:, junk) is dropped, and
             * its text stands in its place, as in a browser that has no picture to show. A
             * link made of a picture alone would have no name otherwise.
             */
            int pictureChars = 0;
            List<PictureText> pictureTexts = new ArrayList<>();
            for (Element image : doc.select("img")) {
                String src = image.attr("src").trim();
                if (src.regionMatches(true, 0, "cid:", 0, 4)) {
                    String dataUri = room.take(cidForms(src.substring(4)));
                    if (dataUri != null) {
                        image.attr("src", dataUri);
                        pictureChars += dataUri.length();
                    } else {
                        replaceWithItsText(image, pictureTexts);
                    }
                } else if (isSafeImageSrc(src)) {
                    // inline data:image — kept as-is: neither rewritten nor removed
                } else if (image.hasAttr(REMOTE_SRC_ATTR)) {
                    // inert remote https placeholder — keep the element, never a live src
                    image.removeAttr("src");
                } else {
                    replaceWithItsText(image, pictureTexts);
                }
            }
            pictureTexts.forEach(HtmlSanitizer::keepApart);

            log.trace("{} HTML sanitized. Processed {} characters.", LogCategory.SECURITY, rawHtml.length());
            BoundedText result = new BoundedText(rawHtml.length() + pictureChars);
            result.append("<div class='mail-content-wrapper' style='all: revert;'>");
            result.appendBodyOf(doc);
            return room.keep(result.append("</div>"), count.most);

        } catch (BodyTooLargeException e) {
            throw e;
        } catch (RuntimeException e) {
            /*
             * Defensive security barrier: any parser/sanitizer error must not let raw HTML
             * through. Jsoup does not declare checked exceptions, so RuntimeException
             * covers the realistic failure surface.
             */
            log.error("{} Critical HTML sanitization failure! {}", LogCategory.SECURITY, e.getMessage());
            return "";
        }
    }

    /**
     * Wraps a genuine {@code text/plain} body for display WITHOUT parsing it as
     * HTML. The text is HTML-escaped and wrapped in a {@code pre} element so
     * literal markup-like sequences (code snippets, {@code a<b and c>d}) render
     * verbatim instead of being silently dropped as bogus tags by the HTML
     * sanitizer (content-rendering audit finding F3). Same wrapper as
     * {@link #sanitize} so the client renders it through the identical content
     * path.
     *
     * <p>
     * A bare {@code http(s)} URL in the text becomes a real {@code <a>}: a
     * text/plain body carries no markup of its own, so without this an address in
     * the body is inert text — nothing the reader can open and nothing a screen
     * reader ever announces as a link (content-rendering audit finding F4). That
     * anchor is the only markup this method emits; everything else stays escaped,
     * an address past those a message may have as links too.
     *
     * @throws BodyTooLargeException
     *             when the text does not fit in what the texts before it left
     */
    public static String escapePlainText(String rawText, MessageRoom room) {
        if (rawText == null || rawText.isBlank()) {
            return "";
        }
        BoundedText body = new BoundedText(rawText.length());
        body.append("<div class='mail-content-wrapper' style='all: revert;'><pre>");
        if (rawText.charAt(0) == '\n' || rawText.charAt(0) == '\r') {
            // A parser drops the line end right after <pre>; this one is dropped instead.
            body.append("\n");
        }
        Matcher url = PLAIN_TEXT_URL.matcher(rawText);
        int cursor = 0;
        while (room.plainLinksLeft > 0 && url.find()) {
            room.plainLinksLeft--;
            body.append(escapeText(rawText.substring(cursor, url.start())));
            /*
             * PLAIN_TEXT_URL matches neither a quote nor an angle bracket, so the escaped
             * match is safe both as the href of a double-quoted attribute and as the link
             * text — no attribute can be broken out of.
             */
            String href = escapeText(url.group());
            body.append("<a href=\"").append(href).append("\">").append(href).append("</a>");
            cursor = url.end();
        }
        return room.keep(body.append(escapeText(rawText.substring(cursor))).append("</pre></div>"), 0);
    }

    /** {@link #escapePlainText(String, MessageRoom)} for a text on its own. */
    public static String escapePlainText(String rawText) {
        return escapePlainText(rawText, new MessageRoom(Map.of()));
    }

    /**
     * How many elements, with their attributes, the parser makes of the HTML; more
     * than {@code limit} when it is given up on the way. HTML the parser fails on
     * counts as what was found until then: {@link #sanitize} blocks it.
     *
     * <p>
     * This is the first of the three parses of {@link #sanitize}, and a later one
     * can find more. {@link #countSanitized} costs all three and does not differ.
     */
    static int countElements(String html, int limit) {
        ElementCount count = new ElementCount(limit);
        try {
            parse(html, count);
        } catch (BodyTooLargeException e) {
            return limit + 1;
        } catch (RuntimeException e) {
            log.debug("{} HTML cannot be counted: {}", LogCategory.SECURITY, e.getClass().getSimpleName());
        }
        return count.most;
    }

    /**
     * How many elements {@link #sanitize} takes from the room of a message for the
     * HTML; more than {@code limit} when it refuses the HTML, for its elements or
     * for its length. Without the pictures, which add to the length.
     */
    static int countSanitized(String html, int limit) {
        MessageRoom room = new MessageRoom(Map.of());
        room.elementsLeft = limit;
        try {
            sanitize(html, room);
        } catch (BodyTooLargeException e) {
            return limit + 1;
        }
        return limit - room.elementsLeft;
    }

    /** HTML-escapes plain body text. The wrapper markup is emitted around it. */
    private static String escapeText(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * Puts the text of a picture that is not shown in its place; a picture without
     * one only goes away.
     *
     * @param pictureTexts
     *            takes the text, for {@link #keepApart} once every picture has been
     *            dealt with
     */
    private static void replaceWithItsText(Element image, List<PictureText> pictureTexts) {
        String text = image.attr("alt").trim();
        if (text.isEmpty()) {
            image.remove();
            return;
        }
        PictureText replacement = new PictureText(text);
        image.replaceWith(replacement);
        pictureTexts.add(replacement);
    }

    /** What stands in the place of a picture that is not shown. */
    private static final class PictureText extends TextNode {

        private PictureText(String text) {
            super(text);
        }
    }

    /**
     * Keeps the text of a picture apart from the words it now stands beside. The
     * picture had edges of its own, and without them "Shop" beside a logo reads as
     * "LogoShop", on the screen, in a screen reader and in a search. A text that
     * only repeats the words beside it goes away, since a picture and the name
     * after it would be read as the same word twice.
     */
    private static void keepApart(PictureText picture) {
        String text = picture.getWholeText();
        if (repeats(picture, textBeside(picture, false, true)) || repeats(picture, textBeside(picture, true, true))) {
            // Emptied rather than removed: a removal has the parser number every node
            // beside it again, once for each of many pictures.
            picture.text("");
            return;
        }
        TextNode before = textBeside(picture, false, false);
        TextNode after = textBeside(picture, true, false);
        boolean blankBefore = before != null && runTogether(before, picture);
        boolean blankAfter = after != null && runTogether(picture, after);
        if (blankBefore || blankAfter) {
            picture.text((blankBefore ? " " : "") + text + (blankAfter ? " " : ""));
        }
    }

    /**
     * Whether a word of the second text would go on from the first, or two pictures
     * would read as one.
     */
    private static boolean runTogether(TextNode first, TextNode second) {
        String one = first.getWholeText();
        String other = second.getWholeText();
        int last = one.codePointBefore(one.length());
        int next = other.codePointAt(0);
        if (first instanceof PictureText && second instanceof PictureText) {
            return !Character.isWhitespace(last) && !Character.isWhitespace(next);
        }
        return (Character.isLetterOrDigit(last) || ".,:;!?".indexOf(last) >= 0) && Character.isLetterOrDigit(next);
    }

    /**
     * Whether the words beside a picture say the same as its text. Not when only
     * one of them is in a link, or each is in its own: a link must keep its name.
     * Nor when the other is a picture's text too: five stars are not one.
     */
    private static boolean repeats(PictureText picture, @Nullable TextNode beside) {
        return beside != null && !(beside instanceof PictureText)
                && beside.getWholeText().strip().equalsIgnoreCase(picture.getWholeText())
                && Objects.equals(linkAround(beside), linkAround(picture));
    }

    /** The link the node is in, as far as {@link #textBeside} can have come. */
    private static @Nullable Node linkAround(Node node) {
        Node around = node.parent();
        for (int step = 0; step < MAX_STEPS_BESIDE && around != null; step++) {
            if (around.nameIs("a")) {
                return around;
            }
            around = around.parent();
        }
        return null;
    }

    /**
     * The text next to a picture's on the same line, through the inline elements
     * around and between them; {@code null} at the edge of a block, at a line
     * break, at a picture that is shown, and past {@link #MAX_STEPS_BESIDE}.
     *
     * @param overBlanks
     *            whether a text of blanks alone is passed over
     */
    private static @Nullable TextNode textBeside(PictureText picture, boolean after, boolean overBlanks) {
        Node node = picture;
        boolean passed = true;
        for (int step = 0; step < MAX_STEPS_BESIDE; step++) {
            if (!passed && node instanceof TextNode text) {
                if (!(overBlanks ? text.isBlank() : text.getWholeText().isEmpty())) {
                    return text;
                }
            } else if (!passed && node instanceof Element element) {
                if (element.isBlock() || element.nameIs("br") || element.nameIs("img")) {
                    return null;
                }
                if (element.childNodeSize() > 0) {
                    node = element.childNode(after ? 0 : element.childNodeSize() - 1);
                    continue;
                }
            }
            Node sibling = after ? node.nextSibling() : node.previousSibling();
            if (sibling != null) {
                node = sibling;
                passed = false;
                continue;
            }
            if (!(node.parent() instanceof Element parent) || parent.isBlock()) {
                return null;
            }
            node = parent;
            passed = true;
        }
        return null;
    }

    /**
     * What has to happen before the safelist clean runs. Every link gets the
     * address {@link #linkAddress} makes of it, since clean() drops one it does not
     * know. And every remote {@code https} {@code <img src>} moves into
     * {@link #REMOTE_SRC_ATTR} (removing the live {@code src}), so the URL is
     * preserved without ever being loadable from stored content. {@code http}
     * (cleartext) and other schemes are left untouched and get dropped by clean().
     */
    private static String prepare(String rawHtml, ElementCount count) {
        Document doc = parse(rawHtml, count);
        for (Element link : doc.select("a[href]")) {
            String address = linkAddress(link.attr("href"));
            if (address != null) {
                link.attr("href", address);
            } else {
                link.removeAttr("href");
            }
        }
        for (Element image : doc.select("img[src]")) {
            String src = image.attr("src").trim();
            if (isRemoteHttpsSrc(src)) {
                image.removeAttr("src");
                image.attr(REMOTE_SRC_ATTR, src);
            }
        }
        return bodyOf(doc, rawHtml.length());
    }

    /**
     * {@link Jsoup#parseBodyFragment(String)}, given up once the document is larger
     * than the count allows. The parser hands over each element as it finishes it,
     * so one that makes many out of little text is stopped on the way. What is not
     * an element is bounded by the markup, counted before: a comment is one, and a
     * text ends at any tag, so end tags that close nothing would make as many texts
     * as there are of them. Two tags count as one element, as in HTML that closes
     * what it opens.
     */
    private static Document parse(String html, ElementCount count) {
        int openings = 0;
        int markup = 0;
        for (int i = html.indexOf('<'); i >= 0; i = html.indexOf('<', i + 1)) {
            markup++;
            if (!html.startsWith("/", i + 1)) {
                openings++;
            }
            count.require(Math.max(openings, markup / 2));
        }
        Document document = Document.createShell("");
        try (StreamParser parser = new StreamParser(Parser.htmlParser()).parseFragment(html, document.body(), "")) {
            int found = 0;
            for (Iterator<Element> elements = parser.iterator(); elements.hasNext();) {
                found += 1 + elements.next().attributesSize();
                count.require(found);
            }
            // All at once: one by one, each would shift the rest.
            document.body().appendChildren(parser.completeFragment());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return document;
    }

    /** What the safelist leaves of the HTML. */
    private static String clean(String html, ElementCount count) {
        Document clean = new Cleaner(SAFELIST).clean(parse(html, count));
        clean.outputSettings(
                new Document.OutputSettings().prettyPrint(false).syntax(Document.OutputSettings.Syntax.html));
        return bodyOf(clean, html.length());
    }

    /** The HTML inside the body of a document, as far as it fits a message. */
    private static String bodyOf(Document document, int expectedChars) {
        BoundedText text = new BoundedText(expectedChars);
        text.appendBodyOf(document);
        return text.toString();
    }

    private static void requireFits(long chars, int limit) {
        if (chars > limit) {
            throw new BodyTooLargeException("Body with too many characters");
        }
    }

    /**
     * A text no longer than a message may be. It starts with room for what is
     * expected, since growing holds the old text beside the new one.
     */
    private static final class BoundedText implements Appendable {
        private final StringBuilder text;

        private BoundedText(int expectedChars) {
            text = new StringBuilder(expectedChars + 1024);
        }

        /**
         * What {@link Element#html()} returns for the body, trimmed as it is there.
         */
        private void appendBodyOf(Document document) {
            int start = text.length();
            document.body().html(this);
            if (!document.outputSettings().prettyPrint()) {
                return;
            }
            int end = text.length();
            while (end > start && text.charAt(end - 1) <= ' ') {
                end--;
            }
            text.setLength(end);
            int first = start;
            while (first < end && text.charAt(first) <= ' ') {
                first++;
            }
            text.delete(start, first);
        }

        @Override
        public BoundedText append(CharSequence more) {
            requireFits((long) text.length() + more.length(), MAX_BODY_CHARS);
            text.append(more);
            return this;
        }

        @Override
        public BoundedText append(CharSequence more, int start, int end) {
            requireFits((long) text.length() + end - start, MAX_BODY_CHARS);
            text.append(more, start, end);
            return this;
        }

        @Override
        public BoundedText append(char more) {
            requireFits(text.length() + 1L, MAX_BODY_CHARS);
            text.append(more);
            return this;
        }

        private int length() {
            return text.length();
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }

    /**
     * True for an absolute {@code https://} URL. A prefix check (not URI parsing)
     * so real-world image URLs with unencoded query characters are still
     * recognized.
     */
    private static boolean isRemoteHttpsSrc(String src) {
        return src.regionMatches(true, 0, "https://", 0, 8);
    }

    /**
     * The address of a link as a valid URI, or null when it is not one the app
     * opens. Mail holds many that are no URI and that every browser opens: with a
     * space, a brace or a bar in them, a percent that escapes nothing, a line break
     * the sender's program put in, or no scheme before the two slashes. Refusing
     * those left the reader with a link that was dead text. What a URI cannot hold
     * is written as its percent escape, so no such character reaches the program
     * that opens the link either.
     */
    private static @Nullable String linkAddress(String rawHref) {
        String href = strippedAsInBrowser(rawHref);
        if (href.startsWith("//")) {
            // Of the page the link stands on, and a message has none.
            href = "https:" + href;
        }
        Matcher scheme = LINK_SCHEME.matcher(href);
        if (!scheme.find() || !LINK_SCHEMES.contains(scheme.group(1).toLowerCase(Locale.ROOT))) {
            return null;
        }
        href = scheme.group(1).toLowerCase(Locale.ROOT) + href.substring(scheme.end(1));
        String address = escapedAsUri(href, scheme.end(), scheme.group(1).regionMatches(true, 0, "http", 0, 4));
        int fragment = address.startsWith("mailto:") ? address.indexOf('#') : -1;
        if (fragment >= 0) {
            // Right after the recipient, of which it is no part.
            address = address.substring(0, fragment);
        }
        return isSafeLink(address) ? address : null;
    }

    /** Without what a browser takes out of an address before it reads it. */
    private static String strippedAsInBrowser(String href) {
        int start = 0;
        int end = href.length();
        while (start < end && href.charAt(start) <= ' ') {
            start++;
        }
        while (end > start && href.charAt(end - 1) <= ' ') {
            end--;
        }
        StringBuilder kept = new StringBuilder(end - start);
        for (int i = start; i < end; i++) {
            char c = href.charAt(i);
            if (c != '\t' && c != '\n' && c != '\r') {
                kept.append(c);
            }
        }
        return kept.toString();
    }

    /**
     * @param start
     *            where the address begins after its scheme, which is kept
     * @param web
     *            whether it has a host and a path, in which a browser reads a
     *            backslash as a slash
     */
    private static String escapedAsUri(String href, int start, boolean web) {
        StringBuilder uri = new StringBuilder(href.length() + 16).append(href, 0, start);
        boolean inFragment = false;
        boolean inQuery = false;
        int slashes = 0;
        int c;
        for (int i = start; i < href.length(); i += Character.charCount(c)) {
            c = href.codePointAt(i);
            if (web && c == '\\' && !inQuery && !inFragment) {
                c = '/';
            }
            boolean kept = switch (c) {
                case '%' -> isHexDigit(href, i + 1) && isHexDigit(href, i + 2);
                // One fragment at most, and none after the subject and the text a mailto:
                // carries: linkAddress drops it with the rest of them.
                case '#' -> !inFragment && (web || !inQuery);
                // In a host, around an IPv6 address, and after the path, but not in it.
                case '[', ']' -> !web || inQuery || inFragment || slashes < 3;
                default -> c < 128
                        ? Character.isLetterOrDigit(c) || URI_PUNCTUATION.indexOf(c) >= 0
                        : !Character.isISOControl(c) && !Character.isSpaceChar(c) && !isSurrogate(c);
            };
            if (c == '/') {
                slashes++;
            }
            inFragment |= c == '#' && kept;
            inQuery |= c == '?' && !inFragment;
            if (kept) {
                uri.appendCodePoint(c);
            } else {
                for (byte b : Character.toString(c).getBytes(StandardCharsets.UTF_8)) {
                    uri.append('%').append(HexFormat.of().withUpperCase().toHexDigits(b));
                }
            }
        }
        return uri.toString();
    }

    private static boolean isHexDigit(String text, int index) {
        return index < text.length() && HexFormat.isHexDigit(text.charAt(index));
    }

    /** Half of a character, which stands for none. */
    private static boolean isSurrogate(int codePoint) {
        return codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE;
    }

    /** The gate of the output: an absolute URI of a scheme the app opens. */
    private static boolean isSafeLink(String rawHref) {
        if (rawHref == null || rawHref.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(rawHref.trim());
            if (!uri.isAbsolute() || uri.getScheme() == null) {
                return false;
            }
            return LINK_SCHEMES.contains(uri.getScheme().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * cid: is resolved separately (see the img loop); this gates only inline
     * data:image.
     */
    private static boolean isSafeImageSrc(String rawSrc) {
        if (rawSrc == null || rawSrc.isBlank()) {
            return false;
        }
        return SAFE_DATA_IMAGE.matcher(rawSrc.trim()).matches();
    }

    /**
     * The keys a {@code cid:} reference may be collected under: the Content-ID as
     * it is written, and, where that holds percent escapes, without them. RFC 2392
     * asks for the escapes ({@code a%40x} for {@code <a@x>}), and most programs
     * write none, so an escape may also be a part of the name.
     */
    private static List<String> cidForms(String raw) {
        String written = normalizeCid(raw);
        if (written.indexOf('%') < 0) {
            return List.of(written);
        }
        try {
            // In a URL of this kind a plus is a plus, not a space.
            String decoded = normalizeCid(URLDecoder.decode(written.replace("+", "%2B"), StandardCharsets.UTF_8));
            return decoded.equals(written) ? List.of(written) : List.of(written, decoded);
        } catch (IllegalArgumentException e) {
            return List.of(written);
        }
    }

    /**
     * Normalizes a {@code cid:} reference body to match a collected Content-ID key.
     */
    private static String normalizeCid(String raw) {
        String cid = raw.trim();
        if (cid.length() >= 2 && cid.startsWith("<") && cid.endsWith(">")) {
            cid = cid.substring(1, cid.length() - 1);
        }
        return cid.toLowerCase(Locale.ROOT);
    }

    /**
     * Extracts the normalized Content-IDs that the raw body actually references via
     * {@code cid:}. Callers pass this to
     * {@link MimePartExtractor#collectInlineImages} so only referenced parts are
     * read and inlined — unreferenced inline images never consume the byte budget
     * or an IMAP fetch. This reads the markup itself, where an attribute may hold
     * character references.
     */
    public static Set<String> referencedCids(String rawHtml) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return Set.of();
        }
        Set<String> cids = new HashSet<>();
        Matcher matcher = CID_REFERENCE.matcher(rawHtml);
        while (matcher.find()) {
            String cid = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            cids.addAll(cidForms(Parser.unescapeEntities(cid, true)));
        }
        return Collections.unmodifiableSet(cids);
    }
}
