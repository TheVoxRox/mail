package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.internet.InternetAddress;

import org.jspecify.annotations.Nullable;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.voxrox.mailbackend.feature.mail.dto.MailRequest;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.util.HeaderAddresses;
import org.voxrox.mailbackend.util.SubjectNormalizer;

import module java.base;

@Service
public class MailDraftService {

    /**
     * Medium date, short time: "15. 1. 2026 10:30" in Czech, "Jan 15, 2026, 10:30
     * AM" in English. The stored time is already local, as {@code MessageFetcher}
     * converts it to the system zone, so it is formatted as it stands.
     */
    private static final DateTimeFormatter QUOTE_DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM,
            FormatStyle.SHORT);

    /**
     * Any horizontal space the formatter writes. CLDR puts a narrow no-break space
     * before "AM" since JDK 20 and no-break spaces in other locales; the header is
     * plain text for the recipient's client, and a font without the narrow one
     * shows a box there.
     */
    private static final Pattern FORMATTER_SPACE = Pattern.compile("\\h");

    /**
     * What ends a recipient in the compose form, {@code ADDRESS_SEPARATOR} in
     * frontend/src/lib/compose/addresses.ts. No valid address holds one.
     */
    private static final Pattern RECIPIENT_SEPARATOR = Pattern.compile("[,;\\n]+");

    private final MessageSource messageSource;

    public MailDraftService(MessageSource messageSource) {
        this.messageSource = messageSource;
    }

    /**
     * The reply to a message. It goes to {@code replyTo}, the addresses its
     * {@code Reply-To} names ({@code MessageReplyToRepository}), and to the sender
     * only when there are none besides the user's own (docs/DECISIONS.md, "A reply
     * goes to the message's Reply-To"). It used to go to the sender always, so an
     * answer to a web form or a helpdesk went to an address nobody reads. A message
     * the user's own address sent follows its {@code Reply-To} too: a web form
     * often sends in the name of the mailbox it writes to. Without one, a reply to
     * a message the user sent goes on to those it was sent to, and to the user only
     * when it names nobody else. No address stands in the reply twice, in whatever
     * case the headers write it.
     */
    public MailRequest createReplyDraft(MessageEntity original, @Nullable String replyTo,
            MailContentService.ShownContent content, boolean replyAll) {
        String myEmail = original.getAccount().getEmail();

        // A subject-less original still gets the "Re: " prefill — the send-side
        // validation requires a non-blank subject anyway.
        String originalSubject = original.getSubject();
        String subject = originalSubject != null ? originalSubject : "";
        // Marker detection is shared with threading (SubjectNormalizer) so the two
        // cannot drift: a local startsWith("re:") missed "Odp:", "AW:", "Re[2]:"
        // and a leading space, and turned a reply to "Odp: Faktura" into
        // "Re: Odp: Faktura".
        if (!SubjectNormalizer.startsWithReplyMarker(subject)) {
            subject = "Re: " + subject;
        }

        String quotedBody = buildQuotedBody(original, content, "mail.quote.originalMessage");

        String currentRefs = original.getReferences() != null ? original.getReferences() : "";
        String newReferences = (original.getMessageId() == null)
                ? currentRefs
                : (currentRefs.isEmpty() ? original.getMessageId() : currentRefs + " " + original.getMessageId());

        List<String> toAddresses = new ArrayList<>();
        List<String> ccAddresses = new ArrayList<>();
        Set<String> taken = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

        addUntaken(extractEmails(replyTo, myEmail), taken, toAddresses);
        // getFromEmailOnly() returns "" instead of null, so isBlank() is the right
        // check.
        String senderEmail = original.getFromEmailOnly();
        if (toAddresses.isEmpty() && !senderEmail.isBlank() && !senderEmail.equalsIgnoreCase(myEmail)) {
            addUntaken(List.of(asOneRecipient(senderEmail)), taken, toAddresses);
        }
        if (toAddresses.isEmpty() && senderEmail.equalsIgnoreCase(myEmail)) {
            addUntaken(extractEmails(original.getRecipientsTo(), myEmail), taken, toAddresses);
        }

        if (replyAll) {
            addUntaken(extractEmails(original.getRecipientsTo(), myEmail), taken, toAddresses);
            addUntaken(extractEmails(original.getRecipientsCc(), myEmail), taken, ccAddresses);
        }

        if (toAddresses.isEmpty())
            toAddresses.add(myEmail);

        return new MailRequest(String.join(", ", toAddresses), String.join(", ", ccAddresses), null, subject,
                quotedBody, List.of(), original.getMessageId(), newReferences);
    }

    public MailRequest createForwardDraft(MessageEntity original, MailContentService.ShownContent content) {
        String originalSubject = original.getSubject();
        String subject = originalSubject != null ? originalSubject : "";
        if (!SubjectNormalizer.startsWithForwardMarker(subject)) {
            subject = "Fwd: " + subject;
        }

        return new MailRequest("", "", null, subject, buildQuotedBody(original, content, "mail.quote.forwardedMessage"),
                List.of(), null, original.getReferences());
    }

    /**
     * The original quoted under the user's text. Its labels and date follow the
     * interface language of the request (Accept-Language), as Outlook and
     * Thunderbird write theirs in their own interface language: the recipient's
     * language is not known. They used to be Czech in every language. The dash
     * frame stays in code, because the composer's attachment reminder
     * (frontend/src/lib/compose/attachmentReminder.ts) finds the end of the user's
     * own text by it.
     *
     * <p>
     * The date is formatted in the language of the bundle that answered
     * ({@code app.locale}), not in the request's: a request with no
     * Accept-Language, or with a language no bundle has, gets the default bundle's
     * labels, and a date in the system's language under them would mix two.
     *
     * <p>
     * A quote of a body with a part missing says so above it, in the text itself:
     * the recipient has only that, and would take the rest for the whole message.
     * One with nothing in it, because the body is withheld or could not be loaded,
     * says that instead: the user would find an empty quote without a reason.
     */
    private String buildQuotedBody(MessageEntity entity, MailContentService.ShownContent content, String headingKey) {
        Locale locale = LocaleContextHolder.getLocale();
        Locale textLocale = Locale.forLanguageTag(message("app.locale", locale));
        String sender = orFallback(entity.getSender(), "mail.message.unknownSender", locale);
        String subject = orFallback(entity.getSubject(), "mail.message.noSubject", locale);
        String date = FORMATTER_SPACE.matcher(QUOTE_DATE.withLocale(textLocale).format(entity.getReceivedAt()))
                .replaceAll(" ");
        String plainContent = content.bodyWithheld() ? "" : HtmlPlainText.of(content.html());
        String note = "";
        if (content.bodyWithheld() || (content.bodyIncomplete() && plainContent.isEmpty())) {
            note = message("mail.quote.unavailable", locale);
        } else if (content.bodyIncomplete()) {
            note = message("mail.quote.incomplete", locale) + "\n\n";
        }
        return "\n\n---------- " + message(headingKey, locale) + " ----------\n"
                + message("mail.quote.from", locale, sender) + "\n" + message("mail.quote.date", locale, date) + "\n"
                + message("mail.quote.subject", locale, subject) + "\n\n" + note + plainContent;
    }

    /**
     * A missing sender or subject reads as the reading pane names it
     * ({@code MessageMapper}), not as "null".
     */
    private String orFallback(@Nullable String value, String fallbackKey, Locale locale) {
        return value == null || value.isBlank() ? message(fallbackKey, locale) : value;
    }

    private String message(String key, Locale locale, Object... args) {
        return messageSource.getMessage(key, args, locale);
    }

    /**
     * Where {@link #createReplyDraft} sends a reply to the message, when that is
     * not its sender: the reading pane names it, so that a reply drawn elsewhere is
     * known before it is written. {@code null} when the reply goes to the sender,
     * also when {@code replyTo} names besides the sender only the user's own
     * address, which a reply leaves out.
     */
    public @Nullable String replyToOtherThanSender(MessageEntity original, @Nullable String replyTo) {
        Set<String> addresses = extractEmails(replyTo, original.getAccount().getEmail());
        String sender = original.getFromEmailOnly();
        return addresses.stream().allMatch(sender::equalsIgnoreCase) ? null : String.join(", ", addresses);
    }

    /**
     * The sender's address as one recipient of the reply. A malformed one can hold
     * a separator: {@code "eve@evil.example, victim"@bank.example} is read without
     * its quotes, and the compose form then showed two valid recipients, the first
     * of them of the sender's choosing. With a blank in place of the separator it
     * stays one recipient, which the form marks and the send refuses, as it does
     * with every other malformed sender.
     */
    private static String asOneRecipient(String senderEmail) {
        return RECIPIENT_SEPARATOR.matcher(senderEmail).replaceAll(" ").strip();
    }

    /** Adds each address no field of the reply holds yet, and marks it taken. */
    private static void addUntaken(Collection<String> addresses, Set<String> taken, List<String> field) {
        for (String address : addresses) {
            if (taken.add(address)) {
                field.add(address);
            }
        }
    }

    /**
     * The addresses of a header field the reply fills in: the ones the compose form
     * accepts, read as a draft reads its own recipients
     * ({@link HeaderAddresses#parseValidTokens}). One malformed address used to
     * cost the whole field, since the strict parse refuses a field over one token.
     */
    private Set<String> extractEmails(@Nullable String rawAddresses, String myEmail) {
        Set<String> emails = new LinkedHashSet<>();
        if (rawAddresses == null || rawAddresses.isBlank())
            return emails;
        for (InternetAddress address : HeaderAddresses.parseValidTokens(rawAddresses)) {
            String email = address.getAddress();
            if (!email.equalsIgnoreCase(myEmail))
                emails.add(email);
        }
        return emails;
    }
}
