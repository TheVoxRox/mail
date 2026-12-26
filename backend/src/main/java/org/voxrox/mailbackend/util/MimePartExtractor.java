package org.voxrox.mailbackend.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.mail.*;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.MimePart;
import jakarta.mail.internet.MimeUtility;
import jakarta.mail.internet.ParseException;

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
     * the stored body HTML, so these caps bound how much that adds to the SQLite
     * content column: an image over the per-image cap — or one that would push a
     * message past the per-message total — is simply not inlined, and its <img> is
     * then dropped by the sanitizer. Constants for now; promote to config if a
     * tunable is ever needed.
     */
    private static final long MAX_INLINE_IMAGE_BYTES = 2L * 1024 * 1024;
    private static final long MAX_TOTAL_INLINE_BYTES = 8L * 1024 * 1024;

    /*
     * Body budget (IMAP/SMTP audit finding B1-1). The selected text part is read
     * through the same bounded stream as inline images, so a hostile server
     * declaring a multi-hundred-MB body cannot exhaust the heap: a part over the
     * cap yields ExtractedBody.oversize and the caller serves a placeholder instead
     * of the content. The texts of one body share the cap, and their number is
     * bounded too, since each is a round trip to the server.
     */
    private static final long MAX_BODY_BYTES = 8L * 1024 * 1024;
    private static final int MAX_BODY_TEXTS = 100;

    /**
     * Raster image subtypes safe to inline. SVG is excluded — it can carry script.
     */
    private static final Set<String> INLINE_IMAGE_SUBTYPES = Set.of("gif", "png", "jpeg", "webp", "bmp");

    /** The transfer encodings Jakarta Mail decodes. */
    private static final Set<String> KNOWN_ENCODINGS = Set.of("7bit", "8bit", "binary", "quoted-printable", "base64",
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
     * (audit B1-1); {@code texts} is then intentionally empty and the caller
     * substitutes a placeholder.
     */
    public record ExtractedBody(List<BodyText> texts, boolean oversize) {
        public ExtractedBody {
            texts = List.copyOf(texts);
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
        ReadBody body = readWholeBody(message, 0, MAX_BODY_BYTES);
        return new ExtractedBody(body.texts(), body.oversize());
    }

    /**
     * The body of a message as a whole, the outer one or one it encapsulates. A
     * text that is the entire message is its body whatever its headers call it: the
     * message holds nothing else to show.
     */
    private static ReadBody readWholeBody(@Nullable Part message, int depth, long cap)
            throws MessagingException, IOException {
        if (message != null && isDisplayableType(message)) {
            return readBodyText(message, cap);
        }
        return readBody(message, depth, cap);
    }

    private static ReadBody readBody(@Nullable Part part, int depth, long cap) throws MessagingException, IOException {
        if (part == null || depth > MAX_DEPTH) {
            if (depth > MAX_DEPTH) {
                log.warn("{} Maximum MIME recursion depth exceeded.", LogCategory.SYNC);
            }
            return ReadBody.EMPTY;
        }

        if (isBodyText(part)) {
            return readBodyText(part, cap);
        }

        if (part.isMimeType("message/rfc822")) {
            return part.getContent() instanceof Part nested ? readWholeBody(nested, depth + 1, cap) : ReadBody.EMPTY;
        }

        if (part.isMimeType("multipart/*")) {
            if (!(part.getContent() instanceof Multipart multipart)) {
                // Malformed message: the Content-Type claims multipart but the body
                // is not (JavaMail hands back the raw String). Degrade to no text
                // rather than letting a ClassCastException escape the parser.
                log.warn("{} Part claims multipart but content is not; no text extracted.", LogCategory.SYNC);
                return ReadBody.EMPTY;
            }
            if (part.isMimeType("multipart/alternative")) {
                return selectAlternative(multipart, depth, cap);
            }
            // The rest of a multipart/related is what its first part refers to.
            return readTexts(multipart, depth, cap, part.isMimeType("multipart/related"));
        }
        return ReadBody.EMPTY;
    }

    /**
     * Joins the texts of a multipart in their order. A message in it is one of its
     * attachments ({@link #isAttachment}), so its body is read only when the
     * multipart has no text of its own, as in a message forwarded without a word.
     *
     * <p>
     * The first text decides as it did when it was the only one read: over the cap
     * it makes the body oversize, and an error in it is the caller's. A later text
     * must not cost the reader the ones before it, so one that no longer fits in
     * the budget or cannot be decoded is left out and logged. Any other error still
     * fails the read, a lost connection above all: the body is stored once read,
     * and a text missing for that reason would stay missing.
     */
    private static ReadBody readTexts(Multipart multipart, int depth, long cap, boolean firstOnly)
            throws MessagingException, IOException {
        List<BodyText> texts = new ArrayList<>();
        long bytes = 0;
        Part firstMessage = null;
        for (int i = 0; i < multipart.getCount(); i++) {
            Part child = multipart.getBodyPart(i);
            if (child.isMimeType("message/rfc822")) {
                firstMessage = firstMessage == null ? child : firstMessage;
                continue;
            }
            if (texts.size() >= MAX_BODY_TEXTS) {
                log.warn("{} More than {} texts in one body; the rest is left out.", LogCategory.SYNC, MAX_BODY_TEXTS);
                break;
            }
            ReadBody read;
            try {
                read = readBody(child, depth + 1, cap - bytes);
            } catch (DecodingException e) {
                if (texts.isEmpty()) {
                    throw e;
                }
                log.warn("{} A later text of the body cannot be decoded and is left out: {}", LogCategory.SYNC,
                        e.getMessage());
                continue;
            }
            if (read.oversize()) {
                if (texts.isEmpty()) {
                    return ReadBody.OVERSIZE;
                }
                log.warn("{} A later text does not fit in the body budget and is left out.", LogCategory.SYNC);
                continue;
            }
            texts.addAll(read.texts());
            bytes += read.bytes();
            if (firstOnly && !texts.isEmpty()) {
                break;
            }
        }
        if (texts.isEmpty() && firstMessage != null) {
            return readBody(firstMessage, depth + 1, cap);
        }
        return new ReadBody(texts, bytes, false);
    }

    /**
     * Picks the body from a {@code multipart/alternative}: the richest renderable
     * part wins. A rich alternative is {@code text/html} or a nested multipart
     * (typically {@code multipart/related} = HTML plus inline images, the Apple
     * Mail layout); {@code text/plain} is kept as the fallback. Deliberately
     * order-agnostic: an oversized (B1-1) rich part falls back to a plain-text
     * sibling that fits whether or not the sender emitted plain-first (RFC 2046
     * recommends it, hostile or sloppy senders do not comply), and the oversize
     * marker survives only when no sibling is displayable.
     */
    private static ReadBody selectAlternative(Multipart multipart, int depth, long cap)
            throws MessagingException, IOException {
        ReadBody textFallback = null;
        ReadBody oversizeRich = null;
        for (int i = 0; i < multipart.getCount(); i++) {
            Part bodyPart = multipart.getBodyPart(i);
            if (bodyPart.isMimeType("text/plain")) {
                if (isBodyText(bodyPart)) {
                    textFallback = readBody(bodyPart, depth + 1, cap);
                }
            } else if (isBodyText(bodyPart) || bodyPart.isMimeType("multipart/*")) {
                ReadBody rich = readBody(bodyPart, depth + 1, cap);
                if (rich.oversize()) {
                    oversizeRich = rich;
                } else if (!rich.texts().isEmpty()) {
                    return rich;
                }
            }
        }
        if (textFallback != null && !textFallback.texts().isEmpty()) {
            return textFallback;
        }
        if (oversizeRich != null) {
            return oversizeRich;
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
     * of {@link #MAX_BODY_BYTES} (audit B1-1) — {@code getContent()} would buffer
     * the entire, attacker-sized part on the heap. Charset decoding happens here
     * for the same reason; unlike {@code getContent()}, an unknown charset degrades
     * to a UTF-8 decode with replacement characters instead of failing the message.
     */
    private static ReadBody readBodyText(Part part, long cap) throws MessagingException, IOException {
        byte[] bytes;
        try {
            bytes = readBounded(part, cap);
        } catch (IOException e) {
            if (hasUnknownEncoding(part)) {
                // Jakarta Mail reports it as a plain IOException, like a lost connection.
                throw new DecodingException(e.getMessage());
            }
            throw e;
        }
        if (bytes.length > cap) {
            log.warn("{} Text body part exceeds the {} bytes left for it; returning the oversize marker.",
                    LogCategory.SYNC, cap);
            return ReadBody.OVERSIZE;
        }
        String text = new String(bytes, charsetOf(part));
        // Apple Mail puts an empty line between two pictures as a text of its own.
        return text.isBlank()
                ? ReadBody.EMPTY
                : new ReadBody(List.of(new BodyText(text, part.isMimeType("text/html"))), bytes.length, false);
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
     * this adds to the stored body.
     */
    public static Map<String, String> collectInlineImages(Part part, Set<String> referencedCids)
            throws MessagingException, IOException {
        if (referencedCids.isEmpty()) {
            return Map.of();
        }
        Map<String, String> images = new HashMap<>();
        collectInlineImagesInternal(part, 0, images, referencedCids, new long[]{MAX_TOTAL_INLINE_BYTES});
        return images;
    }

    private static void collectInlineImagesInternal(Part part, int depth, Map<String, String> images,
            Set<String> referencedCids, long[] remaining) throws MessagingException, IOException {
        if (part == null || depth > MAX_DEPTH) {
            return;
        }
        if (part.isMimeType("multipart/*")) {
            if (part.getContent() instanceof Multipart multipart) {
                for (int i = 0; i < multipart.getCount(); i++) {
                    collectInlineImagesInternal(multipart.getBodyPart(i), depth + 1, images, referencedCids, remaining);
                }
            }
            return;
        }
        if (part.isMimeType("message/rfc822")) {
            if (part.getContent() instanceof Part nested) {
                collectInlineImagesInternal(nested, depth + 1, images, referencedCids, remaining);
            }
            return;
        }
        if (part.isMimeType("image/*")) {
            inlineImageIfSafe(part, images, referencedCids, remaining);
        }
    }

    private static void inlineImageIfSafe(Part part, Map<String, String> images, Set<String> referencedCids,
            long[] remaining) throws MessagingException, IOException {
        String cid = contentIdKey(part);
        if (cid == null || !referencedCids.contains(cid) || images.containsKey(cid) || remaining[0] <= 0) {
            return;
        }
        String subtype = inlineImageSubtype(part);
        if (subtype == null) {
            return;
        }
        long perImageCap = Math.min(MAX_INLINE_IMAGE_BYTES, remaining[0]);
        byte[] bytes = readBounded(part, perImageCap);
        if (bytes.length > perImageCap) {
            log.debug("{} Skipped oversized inline image cid={}", LogCategory.SYNC, cid);
            return;
        }
        remaining[0] -= bytes.length;
        images.put(cid, "data:image/" + subtype + ";base64," + Base64.getEncoder().encodeToString(bytes));
    }

    private static @Nullable String contentIdKey(Part part) throws MessagingException {
        String[] header = part.getHeader("Content-ID");
        if (header == null || header.length == 0 || header[0] == null) {
            return null;
        }
        String id = header[0].trim();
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
     * Reads up to {@code cap + 1} decoded bytes so the caller can detect (and skip)
     * a part that exceeds the cap without buffering an unbounded part into memory.
     */
    private static byte[] readBounded(Part part, long cap) throws MessagingException, IOException {
        try (InputStream in = part.getInputStream()) {
            int limit = (int) Math.min(cap, Integer.MAX_VALUE - 1);
            return in.readNBytes(limit + 1);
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
            case "multipart/signed" -> message.getContent() instanceof Multipart multipart && multipart.getCount() == 2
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

    public static List<AttachmentResponse> extractAttachmentMetadata(Part part, String currentPath)
            throws MessagingException, IOException {
        return extractAttachmentMetadataInternal(part, currentPath, 0);
    }

    private static List<AttachmentResponse> extractAttachmentMetadataInternal(Part part, String currentPath, int depth)
            throws MessagingException, IOException {
        List<AttachmentResponse> attachments = new ArrayList<>();
        if (part == null || depth > MAX_DEPTH) {
            return attachments;
        }

        if (part.isMimeType("multipart/*")) {
            if (!(part.getContent() instanceof Multipart multipart)) {
                log.warn("{} Part claims multipart but content is not; no attachments extracted.", LogCategory.SYNC);
                return attachments;
            }
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart bodyPart = multipart.getBodyPart(i);
                String nextPath = currentPath.isEmpty() ? String.valueOf(i + 1) : currentPath + "." + (i + 1);

                if (isSignaturePart(part, multipart, i)) {
                    continue;
                }
                if (isAttachment(part, multipart, i)) {
                    attachments.add(mapToAttachmentResponse(bodyPart, nextPath));
                }

                if (bodyPart.isMimeType("multipart/*") || bodyPart.isMimeType("message/rfc822")) {
                    attachments.addAll(extractAttachmentMetadataInternal(bodyPart, nextPath, depth + 1));
                }
            }
        } else if (currentPath.isEmpty() && isWholeMessageAttachment(part)) {
            attachments.add(mapToAttachmentResponse(part, "1"));
        }
        return attachments;
    }

    /**
     * Whether a part of a multipart is listed as an attachment: whatever is neither
     * a text of the body nor part of how the message is built. Mail sends files
     * without a name or a {@code Content-Disposition}, and a part no rule claims
     * would be neither read nor listed, so the user would not know it came.
     *
     * <p>
     * Left out are the parts the message itself uses: a picture with a
     * {@code Content-ID} or in a {@code multipart/related}, which the HTML names,
     * another form of a text already shown ({@code multipart/alternative}), and the
     * control parts of {@link #isControlPart}. A name or an attachment disposition
     * lists even those.
     */
    private static boolean isAttachment(Part parent, Multipart multipart, int index) throws MessagingException {
        Part part = multipart.getBodyPart(index);
        if (part.getFileName() != null || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            return true;
        }
        if (part.isMimeType("message/rfc822")) {
            return true;
        }
        if (part.isMimeType("multipart/*") || isBodyText(part) || isControlPart(parent, index)) {
            return false;
        }
        if (parent.isMimeType("multipart/alternative")) {
            return !holdsDisplayable(multipart);
        }
        return !parent.isMimeType("multipart/related") && contentIdKey(part) == null;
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
            if (isBodyText(part) || part.isMimeType("multipart/*")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a message that is one part, not a multipart, is itself a file. Its
     * text is shown as the body ({@link #readWholeBody}) and listed only when the
     * sender marked it as a file; a message it encapsulates is shown the same way.
     */
    private static boolean isWholeMessageAttachment(Part message) throws MessagingException {
        String disposition = message.getDisposition();
        if (Part.ATTACHMENT.equalsIgnoreCase(disposition)) {
            return true;
        }
        if (isDisplayableType(message)) {
            return message.getFileName() != null && Part.INLINE.equalsIgnoreCase(disposition);
        }
        return message.getFileName() != null || !message.isMimeType("message/rfc822");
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

        long size = part.getSize();
        if (size < 0) {
            size = 0;
        }

        return new AttachmentResponse(path, fileName, contentType, size);
    }

    /**
     * Extension for a part sent without a name, so that the saved file opens: the
     * kinds {@link #isAttachment} lists most often without one.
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
        if (part.isMimeType("text/plain")) {
            return ".txt";
        }
        return part.isMimeType("application/pdf") ? ".pdf" : "";
    }

    public static boolean hasAttachments(Part part) throws MessagingException, IOException {
        return hasAttachmentsInternal(part, 0);
    }

    private static boolean hasAttachmentsInternal(Part part, int depth) throws MessagingException, IOException {
        if (part == null || depth > MAX_DEPTH) {
            return false;
        }
        if (part.isMimeType("multipart/*")) {
            if (!(part.getContent() instanceof Multipart multipart)) {
                log.warn("{} Part claims multipart but content is not; treating as no attachments.", LogCategory.SYNC);
                return false;
            }
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart bodyPart = multipart.getBodyPart(i);
                if (isSignaturePart(part, multipart, i)) {
                    continue;
                }
                if (isAttachment(part, multipart, i)) {
                    return true;
                }
                if (bodyPart.isMimeType("multipart/*") && hasAttachmentsInternal(bodyPart, depth + 1)) {
                    return true;
                }
            }
            return false;
        }
        return isWholeMessageAttachment(part);
    }
}
