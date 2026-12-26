package org.voxrox.mailbackend.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.voxrox.mailbackend.feature.mail.dto.AttachmentResponse;
import org.voxrox.mailbackend.util.MimePartExtractor.BodyText;

/**
 * Every part of a message is either read as its body or listed as an
 * attachment. The two walks of {@link MimePartExtractor} used to decide that
 * each by its own rule, and what neither claimed was lost in silence.
 */
class MimePartExtractorLeavesNothingOutTest {

    private static MimeMessage parse(String raw) throws Exception {
        String wire = ("From: jan.novak@example.com\nTo: eva@example.com\nSubject: x\n" + raw).replace("\n", "\r\n");
        return new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(wire.getBytes(StandardCharsets.UTF_8)));
    }

    /** A message of the given multipart type; each part is headers and content. */
    private static MimeMessage multipart(String subtype, String... parts) throws Exception {
        StringBuilder raw = new StringBuilder("Content-Type: multipart/" + subtype + "; boundary=\"b\"\n\n");
        for (String part : parts) {
            raw.append("--b\n").append(part).append('\n');
        }
        return parse(raw.append("--b--\n").toString());
    }

    private static List<String> textsOf(MimeMessage message) throws Exception {
        return MimePartExtractor.extractBody(message).texts().stream().map(BodyText::text).map(String::strip).toList();
    }

    private static List<String> filesOf(MimeMessage message) throws Exception {
        List<String> files = MimePartExtractor.extractAttachmentMetadata(message, "").stream()
                .map(AttachmentResponse::fileName).toList();
        assertThat(MimePartExtractor.hasAttachments(message)).isEqualTo(!files.isEmpty());
        return files;
    }

    @Nested
    @DisplayName("The body holds every text shown in line")
    class Body {

        @Test
        @DisplayName("Apple Mail: text, picture, text")
        void textAroundPicture() throws Exception {
            MimeMessage message = multipart("mixed", "Content-Type: text/plain\n\nBefore.",
                    "Content-Type: image/png; name=\"a.png\"\nContent-Disposition: inline; filename=\"a.png\"\n\nPNG",
                    "Content-Type: text/plain\n\nAfter.");

            assertThat(textsOf(message)).containsExactly("Before.", "After.");
            assertThat(filesOf(message)).containsExactly("a.png");
        }

        @Test
        @DisplayName("HTML inside an alternative, and a mailing list's plain footer after it")
        void nestedTextsKeepTheirKindAndOrder() throws Exception {
            MimeMessage message = multipart("mixed", """
                    Content-Type: multipart/alternative; boundary="a"

                    --a
                    Content-Type: text/plain

                    plain
                    --a
                    Content-Type: multipart/mixed; boundary="m"

                    --m
                    Content-Type: text/html

                    <p>one</p>
                    --m
                    Content-Type: application/pdf; name="x.pdf"

                    PDF
                    --m
                    Content-Type: text/html

                    <p>two</p>
                    --m--
                    --a--""", "Content-Type: text/plain\n\nfooter");

            assertThat(MimePartExtractor.extractBody(message).texts()).extracting(BodyText::isHtml)
                    .containsExactly(true, true, false);
            assertThat(textsOf(message)).containsExactly("<p>one</p>", "<p>two</p>", "footer");
            assertThat(filesOf(message)).containsExactly("x.pdf");
        }

        @Test
        @DisplayName("In a multipart/related the first text is the body, the rest is what it refers to")
        void relatedHasOneText() throws Exception {
            MimeMessage message = multipart("related", "Content-Type: text/html\n\n<p>Hello.</p>",
                    "Content-Type: text/html\nContent-ID: <frame>\n\n<p>frame</p>",
                    "Content-Type: image/png; name=\"logo.png\"\nContent-ID: <logo>\n\nPNG");

            assertThat(textsOf(message)).containsExactly("<p>Hello.</p>");
            assertThat(filesOf(message)).containsExactly("logo.png");
        }

        @Test
        @DisplayName("An empty text does not stand in for the body")
        void blankTextIsSkipped() throws Exception {
            assertThat(textsOf(
                    multipart("mixed", "Content-Type: text/plain\n\n  \n", "Content-Type: text/plain\n\nThe message.")))
                    .containsExactly("The message.");
        }

        @Test
        @DisplayName("A message that is one named text is still its own body")
        void wholeMessageTextWithName() throws Exception {
            MimeMessage message = parse("Content-Type: text/plain; name=\"message.txt\"\n\nHello.\n");

            assertThat(textsOf(message)).containsExactly("Hello.");
            assertThat(filesOf(message)).isEmpty();
        }

        @Test
        @DisplayName("A later text over the budget is left out, the first one over it withholds the body")
        void budgetIsSharedAndTheFirstTextDecides() throws Exception {
            String small = "Content-Type: text/plain\n\nshort";
            String large = "Content-Type: text/plain\n\n" + "x".repeat(8 * 1024 * 1024 - 2);

            assertThat(textsOf(multipart("mixed", small, large, small))).containsExactly("short", "short");
            MimePartExtractor.ExtractedBody withheld = MimePartExtractor
                    .extractBody(multipart("mixed", large + "xxx", small));
            assertThat(withheld.oversize()).isTrue();
            assertThat(withheld.texts()).isEmpty();
        }

        @Test
        @DisplayName("The number of texts is bounded")
        void textCountIsBounded() throws Exception {
            String[] parts = new String[150];
            java.util.Arrays.fill(parts, "Content-Type: text/plain\n\nx");

            assertThat(textsOf(multipart("mixed", parts))).hasSize(100);
        }

        @Test
        @DisplayName("A later text of an unknown transfer encoding does not cost the first one")
        void undecodableLaterText() throws Exception {
            String broken = "Content-Type: text/plain\nContent-Transfer-Encoding: x-bogus\n\nfooter";

            String brokenBase64 = "Content-Type: text/plain\nContent-Transfer-Encoding: base64\n\n!!!!";
            String nested = "Content-Type: multipart/alternative; boundary=\"n\"\n\n--n\n" + broken + "\n--n--";

            assertThat(textsOf(multipart("mixed", "Content-Type: text/plain\n\nHello.", broken, brokenBase64, nested)))
                    .containsExactly("Hello.");
        }

        @Test
        @DisplayName("A connection lost on a later text fails the read, since the body is stored once read")
        void lostConnectionIsNotSwallowed() throws Exception {
            MimeBodyPart first = new MimeBodyPart();
            first.setText("Hello.");
            MimeBodyPart lost = new MimeBodyPart() {
                @Override
                public InputStream getInputStream() throws IOException {
                    throw new IOException("connection reset");
                }
            };
            lost.setText("rest");
            MimeMessage message = new MimeMessage((Session) null);
            message.setContent(new MimeMultipart(first, lost));
            message.saveChanges();

            assertThatThrownBy(() -> MimePartExtractor.extractBody(message)).isInstanceOf(IOException.class)
                    .hasMessage("connection reset");
        }
    }

    @Nested
    @DisplayName("What is not the body is listed")
    class Attachments {

        private static final String TEXT = "Content-Type: text/plain\n\nHello.";
        private static final String INNER = "Content-Type: message/rfc822\n\nFrom: a@example.com\nSubject: inner\n"
                + "Content-Type: text/plain\n\nInner text.";

        @Test
        @DisplayName("A named text without a disposition")
        void namedText() throws Exception {
            MimeMessage message = multipart("mixed", TEXT, "Content-Type: text/plain; name=\"log.txt\"\n\nlog",
                    "Content-Type: text/html; name=\"page.html\"\n\n<p>page</p>");

            assertThat(textsOf(message)).containsExactly("Hello.");
            assertThat(MimePartExtractor.extractAttachmentMetadata(message, ""))
                    .extracting(AttachmentResponse::partPath, AttachmentResponse::fileName)
                    .containsExactly(tuple("2", "log.txt"), tuple("3", "page.html"));
        }

        @Test
        @DisplayName("A nameless text sent as an attachment is not taken for the body")
        void namelessTextAttachment() throws Exception {
            MimeMessage message = multipart("mixed", "Content-Type: text/plain\nContent-Disposition: attachment\n\nlog",
                    "Content-Type: text/html\n\n<p>Hello.</p>");

            assertThat(textsOf(message)).containsExactly("<p>Hello.</p>");
            assertThat(filesOf(message)).containsExactly("unnamed.txt");
        }

        @Test
        @DisplayName("A forwarded message, and the message a bounce returns, but not the bounce's status part")
        void encapsulatedMessage() throws Exception {
            assertThat(filesOf(multipart("mixed", TEXT, INNER))).containsExactly("unnamed.eml");
            assertThat(textsOf(multipart("mixed", INNER, TEXT))).containsExactly("Hello.");

            MimeMessage bounce = multipart("report; report-type=delivery-status", TEXT,
                    "Content-Type: message/delivery-status\n\nAction: failed", INNER);
            assertThat(textsOf(bounce)).containsExactly("Hello.");
            assertThat(filesOf(bounce)).containsExactly("unnamed.eml");
        }

        @Test
        @DisplayName("A message forwarded without a word is shown and listed")
        void onlyAnEncapsulatedMessage() throws Exception {
            MimeMessage message = multipart("mixed", INNER);

            assertThat(textsOf(message)).containsExactly("Inner text.");
            assertThat(filesOf(message)).containsExactly("unnamed.eml");
        }

        @Test
        @DisplayName("An invitation with nothing else to show; beside a text it is another form of it")
        void calendarAlternative() throws Exception {
            String calendar = "Content-Type: text/calendar; method=REQUEST\n\nBEGIN:VCALENDAR";

            assertThat(filesOf(multipart("alternative", calendar))).containsExactly("unnamed.ics");
            assertThat(filesOf(multipart("alternative", TEXT, calendar))).isEmpty();
            assertThat(filesOf(parse(calendar + "\n"))).containsExactly("unnamed.ics");
        }

        @Test
        @DisplayName("A nameless file, but not a picture the HTML names")
        void namelessFile() throws Exception {
            assertThat(filesOf(multipart("mixed", TEXT, "Content-Type: application/pdf\n\nPDF",
                    "Content-Type: image/png\nContent-ID: <logo>\n\nPNG"))).containsExactly("unnamed.pdf");
            assertThat(filesOf(multipart("related", "Content-Type: text/html\n\n<img src=\"cid:logo\">",
                    "Content-Type: image/png\nContent-Location: logo.png\n\nPNG"))).isEmpty();
        }

        @Test
        @DisplayName("The version part of an encrypted message is not listed")
        void encryptionControlPart() throws Exception {
            assertThat(filesOf(multipart("encrypted; protocol=\"application/pgp-encrypted\"",
                    "Content-Type: application/pgp-encrypted\n\nVersion: 1",
                    "Content-Type: application/octet-stream; name=\"encrypted.asc\"\n\nPGP")))
                    .containsExactly("encrypted.asc");
        }
    }
}
