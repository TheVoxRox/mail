package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import jakarta.mail.Address;
import jakarta.mail.BodyPart;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.mail.dto.MailRequest;

/**
 * Unit tests for {@link MimeMessageBuilder}. The builder is a pure
 * transformation (no Spring beans, no static calls into mail infrastructure),
 * so an empty {@link Session} is enough and we verify properties of the
 * resulting MIME message directly via the Jakarta Mail API.
 */
class MimeMessageBuilderTest {

    private MimeMessageBuilder builder;
    private Session session;
    private AccountEntity account;

    @BeforeEach
    void setUp() {
        builder = new MimeMessageBuilder(new MarkdownBodyRenderer());
        session = Session.getInstance(new Properties());

        account = new AccountEntity();
        account.setId(1L);
        account.setEmail("alice@example.com");
        account.setDisplayName("Alice Nováková");
    }

    private MailRequest req(String to, String cc, String bcc, String subject, String body,
            List<MailRequest.AttachmentRequest> attachments, String inReplyTo, String references) {
        return new MailRequest(to, cc, bcc, subject, body, attachments, inReplyTo, references);
    }

    /** The send path's policy — the default for every case not about drafts. */
    private MimeMessage buildSend(MailRequest request) throws Exception {
        return builder.build(session, account, request, MimeMessageBuilder.AddressPolicy.STRICT,
                MimeMessageBuilder.BodyFormat.MARKDOWN);
    }

    private MimeMessage buildDraft(MailRequest request) throws Exception {
        return builder.build(session, account, request, MimeMessageBuilder.AddressPolicy.DRAFT,
                MimeMessageBuilder.BodyFormat.PLAIN);
    }

