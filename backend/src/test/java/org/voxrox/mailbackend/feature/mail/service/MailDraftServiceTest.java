package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.mail.dto.MailRequest;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.service.MailContentService.ShownContent;
import org.voxrox.mailbackend.util.EmailAddresses;
import org.voxrox.mailbackend.util.HeaderAddresses;
import org.voxrox.mailbackend.util.HtmlSanitizer;

/**
 * Unit tests for {@link MailDraftService}.
 *
 * Pure logic — no DB, no IMAP, no mocks. Just MessageEntity (POJO), the real
 * message bundles, and verification of the MailRequest output. The locale is
 * pinned to Czech, the application's default, unless a test sets another.
 *
 * Covers: - Re:/Fwd: prefix idempotency (no "Re: Re: Re:") - Reply-all dedup
 * (sender must not appear in both To and Cc, self-exclusion) - Reply-to-self
 * (replying to your own email) - Threading: References header (concat of the
 * original ones + Message-ID) - Forward: empty To/Cc, no In-Reply-To -
 * getFromEmailOnly() parsing (with and without a display name) - extractEmails
 * malformed-input handling.
 */
class MailDraftServiceTest {

    private static final String MY_EMAIL = "me@example.com";

    private MailDraftService service;
    private AccountEntity myAccount;

    @BeforeEach
    void setUp() {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("messages");
        messageSource.setDefaultEncoding("UTF-8");
        messageSource.setFallbackToSystemLocale(false);
        LocaleContextHolder.setLocale(Locale.forLanguageTag("cs"));
        service = new MailDraftService(messageSource);
        myAccount = new AccountEntity();
        myAccount.setEmail(MY_EMAIL);
    }

    @AfterEach
    void resetLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    /** A body shown whole. */
    private static ShownContent body(String html) {
        return new ShownContent(html, false, false);
    }

    private MessageEntity newMessage(String sender, String subject) {
        MessageEntity msg = new MessageEntity();
        msg.setAccount(myAccount);
        msg.setSender(sender);
        msg.setSubject(subject);
        msg.setReceivedAt(LocalDateTime.of(2026, 1, 15, 10, 30));
        return msg;
    }

    @Nested
    @DisplayName("createReplyDraft — subject prefix")
    class ReplySubject {

        @Test
        void shouldPrependReWhenMissing() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hello");

            MailRequest reply = service.createReplyDraft(orig, null, body("my answer"), false);

            assertThat(reply.subject()).isEqualTo("Re: Hello");
        }

        @Test
        void shouldNotDoubleReWhenAlreadyPresent() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Re: Hello");

            MailRequest reply = service.createReplyDraft(orig, null, body("ans"), false);

