package org.voxrox.mailbackend.util;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import jakarta.activation.DataSource;
import jakarta.mail.*;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimePart;
import jakarta.mail.internet.MimePartDataSource;
import jakarta.mail.internet.MimeUtility;
import jakarta.mail.internet.ParseException;

import org.eclipse.angus.mail.imap.IMAPBodyPart;
import org.eclipse.angus.mail.imap.IMAPMessage;
import org.eclipse.angus.mail.util.DecodingException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.voxrox.mailbackend.feature.mail.dto.AttachmentResponse;
import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;

public final class MimePartExtractor {
    private static final Logger log = LoggerFactory.getLogger(MimePartExtractor.class);
    private static final int MAX_DEPTH = 20;

    /*
     * Inline (cid:) image budget. Embedded images are inlined as data: URIs into
     * the stored body HTML. An image over the per-image cap — or one that would
     * push a message past the per-message total — is simply not inlined, and its
     * <img> is then dropped by the sanitizer, which also bounds what an image named
     * many times adds to the body. Constants for now; promote to config if a
     * tunable is ever needed.
     */
    private static final long MAX_INLINE_IMAGE_BYTES = 2L * 1024 * 1024;
    private static final long MAX_TOTAL_INLINE_BYTES = 8L * 1024 * 1024;
    /*
     * What the pictures of one message may fetch, the ones left out for their size
     * or for damage included. Room for a mail of some thirty photos past the cap of
     * one picture, each of which costs that cap.
     */
    private static final long MAX_INLINE_BYTES_READ = 8 * MAX_TOTAL_INLINE_BYTES;
    /*
     * And how many of them: each costs a round trip however small it is, while the
     * other actions of the account wait for the connection.
     */
    private static final int MAX_INLINE_IMAGES_READ = 500;

    /*
     * Body budget (IMAP/SMTP audit finding B1-1). The selected text part is read
     * through the same bounded stream as inline images, so a hostile server
     * declaring a multi-hundred-MB body cannot exhaust the heap: a part over the
     * cap yields ExtractedBody.oversize and the caller serves a placeholder instead
     * of the content. The texts of one body share the cap. What is read and then
     * left out, for its size or for damage, costs the server's bytes and a round
     * trip all the same, so the whole reading of a body is bounded too, in decoded
     * bytes and in texts (BodyReading). HTML has a second size, the elements the
     * parser makes of it (B1-37), with the same two bounds: what is kept and what
     * is tried.
     */
    private static final long MAX_BODY_BYTES = 8L * 1024 * 1024;
    private static final long MAX_BODY_BYTES_READ = 2 * MAX_BODY_BYTES;
    private static final int MAX_BODY_TEXTS_READ = 100;
    private static final long MAX_BODY_ELEMENTS_READ = 2L * HtmlSanitizer.MAX_ELEMENTS;

    /**
     * Raster image subtypes safe to inline. SVG is excluded — it can carry script.
     */
    private static final Set<String> INLINE_IMAGE_SUBTYPES = Set.of("gif", "png", "jpeg", "webp", "bmp");

    private static final String QUOTED_PRINTABLE = "quoted-printable";
    private static final List<String> UUENCODE = List.of("uuencode", "x-uuencode", "x-uue");

    /** The transfer encodings Jakarta Mail decodes. */
    private static final Set<String> KNOWN_ENCODINGS = Set.of("7bit", "8bit", "binary", QUOTED_PRINTABLE, "base64",
            "uuencode", "x-uuencode", "x-uue");

    private MimePartExtractor() {
    }

    /**
     * One text of the body plus whether it came from a {@code text/html} part. The
     * flag lets the caller escape a genuine {@code text/plain} text instead of
     * parsing it as HTML (content-rendering audit finding F3).
     */
    public record BodyText(String text, boolean isHtml) {
    }

    /**
     * The texts of the body in the order they are read. {@code oversize} marks a
     * body whose first text exceeded {@link #MAX_BODY_BYTES} once transfer-decoded
     * (audit B1-1), or as HTML the elements of a message (B1-37); {@code texts} is
     * then intentionally empty and the caller substitutes a placeholder.
     * {@code incomplete} marks texts that are not the whole body: another was too
     * large or damaged and is left out, or its plain form stands in for it.
     * {@code unsent} says that the server sent nothing of a text it has, which it
     * may send another time.
     */
    public record ExtractedBody(List<BodyText> texts, boolean oversize, boolean incomplete, boolean unsent) {
        public ExtractedBody {
            texts = List.copyOf(texts);
        }
    }

    /** What a walk may still read, whatever becomes of it. */
    private static final class ReadBudget {
        private long left;

        private ReadBudget(long bytes) {
            left = bytes;
        }

        private void charge(long bytes) {
            left = Math.max(0, left - bytes);
        }
    }

    /**
     * One reading of a body, shared by every level of the walk: what it may still
     * fetch and the first message found on the way.
     */
    private static final class BodyReading {
        private final ReadBudget bytes = new ReadBudget(MAX_BODY_BYTES_READ);
        private int textsLeft = MAX_BODY_TEXTS_READ;
        /** What the HTML kept may still have. */
        private final ReadBudget elements = new ReadBudget(HtmlSanitizer.MAX_ELEMENTS);
        private final ReadBudget elementsRead = new ReadBudget(MAX_BODY_ELEMENTS_READ);
        /** Whether HTML is counted as the sanitizer will take it, at its cost. */
        private final boolean sanitizing;
        /** Whether a text was left out, or gave way to its plain form. */
        private boolean incomplete;
        /** Whether a text is missing because the server sent nothing of it. */
        private boolean unsent;
        private @Nullable Part message;
        private int messageDepth;