    /** Serialized MIME exactly as an SMTP server or IMAP APPEND would see it. */
    private static String toMime(MimeMessage message) throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        message.writeTo(raw);
        return raw.toString(StandardCharsets.UTF_8);
    }

    @Nested
    @DisplayName("From header")
    class FromHeader {

        @Test
        @DisplayName("Email and display name with diacritics — display name encoded as UTF-8 (RFC 2047)")
        void includesEmailAndUtf8DisplayName() throws Exception {
            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", "b", List.of(), null, null));

            Address[] from = msg.getFrom();
            assertThat(from).hasSize(1);
            // toString() returns the RFC 822 form: "Display Name" <email>; diacritics are
            // encoded as =?UTF-8?...?= (Q or B encoding per Jakarta Mail).
            String fromString = from[0].toString();
            assertThat(fromString).contains("alice@example.com");
            assertThat(fromString).contains("=?UTF-8?");
            assertThat(fromString).contains("?="); // closing token RFC 2047
        }

        @Test
        @DisplayName("displayName=null — From has only the email without the personal part")
        void worksWithNullDisplayName() throws Exception {
            account.setDisplayName(null);

            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", "b", List.of(), null, null));

            Address[] from = msg.getFrom();
            assertThat(from).hasSize(1);
            assertThat(from[0].toString()).isEqualTo("alice@example.com");
        }
    }

    @Nested
    @DisplayName("Message-ID")
    class MessageIdHeader {

        @Test
        @DisplayName("Written out -> a random UUID under voxrox.org, never the computer's name (B1-29)")
        void namesNoComputer() throws Exception {
            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", "**b**", List.of(), null, null));

            // writeTo saves the message first, which is where Jakarta Mail mints the id:
            // from InetAddress.getLocalHost() in a session without mail.from or mail.host.
            String mime = toMime(msg);

            assertThat(msg.getMessageID()).matches(UUID_AT_VOXROX);
            assertThat(mime).contains("Message-ID: " + msg.getMessageID());
        }
    }

    /** A {@code Message-ID} from {@link OutgoingMimeMessage#newMessageId()}. */
    static final String UUID_AT_VOXROX = "<\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}@voxrox\\.org>";

    @Nested
    @DisplayName("Recipients")
    class Recipients {

        @Test
        @DisplayName("Single TO recipient — sets one recipient, CC and BCC not set when null")
        void singleToOnly() throws Exception {
            MimeMessage msg = buildSend(req("bob@example.com", null, null, "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).extracting(Object::toString)
                    .containsExactly("bob@example.com");
            assertThat(msg.getRecipients(Message.RecipientType.CC)).isNull();
            assertThat(msg.getRecipients(Message.RecipientType.BCC)).isNull();
        }

        @Test
        @DisplayName("Multiple TO recipients separated by comma — all added")
        void multipleToCommaSeparated() throws Exception {
            MimeMessage msg = buildSend(
                    req("bob@example.com, carol@example.com", null, null, "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).extracting(Object::toString)
                    .containsExactly("bob@example.com", "carol@example.com");
        }

        @Test
        @DisplayName("CC and BCC populated — both set; blank TO not set (draft scenario)")
        void ccAndBccSetWhenPresent() throws Exception {
            MimeMessage msg = buildSend(req("", "cc@example.com", "bcc@example.com", "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).isNull();
            assertThat(msg.getRecipients(Message.RecipientType.CC)).extracting(Object::toString)
                    .containsExactly("cc@example.com");
            assertThat(msg.getRecipients(Message.RecipientType.BCC)).extracting(Object::toString)
                    .containsExactly("bcc@example.com");
        }
    }

    /**
     * The recipient field of a draft is work in progress, so an address the user
     * has not finished typing must not fail the save — but it must not reach the
     * header either. {@code luke.lacina@} is not a legal addr-spec, and a message
     * carrying one is malformed on the wire: GreenMail cannot build an IMAP
     * ENVELOPE for it and every later read throws, so the draft would be stranded
     * in the mailbox unreadable (proven end-to-end in
     * {@code DraftLifecycleGreenMailIT}).
     */
    @Nested
    @DisplayName("Address policy")
    class AddressPolicyRules {

        private static final String HALF_TYPED = "luke.lacina@";

        @Test
        @DisplayName("STRICT: a half-typed recipient fails the build — a send must never silently drop a recipient")
        void strictRejectsHalfTypedRecipient() {
            assertThatThrownBy(() -> buildSend(req(HALF_TYPED, null, null, "s", "b", List.of(), null, null)))
                    .isInstanceOf(MessagingException.class);
        }

        @Test
        @DisplayName("STRICT: one half-typed token rejects the whole field, valid siblings included")
        void strictRejectsWholeFieldOverOneToken() {
            assertThatThrownBy(
                    () -> buildSend(req("bob@example.com, " + HALF_TYPED, null, null, "s", "b", List.of(), null, null)))
                    .isInstanceOf(MessagingException.class);
        }

        @Test
        @DisplayName("DRAFT: a half-typed recipient saves, and is left out of the header")
        void draftDropsHalfTypedRecipient() throws Exception {
            MimeMessage msg = buildDraft(req(HALF_TYPED, null, null, "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).isNull();
            assertThat(msg.getHeader("To")).isNull();
        }

        @Test
        @DisplayName("DRAFT: keeps the complete recipients and drops only the unfinished one")
        void draftKeepsCompleteRecipients() throws Exception {
            MimeMessage msg = buildDraft(
                    req("bob@example.com, " + HALF_TYPED, null, null, "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).extracting(Object::toString)
                    .containsExactly("bob@example.com");
        }

        @Test
        @DisplayName("DRAFT: a display-name recipient stays intact next to an unfinished one")
        void draftKeepsDisplayNameRecipient() throws Exception {
            MimeMessage msg = buildDraft(
                    req("Bob Novák <bob@example.com>, " + HALF_TYPED, null, null, "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).hasSize(1);
            assertThat(msg.getRecipients(Message.RecipientType.TO)[0].toString()).contains("bob@example.com");
        }

        @Test
        @DisplayName("DRAFT: the policy covers Cc and Bcc, not just To")
        void draftAppliesToCcAndBcc() throws Exception {
            MimeMessage msg = buildDraft(
                    req("bob@example.com", HALF_TYPED, HALF_TYPED, "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).hasSize(1);
            assertThat(msg.getRecipients(Message.RecipientType.CC)).isNull();
            assertThat(msg.getRecipients(Message.RecipientType.BCC)).isNull();
        }

        @Test
        @DisplayName("DRAFT: a recipient with no @ at all is dropped rather than failing the save")
        void draftDropsBareLocalPart() throws Exception {
            MimeMessage msg = buildDraft(req("luke.lacina", null, null, "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).isNull();
        }

        @Test
        @DisplayName("DRAFT: an unparseable field yields no recipients instead of throwing")
        void draftSurvivesUnparseableField() throws Exception {
            MimeMessage msg = buildDraft(req("\"unbalanced <bob@", null, null, "s", "b", List.of(), null, null));

            assertThat(msg.getRecipients(Message.RecipientType.TO)).isNull();
        }

        /*
         * Jakarta Mail takes a hyphen at the edge of a domain label; the compose form
         * does not. Both policies follow the form, so a send cannot reach an address
         * the form refused and a draft keeps exactly what the form shows as valid.
         */
        @Test
        @DisplayName("Both policies refuse an address the form refuses, though Jakarta Mail would take it")
        void bothPoliciesFollowTheFormsRule() throws Exception {
            assertThatThrownBy(() -> buildSend(req("jan@-example.com", null, null, "s", "b", List.of(), null, null)))
                    .isInstanceOf(MessagingException.class);

            MimeMessage draft = buildDraft(
                    req("bob@example.com, jan@-example.com", null, null, "s", "b", List.of(), null, null));
            assertThat(draft.getRecipients(Message.RecipientType.TO)).extracting(Object::toString)
                    .containsExactly("bob@example.com");
        }
    }

    @Nested
    @DisplayName("Subject")
    class Subject {

        @Test
        @DisplayName("Null subject -> empty string (a draft without subject is legal)")
        void nullSubjectFallsBackToEmpty() throws Exception {
            MimeMessage msg = buildSend(req("to@example.com", null, null, null, "b", List.of(), null, null));

            assertThat(msg.getSubject()).isEqualTo("");
        }

        @Test
        @DisplayName("UTF-8 subject with diacritics comes back decoded after the round-trip")
        void utf8SubjectIsPreserved() throws Exception {
            String subject = "Žluťoučký kůň úpěl ďábelské ódy";

            MimeMessage msg = buildSend(req("to@example.com", null, null, subject, "b", List.of(), null, null));

            // getSubject() internally decodes RFC 2047 — we should get the original
            // diacritics back.
            assertThat(msg.getSubject()).isEqualTo(subject);
        }
    }

    @Nested
    @DisplayName("Body & attachments")
    class BodyAndAttachments {

        @Test
        @DisplayName("Null body -> empty content (draft without body is legal)")
        void nullBodyFallsBackToEmptyContent() throws Exception {
            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", null, List.of(), null, null));

            Multipart mp = (Multipart) msg.getContent();
            BodyPart text = mp.getBodyPart(0);
            assertThat(text.getContent()).isEqualTo("");
            // Note: content-type of an empty part cannot be reliably verified on an
            // unsaved message (Jakarta Mail defaults to text/plain until saveChanges),
            // so we test it separately on a non-empty body — see
            // {@link #plainBodyHasUtf8ContentType}.
        }

        @Test
        @DisplayName("HTML-like body from compose — content-type is text/plain with charset=UTF-8, no HTML part")
        void plainBodyHasUtf8ContentType() throws Exception {
            String body = "<b>x</b>\n<script>alert('x')</script>";
            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", body, List.of(), null, null));

            // Jakarta Mail finalizes content-type only on writeTo()/saveChanges() —
            // we test it via the serialized MIME representation that an SMTP server would
            // see.
            String mime = toMime(msg);

            assertThat(mime).contains("Content-Type: text/plain");
            assertThat(mime).contains("charset=UTF-8");
            // Markdown never turns typed markup into live markup: this body is inert
            // (only inline-HTML and text nodes), so no text/html alternative is
            // generated at all — and had one been, escapeHtml would have escaped it.
            assertThat(mime).doesNotContain("Content-Type: text/html");
            // Raw body part content — visible in the MIME output (before encoding
            // wrapping).
            Multipart mp = (Multipart) msg.getContent();
            assertThat(mp.getBodyPart(0).getContent()).isEqualTo(body);
        }

        @Test
        @DisplayName("Attachment — base64 decoded back to original bytes; content-type and name preserved")
        void attachmentDecodedAndNamed() throws Exception {
            byte[] payload = "Hello, attachment!".getBytes(StandardCharsets.UTF_8);
            String b64 = Base64.getEncoder().encodeToString(payload);

            MailRequest.AttachmentRequest att = new MailRequest.AttachmentRequest("report.txt", "text/plain", b64);

            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", "b", List.of(att), null, null));

            Multipart mp = (Multipart) msg.getContent();
            assertThat(mp.getCount()).isEqualTo(2); // body + 1 attachment
            BodyPart attPart = mp.getBodyPart(1);

            // Filename: encodeText may return the original string (ASCII) or the
            // RFC 2047 encoded form for non-ASCII — for "report.txt" it is ASCII =
            // passthrough.
            assertThat(attPart.getFileName()).isEqualTo("report.txt");
            assertThat(attPart.getContentType()).startsWith("text/plain");

            // Content — DataHandler gives us an InputStream; we read the bytes.
            try (var in = attPart.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                in.transferTo(out);
                assertThat(out.toByteArray()).isEqualTo(payload);
            }
        }

        @Test
        @DisplayName("Multiple attachments — all added in order")
        void multipleAttachments() throws Exception {
            MailRequest.AttachmentRequest att1 = new MailRequest.AttachmentRequest("a.txt", "text/plain",
                    Base64.getEncoder().encodeToString("A".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            MailRequest.AttachmentRequest att2 = new MailRequest.AttachmentRequest("b.bin", "application/octet-stream",
                    Base64.getEncoder().encodeToString("B".getBytes(java.nio.charset.StandardCharsets.UTF_8)));

            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", "b", List.of(att1, att2), null, null));

            Multipart mp = (Multipart) msg.getContent();
            assertThat(mp.getCount()).isEqualTo(3); // body + 2 attachments
            assertThat(mp.getBodyPart(1).getFileName()).isEqualTo("a.txt");
            assertThat(mp.getBodyPart(2).getFileName()).isEqualTo("b.bin");
        }

        @Test
        @DisplayName("Empty attachment — written and read back as a named part with no content")
        void emptyAttachmentSurvivesTheWire() throws Exception {
            // A zero-length part is valid MIME and arrives in received mail, so a
            // forward or a draft written elsewhere carries one; what is written
            // must parse back as that part, not lose it or the multipart.
            MailRequest.AttachmentRequest empty = new MailRequest.AttachmentRequest("empty.txt", "text/plain", "");

            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", "b", List.of(empty), null, null));
            msg.saveChanges();
            ByteArrayOutputStream wire = new ByteArrayOutputStream();
            msg.writeTo(wire);
            MimeMessage parsed = new MimeMessage(Session.getInstance(new Properties()),
                    new ByteArrayInputStream(wire.toByteArray()));

            Multipart mp = (Multipart) parsed.getContent();
            assertThat(mp.getCount()).isEqualTo(2); // body + the empty attachment
            BodyPart attPart = mp.getBodyPart(1);
            assertThat(attPart.getFileName()).isEqualTo("empty.txt");
            try (var in = attPart.getInputStream()) {
                assertThat(in.readAllBytes()).isEmpty();
            }
        }
    }

    /**
     * The composer sends plain text; a body that uses Markdown gains a rendered
     * {@code text/html} sibling on the way out. The invariant these tests protect
     * is that the {@code text/plain} part is always the untouched source — a
     * recipient reading the text part sees the keystrokes, never a rendering.
     */
    @Nested
    @DisplayName("Markdown body")
    class MarkdownBody {

        private static final String FORMATTED = "Hello,\n\n- first\n- second\n";

        /**
         * Jakarta Mail materializes part headers only in {@code updateHeaders()}, so
         * every part of an unsaved message still reports the default
         * {@code text/plain}. The send path always goes through {@code writeTo()};
         * {@code saveChanges()} is the same step, made explicit so the assertions can
         * read the structure rather than grep the serialized bytes.
         */
        private MimeMessage buildSaved(MailRequest request) throws Exception {
            MimeMessage msg = buildSend(request);
            msg.saveChanges();
            return msg;
        }

        @Test
        @DisplayName("Body without Markdown stays a single text/plain part")
        void inertBodyStaysSinglePart() throws Exception {
            String body = "Hello,\nsee you at 10:00.\n\nAlice";

            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", body, List.of(), null, null));

            Multipart mp = (Multipart) msg.getContent();
            assertThat(mp.getCount()).isEqualTo(1);
            assertThat(mp.getBodyPart(0).getContent()).isEqualTo(body);
            assertThat(toMime(msg)).doesNotContain("text/html").doesNotContain("alternative");
        }

        @Test
        @DisplayName("Body with Markdown becomes multipart/alternative: plain source first, HTML second")
        void formattedBodyGainsHtmlAlternative() throws Exception {
            MimeMessage msg = buildSaved(req("to@example.com", null, null, "s", FORMATTED, List.of(), null, null));

            Multipart mixed = (Multipart) msg.getContent();
            assertThat(mixed.getCount()).isEqualTo(1);

            Multipart alternative = (Multipart) mixed.getBodyPart(0).getContent();
            assertThat(alternative.getContentType()).startsWith("multipart/alternative");
            assertThat(alternative.getCount()).isEqualTo(2);

            // RFC 2046 §5.1.4 ordering: least preferred (plain) first.
            assertThat(alternative.getBodyPart(0).getContentType()).startsWith("text/plain");
            assertThat(alternative.getBodyPart(0).getContent()).isEqualTo(FORMATTED);

            assertThat(alternative.getBodyPart(1).getContentType()).startsWith("text/html");
            assertThat((String) alternative.getBodyPart(1).getContent()).contains("<li>first</li>")
                    .contains("<li>second</li>");
        }

        @Test
        @DisplayName("Markdown plus attachments — alternative body nests inside the mixed part")
        void formattedBodyKeepsAttachmentsAtMixedLevel() throws Exception {
            MailRequest.AttachmentRequest att = new MailRequest.AttachmentRequest("a.txt", "text/plain",
                    Base64.getEncoder().encodeToString("A".getBytes(StandardCharsets.UTF_8)));

            MimeMessage msg = buildSaved(req("to@example.com", null, null, "s", FORMATTED, List.of(att), null, null));

            Multipart mixed = (Multipart) msg.getContent();
            assertThat(mixed.getCount()).isEqualTo(2);
            assertThat(((Multipart) mixed.getBodyPart(0).getContent()).getContentType())
                    .startsWith("multipart/alternative");
            assertThat(mixed.getBodyPart(1).getFileName()).isEqualTo("a.txt");
        }

        /**
         * A draft is reopened by flattening whatever body part it carries back to text,
         * so an HTML part in Drafts would return "first" where the user typed "- first"
         * — the source would be destroyed by saving and reopening.
         */
        @Test
        @DisplayName("Draft keeps the Markdown source as a single text/plain part")
        void draftNeverRendersMarkdown() throws Exception {
            MimeMessage msg = buildDraft(req("to@example.com", null, null, "s", FORMATTED, List.of(), null, null));
            msg.saveChanges();

            Multipart mp = (Multipart) msg.getContent();
            assertThat(mp.getCount()).isEqualTo(1);
            assertThat(mp.getBodyPart(0).getContentType()).startsWith("text/plain");
            assertThat(mp.getBodyPart(0).getContent()).isEqualTo(FORMATTED);
            assertThat(toMime(msg)).doesNotContain("text/html");
        }

        @Test
        @DisplayName("Diacritics survive into both parts of the alternative")
        void utf8SurvivesBothParts() throws Exception {
            String body = "# Žluťoučký kůň\n\nÚpěl **ďábelské** ódy.";

            MimeMessage msg = buildSaved(req("to@example.com", null, null, "s", body, List.of(), null, null));

            Multipart alternative = (Multipart) ((Multipart) msg.getContent()).getBodyPart(0).getContent();
            assertThat(alternative.getBodyPart(0).getContent()).isEqualTo(body);
            assertThat((String) alternative.getBodyPart(1).getContent()).contains("<h1>Žluťoučký kůň</h1>")
                    .contains("<strong>ďábelské</strong>");
            assertThat(alternative.getBodyPart(1).getContentType()).containsIgnoringCase("charset=UTF-8");
        }
    }

    @Nested
    @DisplayName("Threading headers")
    class ThreadingHeaders {

        @Test
        @DisplayName("inReplyTo + references populated — headers set exactly")
        void headersSetWhenPresent() throws Exception {
            MimeMessage msg = buildSend(req("to@example.com", null, null, "s", "b", List.of(), "<original@example.com>",
                    "<root@example.com> <original@example.com>"));

            assertThat(msg.getHeader("In-Reply-To")).containsExactly("<original@example.com>");
            assertThat(msg.getHeader("References")).containsExactly("<root@example.com> <original@example.com>");
        }

        @Test
        @DisplayName("inReplyTo and references null/blank — headers are not added at all")
        void headersSkippedWhenBlank() throws Exception {
            MimeMessage msgNull = buildSend(req("to@example.com", null, null, "s", "b", List.of(), null, null));
            MimeMessage msgBlank = buildSend(req("to@example.com", null, null, "s", "b", List.of(), "  ", "\t"));

            assertThat(msgNull.getHeader("In-Reply-To")).isNull();
            assertThat(msgNull.getHeader("References")).isNull();
            assertThat(msgBlank.getHeader("In-Reply-To")).isNull();
            assertThat(msgBlank.getHeader("References")).isNull();
        }

        /**
         * Found by the pass over 1.47 (IMAP/SMTP audit section 3b, 1.48): the sync
         * stores {@code References} unfolded, and the builder wrote it as one line, so
         * a reply into a thread of 30 messages went out with a 1,691-character line,
         * past the 998 RFC 5322 allows.
         */
        @Test
        @DisplayName("A long References header goes out folded, every line within RFC 5322's limit, and unfolds intact")
        void longReferencesAreFolded() throws Exception {
            String references = IntStream.rangeClosed(1, 30)
                    .mapToObj(i -> "<message-" + i + "-in-a-long-thread@mail.example.com>")
                    .collect(Collectors.joining(" "));

            MimeMessage msg = buildSend(
                    req("to@example.com", null, null, "s", "b", List.of(), "<message-30@example.com>", references));

            assertThat(toMime(msg).split("\r\n")).as("every line of the message")
                    .allSatisfy(line -> assertThat(line.length()).isLessThanOrEqualTo(998));
            String folded = msg.getHeader("References")[0];
            assertThat(("References: " + folded).split("\r\n")).as("the header's lines").hasSizeGreaterThan(1)
                    .allSatisfy(line -> assertThat(line.length()).isLessThanOrEqualTo(78));
            assertThat(MimeUtility.unfold(folded)).isEqualTo(references);
        }
    }

    @Nested
    @DisplayName("Header injection guard (CR/LF)")
    class HeaderInjectionGuard {

        @Test
        @DisplayName("CR/LF in subject -> MessagingException, no header split")
        void crlfInSubjectRejected() {
            assertThatThrownBy(() -> buildSend(
                    req("to@example.com", null, null, "Hi\r\nX-Injected: 1", "b", List.of(), null, null)))
                    .isInstanceOf(MessagingException.class);
        }

        @Test
        @DisplayName("CR/LF in In-Reply-To -> MessagingException")
        void crlfInInReplyToRejected() {
            assertThatThrownBy(() -> buildSend(req("to@example.com", null, null, "s", "b", List.of(),
                    "<x@y>\r\nReply-To: attacker@evil.com", null))).isInstanceOf(MessagingException.class);
        }

        @Test
        @DisplayName("CR/LF in References -> MessagingException")
        void crlfInReferencesRejected() {
            assertThatThrownBy(
                    () -> buildSend(req("to@example.com", null, null, "s", "b", List.of(), null, "<x@y>\r\nBcc: a@b")))
                    .isInstanceOf(MessagingException.class);
        }

        @Test
        @DisplayName("CR/LF in attachment content type -> MessagingException")
        void crlfInContentTypeRejected() {
            MailRequest.AttachmentRequest att = new MailRequest.AttachmentRequest("a.txt",
                    "text/plain\r\nX-Injected: 1",
                    Base64.getEncoder().encodeToString("A".getBytes(StandardCharsets.UTF_8)));
            assertThatThrownBy(() -> buildSend(req("to@example.com", null, null, "s", "b", List.of(att), null, null)))
                    .isInstanceOf(MessagingException.class);
        }
    }

    @Test
    @DisplayName("SentDate is set close to Instant.now() (5s tolerance)")
    void sentDateIsRecent() throws Exception {
        Instant before = Instant.now().minusSeconds(5);

        MimeMessage msg = buildSend(req("to@example.com", null, null, "s", "b", List.of(), null, null));

        Instant after = Instant.now().plusSeconds(5);
        assertThat(msg.getSentDate().toInstant()).isAfterOrEqualTo(before).isBeforeOrEqualTo(after);
    }
}
