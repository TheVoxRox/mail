package org.voxrox.mailbackend.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.voxrox.mailbackend.util.ExtractedBodies.isHtml;
import static org.voxrox.mailbackend.util.ExtractedBodies.textOf;

import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

import jakarta.activation.DataHandler;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Robustness tests for {@link MimePartExtractor} against malformed MIME — the
 * input comes straight from arbitrary IMAP servers, so a part whose
 * Content-Type claims {@code multipart/*} while the body is not actually a
 * {@link jakarta.mail.Multipart} (JavaMail then hands back the raw String) must
 * degrade gracefully, not throw a ClassCastException that breaks the message
 * list.
 */
class MimePartExtractorTest {

    private static Part malformedMultipart() throws Exception {
        Part part = mock(Part.class);
        when(part.isMimeType("multipart/*")).thenReturn(true);
        lenient().when(part.isMimeType("text/plain")).thenReturn(false);
        lenient().when(part.isMimeType("text/html")).thenReturn(false);
        lenient().when(part.isMimeType("message/rfc822")).thenReturn(false);
        when(part.getContent()).thenReturn("--b\r\nthis is not a real multipart body");
        return part;
    }

    @Test
    @DisplayName("extractBody degrades to empty when a 'multipart' body is not a Multipart")
    void extractBodyHandlesMalformedMultipart() throws Exception {
        assertThat(textOf(MimePartExtractor.extractBody(malformedMultipart()))).isEmpty();
    }

    @Test
    @DisplayName("extractAttachmentMetadata returns empty for a malformed multipart")
    void extractAttachmentMetadataHandlesMalformedMultipart() throws Exception {
        assertThat(MimePartExtractor.extractAttachmentMetadata(malformedMultipart(), "")).isEmpty();
    }

    @Test
    @DisplayName("hasAttachments returns false for a malformed multipart")
    void hasAttachmentsHandlesMalformedMultipart() throws Exception {
        assertThat(MimePartExtractor.hasAttachments(malformedMultipart())).isFalse();
    }

    /**
     * A message as it came, with a file of {@code length} bytes sent in
     * {@code encoding}.
     */
    private static long listedSize(int length, String encoding) throws Exception {
        byte[] file = new byte[length];
        Arrays.fill(file, (byte) 'a');
        String sent = "base64".equalsIgnoreCase(encoding)
                ? Base64.getMimeEncoder().encodeToString(file)
                : new String(file, StandardCharsets.US_ASCII);
        String raw = "Content-Type: multipart/mixed; boundary=b\r\n\r\n--b\r\nContent-Type: text/plain\r\n\r\nText\r\n"
                + "--b\r\nContent-Type: application/pdf; name=a.pdf\r\nContent-Transfer-Encoding: " + encoding
                + "\r\nContent-Disposition: attachment; filename=a.pdf\r\n\r\n" + sent + "\r\n--b--\r\n";
        MimeMessage message = new MimeMessage(null, new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));
        return MimePartExtractor.extractAttachmentMetadata(message, "").getFirst().size();
    }

    @Test
    @DisplayName("a file sent in base64 is listed with its own size, not with the longer one it was sent in")
    void base64AttachmentIsListedWithTheSizeOfTheFile() throws Exception {
        for (int length : new int[]{0, 1, 2, 3, 56, 57, 58, 114, 115, 1000, 232_455}) {
            assertThat(listedSize(length, "base64")).as("%d bytes", length).isBetween((long) length, length + 2L);
        }
        assertThat(listedSize(5700, "BASE64")).isEqualTo(5700);
    }

    @Test
    @DisplayName("a file sent as it is keeps the size the server gives")
    void attachmentSentAsItIsKeepsItsSize() throws Exception {
        assertThat(listedSize(5700, "7bit")).isEqualTo(5700);
        assertThat(listedSize(5700, "binary")).isEqualTo(5700);
    }

    /**
     * A mocked text part serving {@code bytes} through {@code getInputStream()} —
     * the path {@link MimePartExtractor} reads bodies through since the B1-1
     * bounded-fetch fix.
     */
    private static Part textPart(String mimeType, String contentType, byte[] bytes) throws Exception {
        Part part = mock(Part.class);
        lenient().when(part.isMimeType("text/plain")).thenReturn("text/plain".equals(mimeType));
        lenient().when(part.isMimeType("text/html")).thenReturn("text/html".equals(mimeType));
        when(part.getFileName()).thenReturn(null);
        when(part.getInputStream()).thenReturn(new ByteArrayInputStream(bytes));
        lenient().when(part.getContentType()).thenReturn(contentType);
        return part;
    }

    @Test
    @DisplayName("extractBody reads the body of a plain-text part")
    void extractBodyReadsPlainText() throws Exception {
        Part part = textPart("text/plain", "text/plain; charset=utf-8", "hello world".getBytes(StandardCharsets.UTF_8));

        assertThat(textOf(MimePartExtractor.extractBody(part))).isEqualTo("hello world");
    }

    @Test
    @DisplayName("extractBody reports isHtml=false for a text/plain part")
    void extractBodyFlagsPlainText() throws Exception {
        Part part = textPart("text/plain", "text/plain; charset=utf-8", "a<b and c>d".getBytes(StandardCharsets.UTF_8));

        MimePartExtractor.ExtractedBody body = MimePartExtractor.extractBody(part);
        assertThat(isHtml(body)).isFalse();
        assertThat(textOf(body)).isEqualTo("a<b and c>d");
    }

    @Test
    @DisplayName("extractBody reports isHtml=true for a text/html part")
    void extractBodyFlagsHtml() throws Exception {
        Part part = textPart("text/html", "text/html; charset=utf-8", "<p>hi</p>".getBytes(StandardCharsets.UTF_8));

        MimePartExtractor.ExtractedBody body = MimePartExtractor.extractBody(part);
        assertThat(isHtml(body)).isTrue();
        assertThat(textOf(body)).isEqualTo("<p>hi</p>");
    }

    @Test
    @DisplayName("extractBody decodes the charset declared by the part")
    void extractBodyDecodesDeclaredCharset() throws Exception {
        String czech = "Příliš žluťoučký kůň";
        Part part = textPart("text/plain", "text/plain; charset=iso-8859-2",
                czech.getBytes(Charset.forName("ISO-8859-2")));

        assertThat(textOf(MimePartExtractor.extractBody(part))).isEqualTo(czech);
    }

    @Test
    @DisplayName("extractBody degrades an unknown charset to a UTF-8 decode instead of failing")
    void extractBodyDefaultsToUtf8OnUnknownCharset() throws Exception {
        Part part = textPart("text/plain", "text/plain; charset=x-no-such-charset",
                "héllo".getBytes(StandardCharsets.UTF_8));

        assertThat(textOf(MimePartExtractor.extractBody(part))).isEqualTo("héllo");
    }

    @Test
    @DisplayName("extractBody returns the oversize marker for a body over the byte cap (B1-1)")
    void extractBodyReturnsOversizeMarkerForHugeBody() throws Exception {
        byte[] huge = new byte[8 * 1024 * 1024 + 1]; // just over the 8 MiB body cap
        Arrays.fill(huge, (byte) 'x');
        Part part = textPart("text/plain", "text/plain; charset=utf-8", huge);

        MimePartExtractor.ExtractedBody body = MimePartExtractor.extractBody(part);
        assertThat(body.oversize()).isTrue();
        assertThat(textOf(body)).isEmpty();
    }

    @Test
    @DisplayName("extractBody falls back to the plain alternative when the HTML one is oversized (B1-1)")
    void extractBodyFallsBackToPlainWhenHtmlAlternativeOversized() throws Exception {
        MimeBodyPart plain = new MimeBodyPart();
        plain.setText("plain body", "utf-8");
        MimeBodyPart html = new MimeBodyPart();
        html.setContent("<p>" + "x".repeat(8 * 1024 * 1024) + "</p>", "text/html; charset=utf-8");

        MimeMultipart alternative = new MimeMultipart("alternative");
        alternative.addBodyPart(plain);
        alternative.addBodyPart(html);

        MimeMessage message = new MimeMessage((Session) null);
        message.setContent(alternative);
        message.saveChanges();

        MimePartExtractor.ExtractedBody body = MimePartExtractor.extractBody(message);
        assertThat(body.oversize()).isFalse();
        assertThat(isHtml(body)).isFalse();
        assertThat(textOf(body)).isEqualTo("plain body");
    }

    @Test
    @DisplayName("extractBody falls back to plain even when the oversized HTML precedes it (non-RFC order)")
    void extractBodyFallsBackToPlainWhenOversizedHtmlComesFirst() throws Exception {
        MimeBodyPart html = new MimeBodyPart();
        html.setContent("<p>" + "x".repeat(8 * 1024 * 1024) + "</p>", "text/html; charset=utf-8");
        MimeBodyPart plain = new MimeBodyPart();
        plain.setText("plain body", "utf-8");

        MimeMultipart alternative = new MimeMultipart("alternative");
        alternative.addBodyPart(html); // hostile/sloppy sender: html first
        alternative.addBodyPart(plain);

        MimeMessage message = new MimeMessage((Session) null);
        message.setContent(alternative);
        message.saveChanges();

        MimePartExtractor.ExtractedBody body = MimePartExtractor.extractBody(message);
        assertThat(body.oversize()).isFalse();
        assertThat(textOf(body)).isEqualTo("plain body");
    }

    @Test
    @DisplayName("extractBody renders a multipart/related alternative (Apple Mail layout) as HTML")
    void extractBodyPicksRelatedHtmlAlternative() throws Exception {
        MimeBodyPart plain = new MimeBodyPart();
        plain.setText("plain body", "utf-8");

        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setContent("<p>rich body</p><img src=\"cid:logo\">", "text/html; charset=utf-8");
        MimeBodyPart imagePart = new MimeBodyPart();
        imagePart.setDataHandler(
                new DataHandler(new ByteArrayDataSource(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47}, "image/png")));
        imagePart.setHeader("Content-ID", "<logo>");
        MimeMultipart related = new MimeMultipart("related");
        related.addBodyPart(htmlPart);
        related.addBodyPart(imagePart);
        MimeBodyPart relatedWrapper = new MimeBodyPart();
        relatedWrapper.setContent(related);

        MimeMultipart alternative = new MimeMultipart("alternative");
        alternative.addBodyPart(plain);
        alternative.addBodyPart(relatedWrapper);

        MimeMessage message = new MimeMessage((Session) null);
        message.setContent(alternative);
        message.saveChanges();

        MimePartExtractor.ExtractedBody body = MimePartExtractor.extractBody(message);
        assertThat(isHtml(body)).isTrue();
        assertThat(textOf(body)).contains("<p>rich body</p>");
    }

    @Test
    @DisplayName("extractBody prefers the text/html alternative and flags it as HTML")
    void extractBodyPrefersHtmlAlternative() throws Exception {
        MimeBodyPart plain = new MimeBodyPart();
        plain.setText("plain body", "utf-8");
        MimeBodyPart html = new MimeBodyPart();
        html.setContent("<p>html body</p>", "text/html; charset=utf-8");

        MimeMultipart alternative = new MimeMultipart("alternative");
        alternative.addBodyPart(plain);
        alternative.addBodyPart(html);

        MimeMessage message = new MimeMessage((Session) null);
        message.setContent(alternative);
        message.saveChanges();

        MimePartExtractor.ExtractedBody body = MimePartExtractor.extractBody(message);
        assertThat(isHtml(body)).isTrue();
        assertThat(textOf(body)).contains("<p>html body</p>");
    }

    private static MimeMessage relatedMessage(byte[] imageBytes, String imageType, String contentId) throws Exception {
        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setContent("<p>hi</p><img src=\"cid:logo\">", "text/html; charset=utf-8");

        MimeBodyPart imagePart = new MimeBodyPart();
        imagePart.setDataHandler(new DataHandler(new ByteArrayDataSource(imageBytes, imageType)));
        imagePart.setHeader("Content-ID", contentId);

        MimeMultipart related = new MimeMultipart("related");
        related.addBodyPart(htmlPart);
        related.addBodyPart(imagePart);

        MimeMessage message = new MimeMessage((Session) null);
        message.setContent(related);
        // Finalize part headers (Content-Type from the DataHandler) so isMimeType /
        // getContentType see them, exactly as a message parsed off the wire would.
        message.saveChanges();
        return message;
    }

    @Test
    @DisplayName("collectInlineImages inlines a cid: raster image as a data: URI")
    void collectInlineImagesInlinesRaster() throws Exception {
        byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

        Map<String, String> images = MimePartExtractor
                .collectInlineImages(relatedMessage(png, "image/png", "<logo>"), Set.of("logo")).images();

        assertThat(images).containsKey("logo");
        String uri = images.get("logo");
        assertThat(uri).startsWith("data:image/png;base64,");
        byte[] decoded = Base64.getDecoder().decode(uri.substring("data:image/png;base64,".length()));
        assertThat(decoded).isEqualTo(png);
    }

    @Test
    @DisplayName("collectInlineImages never inlines SVG (it can carry script)")
    void collectInlineImagesRejectsSvg() throws Exception {
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8);

        assertThat(MimePartExtractor.collectInlineImages(relatedMessage(svg, "image/svg+xml", "<logo>"), Set.of("logo"))
                .images()).isEmpty();
    }

    @Test
    @DisplayName("collectInlineImages skips an image over the per-image size cap")
    void collectInlineImagesSkipsOversized() throws Exception {
        byte[] tooBig = new byte[2 * 1024 * 1024 + 1]; // just over the 2 MiB per-image cap

        assertThat(MimePartExtractor.collectInlineImages(relatedMessage(tooBig, "image/png", "<logo>"), Set.of("logo"))
                .images()).isEmpty();
    }

    @Test
    @DisplayName("collectInlineImages ignores an inline image the body does not reference")
    void collectInlineImagesSkipsUnreferenced() throws Exception {
        byte[] png = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

        // The part's Content-ID is <logo>, but the body references only cid:other.
        assertThat(MimePartExtractor.collectInlineImages(relatedMessage(png, "image/png", "<logo>"), Set.of("other"))
                .images()).isEmpty();
    }
}