        private BodyReading(boolean sanitizing) {
            this.sanitizing = sanitizing;
        }
    }

    /**
     * The embedded images of a body, by Content-ID, as {@code data:} URIs.
     * {@code lost} says that one the body names was too large, damaged or past what
     * is read for one message, and is not among the files either, so that nothing
     * in the app shows it was there.
     */
    public record InlineImages(Map<String, String> images, boolean lost) {
        public static final InlineImages NONE = new InlineImages(Map.of(), false);

        public InlineImages {
            images = Map.copyOf(images);
        }
    }

    /** One reading of the embedded images, shared by every level of the walk. */
    private static final class InlineImageReading {
        private final Map<String, String> images = new HashMap<>();
        /** The Content-IDs of images left out that no list of files names. */
        private final Set<String> lost = new HashSet<>();
        /** The Content-IDs the body names and no image is kept for yet. */
        private final Set<String> wanted;
        private final ReadBudget kept = new ReadBudget(MAX_TOTAL_INLINE_BYTES);
        private final ReadBudget read = new ReadBudget(MAX_INLINE_BYTES_READ);
        private int imagesLeft = MAX_INLINE_IMAGES_READ;

        private InlineImageReading(Set<String> wanted) {
            this.wanted = new HashSet<>(wanted);
        }

        private boolean isSpent() {
            return kept.left == 0 || read.left == 0 || imagesLeft == 0;
        }
    }

    /** What a walk has read so far, with the bytes it took from the budget. */
    private record ReadBody(List<BodyText> texts, long bytes, boolean oversize) {
        private static final ReadBody EMPTY = new ReadBody(List.of(), 0, false);
        private static final ReadBody OVERSIZE = new ReadBody(List.of(), 0, true);
    }

    /**
     * The body of a message: every text of it a mail program shows in line, not
     * only the first. Apple Mail writes a message with a picture in the middle as
     * text, picture and text in one {@code multipart/mixed}, and a mailing list
     * adds its footer the same way.
     */
    public static ExtractedBody extractBody(Part message) throws MessagingException, IOException {
        return extractBody(message, new BodyReading(false));
    }

    /**
     * {@link #extractBody} for a message whose texts the sanitizer refused. It can
     * find more in HTML than the count that chooses the texts, so here each HTML is
     * sanitized to count it, and one that would be refused gives way to its plain
     * form, or is left out, as any that is too large. Reads the message from the
     * server again.
     */
    public static ExtractedBody extractBodySanitizing(Part message) throws MessagingException, IOException {
        return extractBody(message, new BodyReading(true));
    }

    private static ExtractedBody extractBody(Part message, BodyReading reading) throws MessagingException, IOException {
        ReadBody body = readWholeBody(message, 0, reading);
        return new ExtractedBody(body.texts(), body.oversize(), reading.incomplete, reading.unsent);
    }

    /**
     * The body of a message as a whole, the outer one or one it encapsulates. A
     * text that is the entire message is its body whatever its headers call it: the
     * message holds nothing else to show. An encapsulated message is an attachment
     * ({@link #listedAs}), so its body is read only when the outer one has no text
     * of its own at any level, as in a message forwarded without a word.
     */
    private static ReadBody readWholeBody(@Nullable Part message, int depth, BodyReading reading)
            throws MessagingException, IOException {
        if (message != null && isDisplayableType(message)) {
            return readBodyText(message, MAX_BODY_BYTES, reading);
        }
        ReadBody body = readBody(message, depth, MAX_BODY_BYTES, true, reading);
        Part inner = reading.message;
        if (inner == null || body.oversize() || !body.texts().isEmpty()) {
            return body;
        }
        reading.message = null;
        return contentOf(inner) instanceof Part nested
                ? readWholeBody(nested, reading.messageDepth + 1, reading)
                : ReadBody.EMPTY;
    }

    /**
     * @param cap
     *            what is left of {@link #MAX_BODY_BYTES} for the texts kept
     * @param leading
     *            whether no text of the body precedes this part
     */
    private static ReadBody readBody(@Nullable Part part, int depth, long cap, boolean leading, BodyReading reading)
            throws MessagingException, IOException {
        if (part == null || depth > MAX_DEPTH) {
            if (depth > MAX_DEPTH) {
                log.warn("{} Maximum MIME recursion depth exceeded.", LogCategory.SYNC);
                reading.incomplete = true;
            }
            return ReadBody.EMPTY;
        }

        if (isBodyText(part)) {
            return readBodyText(part, cap, reading);
        }

        if (part.isMimeType("message/rfc822")) {
            if (reading.message == null && holdsParts(part)) {
                reading.message = part;
                reading.messageDepth = depth;
            }
            return ReadBody.EMPTY;
        }

        if (part.isMimeType("multipart/*")) {
            if (!(contentOf(part) instanceof Multipart multipart)) {
                // Malformed message: the Content-Type claims multipart but the body
                // is not (JavaMail hands back the raw String), or the server described
                // no parts in it and it is listed as a file. Degrade to no text
                // rather than letting a ClassCastException escape the parser.
                log.warn("{} Part claims multipart but content is not; no text extracted.", LogCategory.SYNC);
                return ReadBody.EMPTY;
            }
            if (part.isMimeType("multipart/alternative")) {
                return selectAlternative(multipart, depth, cap, leading, reading);
            }
            // The rest of a multipart/related is what its first part refers to.
            return readTexts(multipart, depth, cap, part.isMimeType("multipart/related"), leading, reading);
        }
        return ReadBody.EMPTY;
    }