            assertThat(reply.subject()).isEqualTo("Re: Hello");
        }

        @Test
        @DisplayName("Localized and counted reply markers count as already-a-reply")
        void shouldNotDoubleLocalizedReplyMarkers() {
            // Shared with the threading normalizer, so this no longer drifts: the
            // old local startsWith("re:") produced "Re: Odp: Faktura".
            assertThat(service.createReplyDraft(newMessage("a@example.com", "Odp: Faktura"), null, body("ans"), false)
                    .subject()).isEqualTo("Odp: Faktura");
            assertThat(service.createReplyDraft(newMessage("a@example.com", "AW: Rechnung"), null, body("ans"), false)
                    .subject()).isEqualTo("AW: Rechnung");
            assertThat(service.createReplyDraft(newMessage("a@example.com", "Re[2]: Hello"), null, body("ans"), false)
                    .subject()).isEqualTo("Re[2]: Hello");
            // The marker after a leading space still counts; the request then drops the
            // space itself, as MailRequest strips every subject (StoredText).
            assertThat(service.createReplyDraft(newMessage("a@example.com", " Re: Hello"), null, body("ans"), false)
                    .subject()).isEqualTo("Re: Hello");
        }

        @Test
        @DisplayName("A reply to a forwarded message still gets its Re:")
        void shouldPrependReToForwardedSubject() {
            // The forward family must not suppress the reply prefix — Outlook and
            // Gmail both produce "Re: Fwd: X" here.
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Fwd: Hello");

            MailRequest reply = service.createReplyDraft(orig, null, body("ans"), false);

            assertThat(reply.subject()).isEqualTo("Re: Fwd: Hello");
        }

        @Test
        void shouldDetectReCaseInsensitively() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "RE: Hello");

            MailRequest reply = service.createReplyDraft(orig, null, body("ans"), false);

            // The original capitalization is preserved — what matters is that a
            // second prefix is NOT added.
            assertThat(reply.subject()).isEqualTo("RE: Hello");
        }
    }

    @Nested
    @DisplayName("createReplyDraft — recipients")
    class ReplyRecipients {

        @Test
        void replyToSenderOnlyWhenNotReplyAll() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setRecipientsTo("me@example.com, bob@example.com");
            orig.setRecipientsCc("carol@example.com");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.to()).isEqualTo("alice@example.com");
            assertThat(reply.cc()).isEmpty();
        }

        @Test
        void replyAllShouldIncludeOriginalToAndCcExcludingMe() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setRecipientsTo("me@example.com, bob@example.com");
            orig.setRecipientsCc("carol@example.com, dave@example.com");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), true);

            // To: sender + the rest of the original To except me
            assertThat(reply.to()).contains("alice@example.com", "bob@example.com");
            assertThat(reply.to()).doesNotContain("me@example.com");
            // Cc: original Cc except me and except the sender (sender is already in To)
            assertThat(reply.cc()).contains("carol@example.com", "dave@example.com");
            assertThat(reply.cc()).doesNotContain("me@example.com", "alice@example.com");
        }

        @Test
        void replyAllMustNotDuplicateSenderInCcWhenSenderIsAlsoInOriginalCc() {
            // Edge case: someone sent the email and added themselves to Cc.
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setRecipientsTo("me@example.com");
            orig.setRecipientsCc("alice@example.com, bob@example.com");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), true);

            assertThat(reply.to()).contains("alice@example.com");
            assertThat(reply.cc()).doesNotContain("alice@example.com");
            assertThat(reply.cc()).contains("bob@example.com");
        }

        @Test
        void replyToOwnEmailShouldFallbackToSelf() {
            // When replying to an email sent to myself (or the sender is blank),
            // To must not be empty — fall back to my own address, otherwise the
            // frontend would not know where to send.
            MessageEntity orig = newMessage("me@example.com", "Note to self");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.to()).isEqualTo(MY_EMAIL);
        }

        @Test
        @DisplayName("A reply to a message I sent goes on to those it was sent to")
        void replyToMyOwnSentMessageGoesToItsRecipients() {
            MessageEntity orig = newMessage("Me <ME@example.com>", "Offer");
            orig.setRecipientsTo("Bob <bob@example.com>, me@example.com, dana@example.com");
            orig.setRecipientsCc("carol@example.com");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);
            assertThat(reply.to()).isEqualTo("bob@example.com, dana@example.com");
            assertThat(reply.cc()).isEmpty();

            MailRequest replyAll = service.createReplyDraft(orig, null, body("x"), true);
            assertThat(replyAll.to()).isEqualTo("bob@example.com, dana@example.com");
            assertThat(replyAll.cc()).isEqualTo("carol@example.com");

            // A web form in my name says where to answer; its To is not asked.
            assertThat(service.createReplyDraft(orig, "customer@example.com", body("x"), false).to())
                    .isEqualTo("customer@example.com");
        }

        @Test
        @DisplayName("A reply goes to the Reply-To, all of its addresses, and not to the sender")
        void replyGoesToTheReplyTo() {
            MessageEntity orig = newMessage("Shop <noreply@shop.example>", "Hi");
            orig.setRecipientsTo(MY_EMAIL);

            assertThat(service.createReplyDraft(orig, "customer@example.com", body("x"), false).to())
                    .isEqualTo("customer@example.com");
            assertThat(service.createReplyDraft(orig, "customer@example.com, desk@shop.example", body("x"), true).to())
                    .isEqualTo("customer@example.com, desk@shop.example");
        }

        @Test
        @DisplayName("A web form sending in the user's own name is answered at its Reply-To")
        void replyToAFormSentInMyNameGoesToTheReplyTo() {
            MessageEntity orig = newMessage("Web form <me@example.com>", "Hi");

            assertThat(service.createReplyDraft(orig, "customer@example.com", body("x"), false).to())
                    .isEqualTo("customer@example.com");
        }

        @Test
        @DisplayName("A Reply-To naming nobody but the user leaves the reply with the sender")
        void replyToNamingOnlyMeFallsBackToTheSender() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            assertThat(service.createReplyDraft(orig, "ME@example.com", body("x"), false).to())
                    .isEqualTo("alice@example.com");
        }

        @Test
        @DisplayName("Where a reply goes is named only when it is not the sender, and as the reply is addressed")
        void namesWhereAReplyGoesWhenNotTheSender() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            assertThat(service.replyToOtherThanSender(orig, null)).isNull();
            assertThat(service.replyToOtherThanSender(orig, "ME@example.com")).isNull();
            assertThat(service.replyToOtherThanSender(orig, "ALICE@example.com, me@example.com")).isNull();
            for (String replyTo : List.of("desk@example.com", "me@example.com, desk@example.com",
                    "alice@example.com, desk@example.com")) {
                assertThat(service.replyToOtherThanSender(orig, replyTo))
                        .isEqualTo(service.createReplyDraft(orig, replyTo, body("x"), false).to())
                        .contains("desk@example.com");
            }
        }

        @Test
        @DisplayName("Reply-all on a mailing list names the list once, whatever case the headers write it in")
        void replyAllNamesAListOnce() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setRecipientsTo("Dev@Lists.example, bob@example.com");
            orig.setRecipientsCc("dev@lists.example, BOB@example.com, carol@example.com, alice@example.com");

            MailRequest reply = service.createReplyDraft(orig, "dev@lists.example", body("x"), true);

            assertThat(reply.to()).isEqualTo("dev@lists.example, bob@example.com");
            // The author was copied in by name, so reply-all keeps them.
            assertThat(reply.cc()).isEqualTo("carol@example.com, alice@example.com");
        }

        /**
         * The address of a malformed sender is stored without its quotes, so one with a
         * separator in it read as two recipients, the first of the sender's choosing.
         */
        @ParameterizedTest
        @ValueSource(strings = {"eve@evil.example, victim@bank.example", "Bank <eve@evil.example,victim@bank.example>",
                "eve@evil.example;victim@bank.example", "a@evil.example,,b@evil.example;c@bank.example"})
        @DisplayName("A malformed sender is one recipient, which the form marks and the send refuses")
        void malformedSenderIsOneRecipientNobodyIsSentTo(String sender) {
            MessageEntity orig = newMessage(sender, "Hi");
            orig.setRecipientsTo("me@example.com");

            String to = service.createReplyDraft(orig, null, body("x"), false).to();

            // What the compose form splits a field at (frontend addresses.ts).
            assertThat(to).doesNotContainPattern("[,;\\n]");
            assertThat(EmailAddresses.isValid(to)).isFalse();
            assertThat(HeaderAddresses.parseValidTokens(to)).isEmpty();
            assertThatThrownBy(() -> HeaderAddresses.parseAllValid(to)).isInstanceOf(AddressException.class);

            orig.setRecipientsTo("me@example.com, bob@example.com");
            assertThat(service.createReplyDraft(orig, null, body("x"), true).to()).isEqualTo(to + ", bob@example.com");
        }

        @Test
        void replyToBlankSenderShouldFallbackToSelf() {
            MessageEntity orig = newMessage("", "Hi");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.to()).isEqualTo(MY_EMAIL);
        }
    }

    @Nested
    @DisplayName("createReplyDraft — threading headers")
    class ReplyThreading {

        @Test
        void shouldSetInReplyToFromOriginalMessageId() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setMessageId("<msg-1@example.com>");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.inReplyTo()).isEqualTo("<msg-1@example.com>");
        }

        @Test
        void referencesShouldConcatExistingReferencesAndOriginalMessageId() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setMessageId("<msg-3@example.com>");
            orig.setReferences("<msg-1@example.com> <msg-2@example.com>");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.references()).isEqualTo("<msg-1@example.com> <msg-2@example.com> <msg-3@example.com>");
        }

        @Test
        void referencesFirstReplyInThreadShouldEqualOriginalMessageId() {
            // First reply in the thread — orig has no References, only Message-ID.
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setMessageId("<msg-1@example.com>");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.references()).isEqualTo("<msg-1@example.com>");
        }

        @Test
        void shouldHandleNullMessageIdGracefully() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setMessageId(null);
            orig.setReferences("<msg-1@example.com>");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.inReplyTo()).isNull();
            // Without a new Message-ID, references do not change.
            assertThat(reply.references()).isEqualTo("<msg-1@example.com>");
        }
    }

    @Nested
    @DisplayName("createReplyDraft — body")
    class ReplyBody {

        @Test
        void bodyShouldContainUserContentAndQuotedOriginal() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            MailRequest reply = service.createReplyDraft(orig, null, body("Thanks for the info!"), false);

            assertThat(reply.body()).contains("Thanks for the info!").contains("Původní zpráva")
                    .contains("Alice <alice@example.com>").contains("Hi");
        }

        @Test
        @DisplayName("A reply and a forward quote the lines of the stored body as they are shown")
        void quotesTheLinesOfTheStoredBody() {
            String stored = HtmlSanitizer.sanitize("<div>Hello,</div><div>see you.</div><p>Jan</p>");
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            assertThat(service.createReplyDraft(orig, null, body(stored), false).body())
                    .endsWith("Hi\n\nHello,\nsee you.\n\nJan");
            assertThat(service.createForwardDraft(orig, body(stored)).body()).endsWith("Hi\n\nHello,\nsee you.\n\nJan");
        }
    }

    @Nested
    @DisplayName("createForwardDraft")
    class Forward {

        @Test
        void shouldPrependFwdWhenMissing() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Quarterly report");

            MailRequest fwd = service.createForwardDraft(orig, body("FYI"));

            assertThat(fwd.subject()).isEqualTo("Fwd: Quarterly report");
        }

        @Test
        void shouldNotDoubleFwd() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Fwd: Quarterly report");

            MailRequest fwd = service.createForwardDraft(orig, body("FYI"));

            assertThat(fwd.subject()).isEqualTo("Fwd: Quarterly report");
        }

        @Test
        void forwardShouldHaveEmptyToAndCc() {
            // Forward draft = the user picks the recipients themselves.
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setRecipientsTo("bob@example.com");
            orig.setRecipientsCc("carol@example.com");

            MailRequest fwd = service.createForwardDraft(orig, body("FYI"));

            assertThat(fwd.to()).isEmpty();
            assertThat(fwd.cc()).isEmpty();
        }

        @Test
        void forwardMustNotSetInReplyTo() {
            // Forward is NOT a reply — In-Reply-To would confuse threading.
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setMessageId("<msg-1@example.com>");

            MailRequest fwd = service.createForwardDraft(orig, body("FYI"));

            assertThat(fwd.inReplyTo()).isNull();
        }

        @Test
        void forwardBodyShouldContainUserContentAndQuotedOriginal() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            MailRequest fwd = service.createForwardDraft(orig, body("FYI all"));

            assertThat(fwd.body()).contains("FYI all").contains("Přeposlaná zpráva")
                    .contains("Alice <alice@example.com>");
        }
    }

    @Nested
    @DisplayName("quote header — in the interface language")
    class QuoteHeader {

        @Test
        @DisplayName("A reply quotes in English when the interface is English")
        void englishReplyHeader() {
            LocaleContextHolder.setLocale(Locale.ENGLISH);
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            String body = service.createReplyDraft(orig, null, body("Thanks for the info!"), false).body();

            // A plain space before AM: CLDR writes a narrow no-break space there,
            // which a recipient's font may not have.
            assertThat(body).contains("---------- Original message ----------\nFrom: Alice <alice@example.com>\n"
                    + "Date: Jan 15, 2026, 10:30 AM\nSubject: Hi\n\nThanks for the info!");
        }

        @Test
        @DisplayName("A forward quotes in English when the interface is English")
        void englishForwardHeader() {
            LocaleContextHolder.setLocale(Locale.ENGLISH);
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            String body = service.createForwardDraft(orig, body("FYI all")).body();

            assertThat(body).contains("---------- Forwarded message ----------\nFrom: Alice <alice@example.com>\n");
        }

        @Test
        @DisplayName("A Czech reply quotes in Czech, with a Czech date")
        void czechReplyHeader() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            String body = service.createReplyDraft(orig, null, body("Thanks"), false).body();

            assertThat(body).contains("---------- Původní zpráva ----------\nOd: Alice <alice@example.com>\n"
                    + "Datum: 15. 1. 2026 10:30\nPředmět: Hi\n\nThanks");
        }

        @Test
        @DisplayName("A quote with a part missing says so above it, in either language")
        void incompleteQuote() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            String czech = "\nPředmět: Hi\n\nUpozornění: část původní zprávy tu chybí. "
                    + "Nepodařilo se ji načíst, nebo byla příliš velká či poškozená.\n\nFirst part.";

            assertThat(service.createReplyDraft(orig, null, new ShownContent("First part.", false, true), false).body())
                    .endsWith(czech);
            assertThat(service.createForwardDraft(orig, new ShownContent("First part.", false, true)).body())
                    .endsWith(czech);
            LocaleContextHolder.setLocale(Locale.ENGLISH);
            assertThat(service.createForwardDraft(orig, new ShownContent("First part.", false, true)).body())
                    .endsWith("\nSubject: Hi\n\nNote: a part of the original message is missing here. "
                            + "It could not be loaded, or was too large or damaged.\n\nFirst part.");
        }

        @Test
        @DisplayName("A quote of a body the app cannot show says that the text is missing, and nothing else")
        void unavailableQuote() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            String czech = "\nPředmět: Hi\n\nUpozornění: obsah původní zprávy tu chybí, "
                    + "protože ho aplikace nemohla načíst nebo zobrazit.";

            for (ShownContent missing : List.of(new ShownContent("", true, false),
                    new ShownContent("A sentence for the reader.", true, false), new ShownContent("", false, true))) {
                assertThat(service.createReplyDraft(orig, null, missing, false).body()).endsWith(czech);
                assertThat(service.createForwardDraft(orig, missing).body()).endsWith(czech);
            }
            LocaleContextHolder.setLocale(Locale.ENGLISH);
            assertThat(service.createForwardDraft(orig, new ShownContent("", true, false)).body())
                    .endsWith("\nSubject: Hi\n\nNote: the content of the original message is missing here, "
                            + "because the app could not load or show it.");
        }

        @Test
        @DisplayName("A message without a text is quoted without a note")
        void quoteOfNoText() {
            assertThat(service.createReplyDraft(newMessage("a@example.com", "Hi"), null, body(""), false).body())
                    .endsWith("\nPředmět: Hi\n\n");
        }

        @Test
        @DisplayName("The date is formatted for people, not printed as an ISO timestamp")
        void dateIsNotIso() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            assertThat(service.createReplyDraft(orig, null, body("x"), false).body())
                    .doesNotContain("2026-01-15T10:30");
        }

        @Test
        @DisplayName("A language no bundle has gets the default bundle's labels and a date to match them")
        void unbundledLanguageKeepsDateWithLabels() {
            LocaleContextHolder.setLocale(Locale.GERMAN);
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");

            String body = service.createReplyDraft(orig, null, body("x"), false).body();

            // German would format "15.01.2026, 10:30" under the Czech labels.
            assertThat(body).contains("\nDatum: 15. 1. 2026 10:30\n");
        }

        @Test
        @DisplayName("A missing subject and sender read as the reading pane names them, not as null")
        void missingSubjectAndSender() {
            LocaleContextHolder.setLocale(Locale.ENGLISH);
            MessageEntity orig = newMessage(null, null);

            String body = service.createReplyDraft(orig, null, body("x"), false).body();

            assertThat(body).contains("From: [Unknown sender]\n").contains("Subject: (No subject)\n")
                    .doesNotContain("null");
        }
    }

    @Nested
    @DisplayName("getFromEmailOnly parsing")
    class FromEmailParsing {

        @Test
        void shouldExtractEmailFromAngleBrackets() {
            MessageEntity orig = newMessage("Alice Smith <alice@example.com>", "Hi");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.to()).isEqualTo("alice@example.com");
        }

        @Test
        void shouldUsePlainEmailWhenNoAngleBrackets() {
            MessageEntity orig = newMessage("alice@example.com", "Hi");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.to()).isEqualTo("alice@example.com");
        }

        /**
         * B1-11. The label comes from {@code MessageFetcher.formatAddress}, which does
         * not quote the personal part, so a name holding {@code >} puts it before the
         * address's {@code <}.
         */
        @Test
        @DisplayName("A sender name holding '>' still gives the sender's address")
        void nameWithClosingBracket() throws Exception {
            String label = MessageFetcher.formatAddress(new InternetAddress("\"Shop > News\" <news@shop.example>"));
            MessageEntity orig = newMessage(label, "Hi");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.to()).isEqualTo("news@shop.example");
        }

        @Test
        @DisplayName("An address inside the sender name does not replace the sender's own")
        void addressInsideTheName() throws Exception {
            String label = MessageFetcher
                    .formatAddress(new InternetAddress("\"Alice <alice@evil.example>\" <alice@example.com>"));
            MessageEntity orig = newMessage(label, "Hi");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), false);

            assertThat(reply.to()).isEqualTo("alice@example.com");
        }
    }

    @Nested
    @DisplayName("extractEmails — malformed input handling")
    class ExtractEmails {

        @Test
        void replyAllWithMalformedToAddressShouldNotCrash() {
            // If the original message contains an invalid address, the parser throws
            // AddressException. That must not break the whole reply flow — the service
            // must log it and continue.
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setRecipientsTo("not-an-email!!! <<<");
            orig.setRecipientsCc("bob@example.com");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), true);

            // Sender is always in To.
            assertThat(reply.to()).contains("alice@example.com");
            // Cc with a valid address passed through — the malformed To field was isolated.
            assertThat(reply.cc()).contains("bob@example.com");
        }

        /*
         * The strict parse used here refused a whole field over one token, so a single
         * malformed address cost every other recipient of that field.
         */
        @Test
        @DisplayName("Reply-all keeps the addresses beside a malformed one, and only those the form takes")
        void replyAllKeepsTheAddressesBesideAMalformedOne() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setRecipientsTo("carol@example.com, jan..novak@example.com");
            orig.setRecipientsCc("\"Novak, Dan\" <dan@example.com>, eva@moje_firma.cz");

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), true);

            assertThat(reply.to()).isEqualTo("alice@example.com, carol@example.com");
            assertThat(reply.cc()).isEqualTo("dan@example.com");
        }

        @Test
        void replyAllWithBlankRecipientsIsHandled() {
            MessageEntity orig = newMessage("Alice <alice@example.com>", "Hi");
            orig.setRecipientsTo("");
            orig.setRecipientsCc(null);

            MailRequest reply = service.createReplyDraft(orig, null, body("x"), true);

            assertThat(reply.to()).isEqualTo("alice@example.com");
            assertThat(reply.cc()).isEmpty();
        }
    }
}
