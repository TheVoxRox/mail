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
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import org.eclipse.angus.mail.util.DecodingException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
        @DisplayName("In a multipart/related the first text is the body and another one is listed")
        void relatedHasOneText() throws Exception {
            MimeMessage message = multipart("related", "Content-Type: text/html\n\n<p>Hello.</p>",
                    "Content-Type: text/html\nContent-ID: <frame>\n\n<p>frame</p>",
                    "Content-Type: image/png; name=\"logo.png\"\nContent-ID: <logo>\n\nPNG");

            assertThat(textsOf(message)).containsExactly("<p>Hello.</p>");
            assertThat(filesOf(message)).containsExactly("unnamed.html", "logo.png");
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
        @DisplayName("Nested levels share the bound, and a text that is left out counts")
        void everyReadCounts() throws Exception {
            AtomicInteger reads = new AtomicInteger();
            MimeMultipart level = new MimeMultipart();
            for (int depth = 0; depth < 5; depth++) {
                MimeMultipart outer = new MimeMultipart();
                for (int i = 0; i < 50; i++) {
                    outer.addBodyPart(counted(i % 2 == 0 ? "x" : " ", reads));
                }
                if (level.getCount() > 0) {
                    MimeBodyPart holder = new MimeBodyPart();
                    holder.setContent(level);
                    outer.addBodyPart(holder);
                }
                level = outer;
            }

            assertThat(MimePartExtractor.extractBody(holding(level)).texts()).hasSize(50);
            assertThat(reads).hasValue(100);
        }

        @Test
        @DisplayName("Texts too large to keep stop being fetched")
        void bytesReadAreBounded() throws Exception {
            AtomicLong bytes = new AtomicLong();
            MimeMultipart multipart = new MimeMultipart();
            multipart.addBodyPart(counted("Hello.", new AtomicInteger()));
            for (int i = 0; i < 10; i++) {
                MimeBodyPart large = new MimeBodyPart() {
                    @Override
                    public InputStream getInputStream() {
                        return new InputStream() {
                            @Override
                            public int read() {
                                bytes.incrementAndGet();
                                return 'x';
                            }

                            @Override
                            public int read(byte[] target, int offset, int length) {
                                java.util.Arrays.fill(target, offset, offset + length, (byte) 'x');
                                bytes.addAndGet(length);
                                return length;
                            }
                        };
                    }
                };
                large.setText("x");
                multipart.addBodyPart(large);
            }

            assertThat(MimePartExtractor.extractBody(holding(multipart)).texts()).hasSize(1);
            assertThat(bytes.get()).isLessThanOrEqualTo(16L * 1024 * 1024 + 10);
        }

        @Test
        @DisplayName("In a later group an undecodable first text does not cost the readable ones")
        void undecodableTextInLaterGroup() throws Exception {
            String group = """
                    Content-Type: multipart/mixed; boundary="g"

                    --g
                    Content-Type: text/plain
                    Content-Transfer-Encoding: x-bogus

                    broken
                    --g
                    Content-Type: text/plain

                    readable
                    --g--""";

            assertThat(textsOf(multipart("mixed", "Content-Type: text/plain\n\nHello.", group)))
                    .containsExactly("Hello.", "readable");
        }

        @Test
        @DisplayName("A mailing list's digest does not read a forwarded message into its own text")
        void digest() throws Exception {
            String digest = """
                    Content-Type: multipart/mixed; boundary="d"

                    --d
                    Content-Type: message/rfc822

                    Subject: first
                    Content-Type: text/plain

                    Text of the first message.
                    --d--""";
            MimeMessage message = multipart("mixed", digest, "Content-Type: text/plain\n\nfooter");

            assertThat(textsOf(message)).containsExactly("footer");
            assertThat(filesOf(message)).containsExactly("unnamed.eml");
        }

        private static MimeBodyPart counted(String text, AtomicInteger reads) throws Exception {
            MimeBodyPart part = new MimeBodyPart() {
                @Override
                public InputStream getInputStream() throws IOException, MessagingException {
                    reads.incrementAndGet();
                    return super.getInputStream();
                }
            };
            part.setText(text);
            return part;
        }

        private static MimeMessage holding(MimeMultipart multipart) throws Exception {
            MimeMessage message = new MimeMessage((Session) null);
            message.setContent(multipart);
            message.saveChanges();
            return message;
        }

        /*
         * Angus's quoted-printable decoder calls itself for each soft line break that
         * follows another, so a long run of them used to end in a StackOverflowError.
         */
        @Test
        @DisplayName("A text with a long run of soft line breaks is read, as the first text and as a later one")
        void manySoftLineBreaksInARow() throws Exception {
            String text = "Content-Type: text/plain\nContent-Transfer-Encoding: quoted-printable\n\nbefore "
                    + "=\n".repeat(200_000) + "after";

            assertThat(textsOf(multipart("mixed", text, text))).containsExactly("before after", "before after");
            assertThat(textsOf(parse(text))).containsExactly("before after");
        }

        @Test
        @DisplayName("A later text in uuencode with a line past any real one does not cost the first one")
        void overlongLineOfALaterText() throws Exception {
            String text = "Content-Type: text/plain\nContent-Transfer-Encoding: x-uuencode\n\nbegin 644 x\n"
                    + "#86)C".repeat(200_000);

            assertThat(textsOf(multipart("mixed", "Content-Type: text/plain\n\nHello.", text)))
                    .containsExactly("Hello.");
            assertThatThrownBy(() -> textsOf(multipart("mixed", text))).isInstanceOf(DecodingException.class);
        }

        @Test
        @DisplayName("A later text of an unknown transfer encoding does not cost the first one")
        void undecodableLaterText() throws Exception {
            String broken = "Content-Type: text/plain\nContent-Transfer-Encoding: x-bogus\n\nfooter";

            String brokenBase64 = "Content-Type: text/plain\nContent-Transfer-Encoding: base64\n\nAAAAA";
            String nested = "Content-Type: multipart/alternative; boundary=\"n\"\n\n--n\n" + broken + "\n--n--";

            assertThat(textsOf(multipart("mixed", "Content-Type: text/plain\n\nHello.", broken, brokenBase64, nested)))
                    .containsExactly("Hello.");
        }

        @ParameterizedTest
        @ValueSource(strings = {"base64\n\nAAAAA", "x-bogus\n\nx", "x-uuencode\n\nbegin\n"})
        @DisplayName("HTML that cannot be decoded gives way to the plain text, before it or after it")
        void undecodableHtml(String broken) throws Exception {
            String html = "Content-Type: text/html\nContent-Transfer-Encoding: " + broken;
            String plain = "Content-Type: text/plain\n\nHello.";
            String related = "Content-Type: multipart/related; boundary=\"r\"\n\n--r\n" + html + "\n--r--";

            assertThat(textsOf(multipart("alternative", plain, html))).containsExactly("Hello.");
            assertThat(textsOf(multipart("alternative", html, plain))).containsExactly("Hello.");
            assertThat(textsOf(multipart("alternative", plain, related))).containsExactly("Hello.");
            assertThatThrownBy(() -> textsOf(multipart("alternative", html))).isInstanceOf(DecodingException.class);
        }

        @Test
        @DisplayName("A plain text that cannot be decoded does not cost the HTML beside it")
        void undecodablePlainText() throws Exception {
            String plain = "Content-Type: text/plain\nContent-Transfer-Encoding: base64\n\nAAAAA";

            assertThat(textsOf(multipart("alternative", plain, "Content-Type: text/html\n\n<p>Hello.</p>")))
                    .containsExactly("<p>Hello.</p>");
        }

        @Test
        @DisplayName("A plain text over the cap beside HTML that cannot be decoded is the one reported")
        void oversizePlainTextBesideUndecodableHtml() throws Exception {
            MimeMessage message = multipart("alternative", "Content-Type: text/plain\n\n" + "a".repeat(9 * 1024 * 1024),
                    "Content-Type: text/html\nContent-Transfer-Encoding: base64\n\nAAAAA");

            assertThat(MimePartExtractor.extractBody(message).oversize()).isTrue();
        }

        @Test
        @DisplayName("A picture that cannot be decoded is left out, and the ones after it are not")
        void undecodablePicture() throws Exception {
            String picture = "Content-Type: image/png\nContent-Transfer-Encoding: ";
            MimeMessage message = multipart("related", "Content-Type: text/html\n\n<p>Hello.</p>",
                    picture + "base64\nContent-ID: <a@x>\n\nAAAAA", picture + "x-bogus\nContent-ID: <b@x>\n\nx",
                    picture + "base64\nContent-ID: <c@x>\n\nAAAA");

            assertThat(MimePartExtractor.collectInlineImages(message, Set.of("a@x", "b@x", "c@x")))
                    .containsOnlyKeys("c@x");
        }

        @Test
        @DisplayName("A connection lost on the HTML of an alternative or on a picture is not swallowed")
        void lostConnectionBesideAText() throws Exception {
            MimeBodyPart plain = new MimeBodyPart();
            plain.setText("Hello.");
            MimeBodyPart html = lost("text/html");
            MimeBodyPart picture = lost("image/png");
            picture.setHeader("Content-ID", "<a@x>");
            MimeMessage message = new MimeMessage((Session) null);
            message.setContent(new MimeMultipart("alternative", plain, html));
            message.setHeader("Content-Type", "multipart/alternative");
            MimeMessage pictures = new MimeMessage((Session) null);
            pictures.setContent(new MimeMultipart("related", picture));
            pictures.setHeader("Content-Type", "multipart/related");

            assertThatThrownBy(() -> textsOf(message)).isInstanceOf(IOException.class)
                    .isNotInstanceOf(DecodingException.class);
            assertThatThrownBy(() -> MimePartExtractor.collectInlineImages(pictures, Set.of("a@x")))
                    .isInstanceOf(IOException.class).isNotInstanceOf(DecodingException.class);
        }

        private static MimeBodyPart lost(String type) throws Exception {
            MimeBodyPart part = new MimeBodyPart() {
                @Override
                public InputStream getInputStream() throws IOException {
                    throw new IOException("Connection reset");
                }
            };
            part.setHeader("Content-Type", type);
            return part;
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
            assertThat(filesOf(multipart("report", TEXT, "Content-Type: message/delivery-status\n\nAction: failed",
                    "Content-Type: text/rfc822-headers\n\nSubject: sent"))).containsExactly("unnamed.txt");
        }

        @Test
        @DisplayName("A message forwarded without a word is shown and listed")
        void onlyAnEncapsulatedMessage() throws Exception {
            MimeMessage message = multipart("mixed", INNER);

            assertThat(textsOf(message)).containsExactly("Inner text.");
            assertThat(filesOf(message)).containsExactly("unnamed.eml");
        }

        @Test
        @DisplayName("An invitation, beside a text too, but another form of the text is not listed")
        void calendarAlternative() throws Exception {
            String calendar = "Content-Type: text/calendar; method=REQUEST\n\nBEGIN:VCALENDAR";

            assertThat(filesOf(multipart("alternative", calendar))).containsExactly("unnamed.ics");
            assertThat(filesOf(multipart("alternative", "Content-Type: text/plain\n\n ", calendar)))
                    .containsExactly("unnamed.ics");
            assertThat(filesOf(multipart("alternative", TEXT, "Content-Type: text/x-amp-html\n\n<html>"))).isEmpty();
            assertThat(filesOf(parse(calendar + "\n"))).containsExactly("unnamed.ics");
        }

        @Test
        @DisplayName("An invitation is listed beside another calendar the message attaches")
        void invitationBesideAttachedCalendar() throws Exception {
            String alternative = """
                    Content-Type: multipart/alternative; boundary="a"

                    --a
                    Content-Type: text/plain

                    You are invited.
                    --a
                    Content-Type: text/calendar; method=REQUEST

                    BEGIN:VCALENDAR
                    --a--""";

            assertThat(filesOf(multipart("mixed", alternative))).containsExactly("unnamed.ics");
            assertThat(filesOf(multipart("mixed", alternative,
                    "Content-Type: application/ics; name=\"holidays.ics\"\n\nBEGIN:VCALENDAR")))
                    .containsExactly("unnamed.ics", "holidays.ics");
        }

        @Test
        @DisplayName("A nameless file the HTML cannot show, wherever it is")
        void namelessFileWithContentId() throws Exception {
            String html = "Content-Type: text/html\n\n<p>Hello.</p>";
            String pdf = "Content-Type: application/pdf\nContent-ID: <doc>\n\nPDF";

            assertThat(filesOf(multipart("related", html, pdf))).containsExactly("unnamed.pdf");
            assertThat(filesOf(multipart("mixed", html, pdf))).containsExactly("unnamed.pdf");
            assertThat(filesOf(multipart("alternative", html, pdf))).containsExactly("unnamed.pdf");
        }

        @Test
        @DisplayName("A nameless picture is listed when the message has no HTML to show it")
        void namelessPictureWithoutHtml() throws Exception {
            String picture = "Content-Type: image/jpeg\nContent-ID: <p>\n\nJPG";

            assertThat(filesOf(multipart("mixed", TEXT, picture))).containsExactly("unnamed.jpeg");
            assertThat(filesOf(multipart("related", TEXT, "Content-Type: image/png\n\nPNG")))
                    .containsExactly("unnamed.png");
        }

        @Test
        @DisplayName("A message that is nothing but another message is shown and listed")
        void wholeMessageIsAnotherMessage() throws Exception {
            MimeMessage message = parse(INNER + "\n");

            assertThat(textsOf(message)).containsExactly("Inner text.");
            assertThat(filesOf(message)).containsExactly("unnamed.eml");
        }

        @Test
        @DisplayName("Listing asks the server for no part's headers")
        void listedFromTheStructureAlone() throws Exception {
            MimeBodyPart picture = new MimeBodyPart() {
                @Override
                public String[] getHeader(String name) throws MessagingException {
                    // On the server's part this fetches BODY[n.MIME].
                    throw new MessagingException("NO refused");
                }
            };
            picture.setContent(new byte[]{1}, "image/png");
            picture.setHeader("Content-Type", "image/png");
            picture.setHeader("Content-ID", "<p>");
            MimeMessage message = new MimeMessage((Session) null);
            message.setContent(new MimeMultipart(picture));
            message.setHeader("Content-Type", "multipart/mixed");

            assertThat(filesOf(message)).containsExactly("unnamed.png");
        }

        @Test
        @DisplayName("A nameless file, but not a picture the HTML names")
        void namelessFile() throws Exception {
            assertThat(filesOf(multipart("mixed", "Content-Type: text/html\n\n<img src=\"cid:logo\">",
                    "Content-Type: application/pdf\n\nPDF", "Content-Type: image/png\nContent-ID: <logo>\n\nPNG")))
                    .containsExactly("unnamed.pdf");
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