    /**
     * Joins the texts of a multipart in their order.
     *
     * <p>
     * The first text of the body decides as it did when it was the only one read:
     * over the cap it makes the body oversize, and an error in it is the caller's.
     * A later text must not cost the reader the others, so one that no longer fits
     * in the budget or cannot be decoded is left out and logged. Any other error
     * still fails the read, a lost connection above all: the body is stored once
     * read, and a text missing for that reason would stay missing.
     */
    private static ReadBody readTexts(Multipart multipart, int depth, long cap, boolean firstOnly, boolean leading,
            BodyReading reading) throws MessagingException, IOException {
        List<BodyText> texts = new ArrayList<>();
        long bytes = 0;
        for (int i = 0; i < multipart.getCount(); i++) {
            boolean first = leading && texts.isEmpty();
            ReadBody read;
            try {
                read = readBody(multipart.getBodyPart(i), depth + 1, cap - bytes, first, reading);
            } catch (DecodingException e) {
                if (first) {
                    throw e;
                }
                log.warn("{} A later text of the body cannot be decoded and is left out: {}", LogCategory.SYNC,
                        e.getMessage());
                reading.incomplete = true;
                continue;
            }
            if (read.oversize()) {
                if (first) {
                    return ReadBody.OVERSIZE;
                }
                log.warn("{} A later text does not fit in the body budget and is left out.", LogCategory.SYNC);
                reading.incomplete = true;
                continue;
            }
            texts.addAll(read.texts());
            bytes += read.bytes();
            if (firstOnly && !texts.isEmpty()) {
                break;
            }
        }
        return new ReadBody(texts, bytes, false);
    }

    /**
     * Picks the body from a {@code multipart/alternative}: the richest renderable
     * part wins. A rich alternative is {@code text/html} or a nested multipart
     * (typically {@code multipart/related} = HTML plus inline images, the Apple
     * Mail layout); {@code text/plain} is kept as the fallback, the last one with
     * something to show if there are more. Deliberately order-agnostic: an
     * oversized (B1-1) rich part falls back to a plain-text sibling that fits
     * whether or not the sender emitted plain-first (RFC 2046 recommends it,
     * hostile or sloppy senders do not comply), and the oversize marker survives
     * only when no sibling is displayable. A form that cannot be decoded gives way
     * to the others the same way, and its error is the caller's only when there is
     * none to show. A plain form shown in place of a rich one that was refused
     * leaves the body incomplete: it can say less, and at times only that the
     * message needs a program that shows HTML.
     */
    private static ReadBody selectAlternative(Multipart multipart, int depth, long cap, boolean leading,
            BodyReading reading) throws MessagingException, IOException {
        ReadBody textFallback = null;
        ReadBody oversizeRich = null;
        DecodingException undecodable = null;
        boolean richLost = false;
        boolean plainLost = false;
        boolean plainUnsent = false;
        for (int i = 0; i < multipart.getCount(); i++) {
            Part bodyPart = multipart.getBodyPart(i);
            if (!isBodyText(bodyPart) && !bodyPart.isMimeType("multipart/*")) {
                continue;
            }
            ReadBody read;
            boolean incomplete = reading.incomplete;
            boolean unsent = reading.unsent;
            try {
                read = readBody(bodyPart, depth + 1, cap, leading, reading);
            } catch (DecodingException e) {
                log.warn("{} A form of the body cannot be decoded and is left out: {}", LogCategory.SYNC,
                        e.getMessage());
                undecodable = e;
                richLost |= !bodyPart.isMimeType("text/plain");
                continue;
            }
            if (bodyPart.isMimeType("text/plain")) {
                // A plain form that did not come is no loss beside a rich one.
                plainLost |= reading.incomplete;
                reading.incomplete = incomplete;
                plainUnsent |= reading.unsent;
                reading.unsent = unsent;
                if (textFallback == null || !read.texts().isEmpty()
                        || (textFallback.texts().isEmpty() && read.oversize())) {
                    textFallback = read;
                }
            } else if (read.oversize()) {
                oversizeRich = read;
                richLost = true;
            } else if (!read.texts().isEmpty()) {
                return read;
            }
        }
        reading.incomplete |= plainLost;
        reading.unsent |= plainUnsent;
        if (textFallback != null && !textFallback.texts().isEmpty()) {
            reading.incomplete |= richLost;
            return textFallback;
        }
        if (oversizeRich != null) {
            return oversizeRich;
        }
        if (undecodable != null && (textFallback == null || !textFallback.oversize())) {
            throw undecodable;
        }
        return textFallback != null ? textFallback : ReadBody.EMPTY;
    }

    private static boolean isDisplayableType(Part part) throws MessagingException {
        return part.isMimeType("text/plain") || part.isMimeType("text/html");
    }

    /**
     * Whether a part of a multipart is a text of the body rather than a file: text
     * or HTML with no file name and not sent as an attachment. The one rule both
     * walks read, the body and the attachments, so that no text falls between them.
     */
    private static boolean isBodyText(Part part) throws MessagingException {
        return isDisplayableType(part) && part.getFileName() == null
                && !Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition());
    }

    /**
     * Reads a text body part with the transfer-decoded bytes capped at what is left
     * of {@link #MAX_BODY_BYTES} and of the reading as a whole (audit B1-1) —
     * {@code getContent()} would buffer the entire, attacker-sized part on the
     * heap. Charset decoding happens here for the same reason; unlike
     * {@code getContent()}, an unknown charset degrades to a UTF-8 decode with
     * replacement characters instead of failing the message. HTML whose elements do
     * not fit in what the texts before it left is over the cap too (B1-37), so it
     * gives way to a plain form of the same text.
     */
    private static ReadBody readBodyText(Part part, long keepCap, BodyReading reading)
            throws MessagingException, IOException {
        if (reading.textsLeft == 0) {
            log.warn("{} More than {} texts in one body; a text is left out.", LogCategory.SYNC, MAX_BODY_TEXTS_READ);
            reading.incomplete = true;
            return ReadBody.EMPTY;
        }
        reading.textsLeft--;
        long cap = Math.min(keepCap, reading.bytes.left);
        byte[] bytes = readBounded(part, cap, reading.bytes);
        if (bytes.length == 0 && part.getSize() > 0 && !hasRawData(part)) {
            log.warn("{} The server sent nothing of a text it gives {} bytes.", LogCategory.SYNC, part.getSize());
            reading.incomplete = true;
            reading.unsent = true;
        }
        if (bytes.length > cap) {
            log.warn("{} Text body part exceeds the {} bytes left for it; returning the oversize marker.",
                    LogCategory.SYNC, cap);
            return ReadBody.OVERSIZE;
        }
        String text = new String(bytes, charsetOf(part));
        // Apple Mail puts an empty line between two pictures as a text of its own.
        if (text.isBlank()) {
            return ReadBody.EMPTY;
        }
        boolean html = part.isMimeType("text/html");
        if (html && !takeElements(text, reading)) {
            log.warn("{} HTML of the body has more elements than are left for it; returning the oversize marker.",
                    LogCategory.SYNC);
            return ReadBody.OVERSIZE;
        }
        return new ReadBody(List.of(new BodyText(text, html)), bytes.length, false);
    }

    /**
     * Whether the server sends anything of a part that decodes to nothing: a line
     * end in base64 does, and is an empty text. Angus reads an answer without data
     * as an empty part, which would pass for one, and a draft opened empty would be
     * saved over what the server holds.
     */
    private static boolean hasRawData(Part part) throws MessagingException, IOException {
        try (InputStream raw = switch (part) {
            case MimeBodyPart bodyPart -> bodyPart.getRawInputStream();
            case MimeMessage message -> message.getRawInputStream();
            default -> part.getInputStream();
        }) {
            return raw.read() >= 0;
        }
    }

    /** Whether the elements of the HTML fit in what is left, and takes them. */
    private static boolean takeElements(String html, BodyReading reading) {
        int left = (int) Math.min(reading.elements.left, reading.elementsRead.left);
        int found = reading.sanitizing
                ? HtmlSanitizer.countSanitized(html, left)
                : HtmlSanitizer.countElements(html, left);
        reading.elementsRead.charge(found);
        if (found > left) {
            return false;
        }
        reading.elements.charge(found);
        return true;
    }

    private static boolean hasUnknownEncoding(Part part) throws MessagingException {
        String encoding = part instanceof MimePart mimePart ? mimePart.getEncoding() : null;
        return encoding != null && !KNOWN_ENCODINGS.contains(encoding.toLowerCase(Locale.ROOT));
    }

    /**
     * Charset declared by the part's Content-Type. Falls back to UTF-8 — an ASCII
     * superset covering the RFC 2046 {@code us-ascii} default — when the parameter
     * is missing, unmappable or malformed; {@code new String(bytes, charset)} then
     * substitutes replacement characters rather than dropping the body.
     */
    private static Charset charsetOf(Part part) {
        try {
            String contentType = part.getContentType();
            if (contentType == null) {
                return StandardCharsets.UTF_8;
            }
            String name = new ContentType(contentType).getParameter("charset");
            return name == null ? StandardCharsets.UTF_8 : Charset.forName(MimeUtility.javaCharset(name));
        } catch (MessagingException | IllegalArgumentException e) {
            return StandardCharsets.UTF_8;
        }
    }

    /**
     * Collects the embedded ({@code cid:}) images that {@code referencedCids}
     * actually names (see {@link HtmlSanitizer#referencedCids}) as safe,
     * size-bounded {@code data:} URIs keyed by their normalized Content-ID. The
     * sanitizer rewrites the matching {@code cid:} references against this map, so
     * inline logos and newsletter graphics render without any network fetch —
     * mirroring how mature clients always show embedded images while keeping remote
     * images blocked. Only referenced, raster ({@link #INLINE_IMAGE_SUBTYPES})
     * parts are ever read: an unreferenced inline image never consumes an IMAP
     * fetch or the byte budget. Per-image and per-message byte caps bound how much
     * is kept of them, and two more what is read for it, in bytes and in images.
     */
    public static InlineImages collectInlineImages(Part part, Set<String> referencedCids)
            throws MessagingException, IOException {
        if (referencedCids.isEmpty()) {
            return InlineImages.NONE;
        }
        InlineImageReading reading = new InlineImageReading(referencedCids);
        collectInlineImagesInternal(part, 0, false, reading);
        // One found under the same name after it stands in for it.
        reading.lost.removeAll(reading.images.keySet());
        return new InlineImages(reading.images, !reading.lost.isEmpty());
    }

    /**
     * @param inFile
     *            whether the part is in a message that is itself listed as a file
     */
    private static void collectInlineImagesInternal(Part part, int depth, boolean inFile, InlineImageReading reading)
            throws MessagingException, IOException {
        if (part == null || depth > MAX_DEPTH || reading.wanted.isEmpty()) {
            return;
        }
        if (part.isMimeType("multipart/*")) {
            if (contentOf(part) instanceof Multipart multipart) {
                for (int i = 0; i < multipart.getCount(); i++) {
                    collectInlineImagesInternal(multipart.getBodyPart(i), depth + 1, inFile, reading);
                }
            }
            return;
        }
        if (part.isMimeType("message/rfc822")) {
            if (contentOf(part) instanceof Part nested) {
                collectInlineImagesInternal(nested, depth + 1, true, reading);
            }
            return;
        }
        if (part.isMimeType("image/*")) {
            inlineImageIfSafe(part, inFile, reading);
        }
    }

    private static void inlineImageIfSafe(Part part, boolean inFile, InlineImageReading reading)
            throws MessagingException, IOException {
        String cid = contentIdKey(part);
        if (cid == null || !reading.wanted.contains(cid)) {
            return;
        }
        String subtype = inlineImageSubtype(part);
        if (subtype == null) {
            return;
        }
        if (!inFile && !isListedByItself(part)) {
            reading.lost.add(cid);
        }
        if (reading.isSpent()) {
            return;
        }
        reading.imagesLeft--;
        long perImageCap = Math.min(MAX_INLINE_IMAGE_BYTES, Math.min(reading.kept.left, reading.read.left));
        byte[] bytes;
        try {
            bytes = readBounded(part, perImageCap, reading.read);
        } catch (DecodingException e) {
            log.warn("{} An inline image cannot be decoded and is left out: {}", LogCategory.SYNC, e.getMessage());
            return;
        }
        if (bytes.length > perImageCap) {
            log.debug("{} Skipped oversized inline image cid={}", LogCategory.SYNC, cid);
            return;
        }
        reading.kept.charge(bytes.length);
        reading.wanted.remove(cid);
        reading.images.put(cid, "data:image/" + subtype + ";base64," + Base64.getEncoder().encodeToString(bytes));
    }

    private static @Nullable String contentIdKey(Part part) throws MessagingException {
        String id = contentId(part);
        if (id == null) {
            return null;
        }
        id = id.trim();
        if (id.length() >= 2 && id.startsWith("<") && id.endsWith(">")) {
            id = id.substring(1, id.length() - 1);
        }
        return id.isBlank() ? null : id.toLowerCase(Locale.ROOT);
    }

    private static @Nullable String inlineImageSubtype(Part part) throws MessagingException {
        String contentType = part.getContentType();
        if (contentType == null) {
            return null;
        }
        String subtype;
        try {
            subtype = new ContentType(contentType).getSubType().toLowerCase(Locale.ROOT);
        } catch (ParseException e) {
            return null;
        }
        if (subtype.equals("jpg")) {
            subtype = "jpeg";
        }
        return INLINE_IMAGE_SUBTYPES.contains(subtype) ? subtype : null;
    }

    /**
     * The data of a part, transfer-decoded: {@link Part#getInputStream()} with a
     * guard in front of the two decoders a sender can exhaust, the one of
     * quoted-printable by soft line breaks in a row
     * ({@link SoftBreakRunInputStream}) and the one of uuencode by the length of a
     * line ({@link BoundedLineInputStream}), and with the errors of damaged data
     * made ones that hold none of it ({@link DamageInputStream}).
     */
    public static InputStream decodedStream(Part part) throws MessagingException, IOException {
        if (!(part instanceof MimePart mimePart)) {
            return part.getInputStream();
        }
        String encoding = mimePart.getEncoding();
        if ("base64".equalsIgnoreCase(encoding)) {
            return new DamageInputStream(part.getInputStream(), "base64");
        }
        boolean quotedPrintable = QUOTED_PRINTABLE.equalsIgnoreCase(encoding);
        if (!(quotedPrintable || UUENCODE.stream().anyMatch(name -> name.equalsIgnoreCase(encoding)))
                || !isDecoded(mimePart)) {
            return part.getInputStream();
        }
        InputStream encoded;
        try {
            encoded = encodedStream(mimePart);
        } catch (MessagingException e) {
            // As getInputStream() reports it, a lost connection above all.
            throw new IOException(e);
        }
        return quotedPrintable
                ? MimeUtility.decode(new SoftBreakRunInputStream(encoded), encoding)
                : new DamageInputStream(MimeUtility.decode(new BoundedLineInputStream(encoded), encoding), "uuencode");
    }

    /**
     * One of Angus's decoders, with every error of damaged data a
     * {@link DecodingException} that quotes nothing of the message, since it ends
     * up in the log: the one of base64 gives the last characters it read, and the
     * one of uuencode a part of the "begin" line.
     * <p>
     * The one of uuencode has unchecked errors too. It takes the mode out of any
     * line that starts with "begin" without looking at the length, which the word
     * alone in a text before the file is enough for, and decodes a line into a
     * buffer of the 45 bytes a real one has at most.
     */
    private static final class DamageInputStream extends FilterInputStream {
        private final String encoding;

        private DamageInputStream(InputStream decoder, String encoding) {
            super(decoder);
            this.encoding = encoding;
        }

        @Override
        public int read() throws IOException {
            try {
                return in.read();
            } catch (DecodingException | IndexOutOfBoundsException _) {
                throw damaged();
            }
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, buffer.length);
            try {
                return in.read(buffer, offset, length);
            } catch (DecodingException | IndexOutOfBoundsException _) {
                throw damaged();
            }
        }

        private DecodingException damaged() {
            return new DecodingException("Damaged " + encoding);
        }
    }

    /**
     * Counts the bytes that come through, so that a read cut short is counted too.
     */
    private static final class CountingInputStream extends FilterInputStream {
        private long count;

        private CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = in.read();
            if (b >= 0) {
                count++;
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = in.read(buffer, offset, length);
            if (n > 0) {
                count += n;
            }
            return n;
        }
    }

    /**
     * Whether the part's content is parts to descend into, and asking for it reads
     * no body (audit B1-12, B1-35). The declared type decides only that it may hold
     * parts: a text part's content is its whole body as one String.
     * <p>
     * For a part on the server the type is not enough either. Angus 2.0.5 builds
     * the parts from the structure it parsed — an {@code IMAPMultipartDataSource}
     * for a structure in multipart form, an {@code IMAPNestedMessage} for a nested
     * message with an envelope — and leaves anything else to {@code MimeMessage}'s
     * own handler over a {@link MimePartDataSource}. That one's content is the
     * whole part fetched and parsed in memory, and a server gets it by describing a
     * {@code multipart/*} in single-part form, or a {@code message/rfc822} without
     * its envelope. Such a part is a leaf: it is listed and downloaded as a file.
     * <p>
     * {@code IMAPMultipartDataSource} is itself a {@link MimePartDataSource} — it
     * extends it to implement {@link MultipartDataSource} — so the parts it holds
     * are recognized by that interface first. Testing for the superclass alone made
     * every multipart from the server a leaf, and no attachment in one could be
     * downloaded (B1-12, regressed at 1.34).
     * <p>
     * A part that is not on the server has its bytes in memory already, and its
     * content is parsed from them.
     */
    public static boolean holdsParts(Part part) throws MessagingException {
        if (!part.isMimeType("multipart/*") && !part.isMimeType("message/rfc822")) {
            return false;
        }
        if (!(part instanceof IMAPMessage) && !(part instanceof IMAPBodyPart)) {
            return true;
        }
        DataSource source = part.getDataHandler().getDataSource();
        return source instanceof MultipartDataSource || !(source instanceof MimePartDataSource);
    }

    private static boolean isMultipart(Part part) throws MessagingException {
        return part.isMimeType("multipart/*") && holdsParts(part);
    }

    /**
     * The parts a part holds, or null when there are none to be had without reading
     * it whole. The one way to {@code getContent()} here.
     */
    private static @Nullable Object contentOf(Part part) throws MessagingException, IOException {
        return holdsParts(part) ? part.getContent() : null;
    }

    /**
     * Whether {@code getInputStream()} would decode the part by its transfer
     * encoding. It does not for a part that holds parts, whatever encoding it
     * names, nor for one composed here, which has no encoded data yet. A type it
     * cannot parse does not count as one that holds parts, so the question is put
     * as Angus puts it ({@code MimeBodyPart.restrictEncoding}) and not to
     * {@code isMimeType}, which falls back to the bare type.
     */
    private static boolean isDecoded(MimePart part) throws MessagingException {
        if (!(part.getDataHandler().getDataSource() instanceof MimePartDataSource)) {
            return false;
        }
        String contentType = part.getContentType();
        if (contentType == null) {
            return true;
        }
        try {
            ContentType type = new ContentType(contentType);
            return !type.match("multipart/*") && !type.match("message/*");
        } catch (ParseException e) {
            return true;
        }
    }

    private static InputStream encodedStream(MimePart part) throws MessagingException {
        return switch (part) {
            case MimeBodyPart bodyPart -> bodyPart.getRawInputStream();
            case MimeMessage message -> message.getRawInputStream();
            default -> throw new MessagingException("Unknown kind of part: " + part.getClass().getName());
        };
    }

    /**
     * Reads up to {@code cap + 1} decoded bytes so the caller can detect (and skip)
     * a part that exceeds the cap without buffering an unbounded part into memory,
     * and charges what was read, also when it ends in an error. Data that cannot be
     * decoded is a {@link DecodingException}, so that a caller can tell it from a
     * connection lost on the way.
     */
    private static byte[] readBounded(Part part, long cap, ReadBudget budget) throws MessagingException, IOException {
        try (CountingInputStream in = new CountingInputStream(decodedStream(part))) {
            int limit = (int) Math.min(cap, Integer.MAX_VALUE - 1);
            try {
                return in.readNBytes(limit + 1);
            } finally {
                budget.charge(in.count);
            }
        } catch (IOException e) {
            if (hasUnknownEncoding(part)) {
                // Jakarta Mail reports it as a plain IOException, like a lost connection.
                throw new DecodingException(e.getMessage());
            }
            throw e;
        }
    }

    /**
     * How the message is wrapped in S/MIME or OpenPGP, from the Content-Type of its
     * top-level part and, for {@code multipart/signed}, of the signature part.
     * Reads the structure the sync already fetches (BODYSTRUCTURE), never a part's
     * bytes, and verifies or decrypts nothing.
     * <p>
     * Only the top level counts. A signed message forwarded as an attachment, or a
     * signed part a mailing list wrapped together with its footer, does not make
     * the message signed; its signature part is still left out of the attachments
     * (see {@link #isSignaturePart}).
     * <p>
     * A signed message is told by its signature part rather than by the
     * {@code protocol} parameter, so the label and the signature left out of the
     * attachments always go together: a {@code multipart/signed} whose second part
     * is of no known signature type is {@link MessageProtection#NONE} and lists
     * that part as before.
     */
    public static MessageProtection protectionOf(Part message) throws MessagingException, IOException {
        String contentType = message.getContentType();
        if (contentType == null) {
            return MessageProtection.NONE;
        }
        ContentType type;
        try {
            type = new ContentType(contentType);
        } catch (ParseException e) {
            return MessageProtection.NONE;
        }
        String baseType = type.getBaseType().toLowerCase(Locale.ROOT);
        return switch (baseType) {
            case "multipart/signed" -> contentOf(message) instanceof Multipart multipart && multipart.getCount() == 2
                    ? signatureProtection(multipart.getBodyPart(1))
                    : MessageProtection.NONE;
            case "multipart/encrypted" -> "application/pgp-encrypted".equalsIgnoreCase(type.getParameter("protocol"))
                    ? MessageProtection.OPENPGP_ENCRYPTED
                    : MessageProtection.NONE;
            case "application/pkcs7-mime", "application/x-pkcs7-mime" -> {
                String smimeType = type.getParameter("smime-type");
                yield smimeType != null && (smimeType.equalsIgnoreCase("enveloped-data")
                        || smimeType.equalsIgnoreCase("authEnveloped-data"))
                                ? MessageProtection.SMIME_ENCRYPTED
                                : MessageProtection.SMIME_OPAQUE;
            }
            default -> MessageProtection.NONE;
        };
    }

    private static MessageProtection signatureProtection(Part signature) throws MessagingException {
        if (signature.isMimeType("application/pkcs7-signature")
                || signature.isMimeType("application/x-pkcs7-signature")) {
            return MessageProtection.SMIME_SIGNED;
        }
        if (signature.isMimeType("application/pgp-signature")) {
            return MessageProtection.OPENPGP_SIGNED;
        }
        return MessageProtection.NONE;
    }

    /**
     * The signature of a {@code multipart/signed}: its second and last part, of an
     * S/MIME or OpenPGP signature type (RFC 1847, section 2.1). It is not a file
     * the sender attached but the signature over the first part, which the app does
     * not verify, so it is not listed as an attachment, at whatever depth it sits,
     * and {@link #protectionOf} labels the message instead. Before this a signed
     * message carried a paperclip and an {@code smime.p7s} nobody could use.
     */
    private static boolean isSignaturePart(Part parent, Multipart multipart, int index) throws MessagingException {
        return index == 1 && multipart.getCount() == 2 && parent.isMimeType("multipart/signed")
                && signatureProtection(multipart.getBodyPart(index)) != MessageProtection.NONE;
    }

    /** Why a part is listed. */
    private enum Listed {
        FILE,
        /** A picture the HTML of the message may show: a file only without HTML. */
        PICTURE
    }

    private record Candidate(AttachmentResponse file, Listed as) {
    }

    /** One walk over the parts of a message in search of its attachments. */
    private static final class AttachmentWalk {
        private final List<Candidate> candidates = new ArrayList<>();
        private boolean html;

        private List<AttachmentResponse> files() {
            return candidates.stream().filter(candidate -> candidate.as() == Listed.FILE || !html).map(Candidate::file)
                    .toList();
        }
    }

    /**
     * The files of a message: whatever is neither a text of the body nor part of
     * how the message is built ({@link #listedAs}). Made from the structure alone,
     * so listing a message asks the server for nothing more.
     */
    public static List<AttachmentResponse> extractAttachmentMetadata(Part part, String currentPath)
            throws MessagingException, IOException {
        if (part != null && currentPath.isEmpty() && !isMultipart(part)) {
            return isWholeMessageAttachment(part) ? List.of(mapToAttachmentResponse(part, "1")) : List.of();
        }
        AttachmentWalk walk = new AttachmentWalk();
        collectAttachments(part, currentPath, 0, true, walk);
        return walk.files();
    }

    /**
     * @param bodyRead
     *            whether {@link #extractBody} looks for texts here; where it does
     *            not, a text is a file like any other part
     */
    private static void collectAttachments(@Nullable Part part, String currentPath, int depth, boolean bodyRead,
            AttachmentWalk walk) throws MessagingException, IOException {
        if (part == null || depth > MAX_DEPTH || !isMultipart(part)) {
            return;
        }
        if (!(contentOf(part) instanceof Multipart multipart)) {
            log.warn("{} Part claims multipart but content is not; no attachments extracted.", LogCategory.SYNC);
            return;
        }
        // Asked once for all the parts, of which a small message can have thousands
        // (IMAP/SMTP audit B1-36).
        boolean related = part.isMimeType("multipart/related");
        boolean formShown = part.isMimeType("multipart/alternative") && holdsDisplayable(multipart);
        boolean read = bodyRead;
        for (int i = 0; i < multipart.getCount(); i++) {
            BodyPart bodyPart = multipart.getBodyPart(i);
            String nextPath = currentPath.isEmpty() ? String.valueOf(i + 1) : currentPath + "." + (i + 1);

            if (isSignaturePart(part, multipart, i)) {
                continue;
            }
            walk.html |= read && isBodyText(bodyPart) && bodyPart.isMimeType("text/html");
            Listed as = listedAs(bodyPart, read, isControlPart(part, i), related, formShown);
            if (as != null) {
                walk.candidates.add(new Candidate(mapToAttachmentResponse(bodyPart, nextPath), as));
            }
            collectAttachments(bodyPart, nextPath, depth + 1, read, walk);
            if (related && (isBodyText(bodyPart) || isMultipart(bodyPart))) {
                // The body takes one text of a multipart/related.
                read = false;
            }
        }
    }

    /**
     * How a part of a multipart is listed, or null for one that is not. Mail sends
     * files without a name or a {@code Content-Disposition}, and a part no rule
     * claims would be neither read nor listed, so the user would not know it came.
     *
     * <p>
     * Left out are a text of the body, another form of a text already shown
     * ({@code multipart/alternative}; an invitation is not one, since the app shows
     * none), the control parts of {@link #isControlPart}, and a picture with a
     * {@code Content-ID} or in a {@code multipart/related} when the message has
     * HTML to name it. A name or an attachment disposition lists even those. A
     * multipart is left out for the parts in it, so one that came without any
     * ({@link #holdsParts}) is a file, in the place of a control part too.
     *
     * @param control
     *            whether the part is in the place of one of {@link #isControlPart}
     * @param related
     *            whether it is in a {@code multipart/related}
     * @param formShown
     *            whether it is in a {@code multipart/alternative} that has a form
     *            the app shows
     */
    private static @Nullable Listed listedAs(Part part, boolean bodyRead, boolean control, boolean related,
            boolean formShown) throws MessagingException {
        if (isListedByItself(part) || part.isMimeType("message/rfc822")) {
            return Listed.FILE;
        }
        if (isMultipart(part) || (control && !part.isMimeType("multipart/*"))) {
            return null;
        }
        if (isBodyText(part)) {
            return bodyRead ? null : Listed.FILE;
        }
        if (part.isMimeType("image/*") && (related || hasContentId(part))) {
            return Listed.PICTURE;
        }
        if (formShown && part.isMimeType("text/*")) {
            return part.isMimeType("text/calendar") ? Listed.FILE : null;
        }
        return Listed.FILE;
    }

    /** Whether the sender marked the part as a file, wherever it stands. */
    private static boolean isListedByItself(Part part) throws MessagingException {
        return part.getFileName() != null || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition());
    }

    private static boolean hasContentId(Part part) throws MessagingException {
        String id = contentId(part);
        return id != null && !id.isBlank();
    }

    /**
     * Read through {@code getContentID()}, which a part on the server answers from
     * the structure; {@code getHeader} would fetch the headers of the part.
     */
    private static @Nullable String contentId(Part part) throws MessagingException {
        return part instanceof MimePart mimePart ? mimePart.getContentID() : null;
    }

    /**
     * A part that serves the mail program and holds nothing of the sender's: the
     * version part of a {@code multipart/encrypted} (RFC 1847, section 2.2) and the
     * machine-readable half of a {@code multipart/report} (RFC 6522), whose first
     * part says the same in words.
     */
    private static boolean isControlPart(Part parent, int index) throws MessagingException {
        return (index == 0 && parent.isMimeType("multipart/encrypted"))
                || (index == 1 && parent.isMimeType("multipart/report"));
    }

    private static boolean holdsDisplayable(Multipart multipart) throws MessagingException {
        for (int i = 0; i < multipart.getCount(); i++) {
            Part part = multipart.getBodyPart(i);
            if (isBodyText(part) || isMultipart(part)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a message that is one part, not a multipart, is itself a file. Its
     * text is shown as the body ({@link #readWholeBody}) and listed only when the
     * sender marked it as a file. A message it encapsulates is shown and listed,
     * since the files in it are reached no other way.
     */
    private static boolean isWholeMessageAttachment(Part message) throws MessagingException {
        String disposition = message.getDisposition();
        return Part.ATTACHMENT.equalsIgnoreCase(disposition) || !isDisplayableType(message)
                || (message.getFileName() != null && Part.INLINE.equalsIgnoreCase(disposition));
    }

    private static AttachmentResponse mapToAttachmentResponse(Part part, String path) throws MessagingException {
        String fileName = "unnamed" + extensionOf(part);
        try {
            String rawName = part.getFileName();
            if (rawName != null) {
                fileName = MimeUtility.decodeText(rawName);
            }
        } catch (UnsupportedEncodingException e) {
            log.warn("{} File name decoding error at path {}: {}", LogCategory.ATTACHMENT, path, e.getMessage());
        }

        String contentType = "application/octet-stream";
        if (part.getContentType() != null) {
            // Only the media type before the first ';' matters; limit 2 skips
            // splitting the parameter list.
            contentType = part.getContentType().split(";", 2)[0].toLowerCase(Locale.ROOT).trim();
        }

        return new AttachmentResponse(path, fileName, contentType, fileSize(part));
    }

    /**
     * The size of the file a part carries. The server gives the size of the part as
     * sent, and base64 makes a file longer by more than a third: a file of 232 kB
     * was listed with 318. It is sent in lines of 76 characters, which hold 57
     * bytes, so the size follows from the structure alone, up to two bytes of
     * padding over. Of quoted-printable it cannot be told, and the other encodings
     * send the file as it is.
     */
    private static long fileSize(Part part) throws MessagingException {
        long sent = Math.max(0, part.getSize());
        String encoding = part instanceof MimePart mimePart ? mimePart.getEncoding() : null;
        if (encoding == null || !"base64".equalsIgnoreCase(encoding.trim())) {
            return sent;
        }
        long lines = sent / 78;
        long lastLine = Math.min(76, sent % 78);
        return lines * 57 + lastLine * 3 / 4;
    }

    /**
     * Extension for a part sent without a name, so that the saved file opens: the
     * kinds {@link #listedAs} lists most often without one.
     */
    private static String extensionOf(Part part) throws MessagingException {
        if (part.isMimeType("message/rfc822")) {
            return ".eml";
        }
        if (part.isMimeType("text/calendar")) {
            return ".ics";
        }
        if (part.isMimeType("text/html")) {
            return ".html";
        }
        if (part.isMimeType("text/plain") || part.isMimeType("text/rfc822-headers")) {
            return ".txt";
        }
        if (part.isMimeType("application/pdf")) {
            return ".pdf";
        }
        String image = part.isMimeType("image/*") ? inlineImageSubtype(part) : null;
        return image == null ? "" : "." + image;
    }

    public static boolean hasAttachments(Part part) throws MessagingException, IOException {
        return !extractAttachmentMetadata(part, "").isEmpty();
    }
}
