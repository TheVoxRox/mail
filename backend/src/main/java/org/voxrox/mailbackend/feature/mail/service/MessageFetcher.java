package org.voxrox.mailbackend.feature.mail.service;

import java.io.UnsupportedEncodingException;

import jakarta.mail.*;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.voxrox.mailbackend.feature.mail.dto.AttachmentResponse;
import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;
import org.voxrox.mailbackend.util.EmailAddresses;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.MimePartExtractor;

import module java.base;

@Service
public class MessageFetcher {
    private static final Logger log = LoggerFactory.getLogger(MessageFetcher.class);
    /**
     * A run of line breaks: what {@link #getHeader} removes to unfold a header, as
     * {@code toFetchedMessage} does from the Message-ID, and what
     * {@link #singleLineSubject} replaces with a space.
     */
    private static final Pattern LINE_BREAKS = Pattern.compile("[\r\n]+");

    public List<FetchedMessage> fetchBatch(Message[] messages, UIDFolder uidFolder, String folderName) {
        if (messages == null || messages.length == 0) {
            return new ArrayList<>();
        }

        /*
         * In JavaMail UIDFolder typically implements IMAPFolder (= Folder), but the
         * interface does not guarantee it — verify the runtime type.
         */
        if (!(uidFolder instanceof Folder folder)) {
            log.error("{} UIDFolder is not an instance of Folder ({}), batch fetch skipped.", LogCategory.IMAP,
                    uidFolder.getClass().getName());
            return new ArrayList<>();
        }

        try {
            FetchProfile fetchProfile = new FetchProfile();
            fetchProfile.add(FetchProfile.Item.ENVELOPE);
            fetchProfile.add(UIDFolder.FetchProfileItem.UID);
            fetchProfile.add(FetchProfile.Item.FLAGS);
            fetchProfile.add(FetchProfile.Item.CONTENT_INFO);
            fetchProfile.add("Message-ID");
            fetchProfile.add("In-Reply-To");
            fetchProfile.add("References");

            folder.fetch(messages, fetchProfile);

            List<FetchedMessage> fetched = new ArrayList<>();
            for (Message message : messages) {
                try {
                    fetched.add(toFetchedMessage(message, uidFolder, folderName));
                } catch (MessagingException | IOException e) {
                    log.error("{} Failed to map a message in {}: {}", LogCategory.IMAP, folderName, e.getMessage());
                }
            }
            return fetched;
        } catch (MessagingException e) {
            log.error("{} Critical IMAP communication error in {}: {}", LogCategory.IMAP, folderName, e.getMessage());
            return new ArrayList<>();
        }
    }

    private FetchedMessage toFetchedMessage(Message message, UIDFolder uidFolder, String folderName)
            throws MessagingException, IOException {
        long uid = uidFolder.getUID(message);

        String subject = singleLineSubject(message);
        String safeSubject = (subject != null && !subject.isBlank()) ? subject : null;

        String sender = null;
        Address[] from = message.getFrom();
        if (from != null && from.length > 0) {
            sender = formatAddress(from[0]);
        }
        String replyTo = replyToOtherThanSender(message, from, uid, folderName);

        String to = joinAddresses(message.getRecipients(Message.RecipientType.TO));
        String cc = joinAddresses(message.getRecipients(Message.RecipientType.CC));
        // Present only on the user's own draft/sent copies — received mail never
        // carries the header. Needed so a reopened draft round-trips its Bcc.
        String bcc = joinAddresses(message.getRecipients(Message.RecipientType.BCC));

        Date date = (message.getReceivedDate() != null) ? message.getReceivedDate() : message.getSentDate();
        LocalDateTime receivedAt = (date != null)
                ? LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault())
                : LocalDateTime.now();

        Flags flags = message.getFlags();
        boolean seen = flags.contains(Flags.Flag.SEEN);
        boolean flagged = flags.contains(Flags.Flag.FLAGGED);
        boolean answered = flags.contains(Flags.Flag.ANSWERED);

        // MIME structure traversal triggers a lazy BODYSTRUCTURE fetch. Some IMAP
        // servers (e.g. Seznam) occasionally return malformed BODYSTRUCTURE for
        // individual messages — persist an envelope-only stub so the message still
        // appears in the list. Opening it retries the body fetch through the content
        // endpoint, which reports its own failure (see MailContentService).
        List<AttachmentResponse> attachments;
        MessageProtection protection;
        try {
            attachments = MimePartExtractor.extractAttachmentMetadata(message, "");
            protection = MimePartExtractor.protectionOf(message);
        } catch (MessagingException | IOException | RuntimeException e) {
            // RuntimeException too: a malformed BODYSTRUCTURE can surface as an
            // unchecked JavaMail error (e.g. getContent() not returning a Multipart),
            // and the list must stay fail-soft — one bad message cannot break the page.
            log.warn(
                    "{} Failed to parse MIME structure for UID {} in {} ({}). "
                            + "Persisting envelope-only stub; body and attachments unavailable until next sync.",
                    LogCategory.IMAP, uid, folderName, e.getMessage());
            attachments = List.of();
            protection = MessageProtection.NONE;
        }

        // Threading headers (In-Reply-To, References, Message-ID) are pre-fetched by
        // the batch FetchProfile, so reads normally hit the cached value. A
        // MessagingException here means the message was expunged on the server
        // between batch fetch and per-message processing and JavaMail tried a lazy
        // re-fetch that failed. We do not want to drop the whole envelope for a
        // missing threading header — record null and continue. Threading just
        // degrades (the message becomes a thread root); subject / sender / date are
        // still useful in the list.
        String inReplyTo = tryReadHeader(message, "In-Reply-To", uid, folderName);
        String references = tryReadHeader(message, "References", uid, folderName);

        String messageId = null;
        if (message instanceof MimeMessage mime) {
            try {
                // Unfolded like the threading headers: Angus returns the envelope's
                // Message-ID as the server sent it, a literal may carry a line break, and a
                // reply carries the Message-ID into its In-Reply-To and References, which
                // MimeMessageBuilder refuses with one (IMAP/SMTP audit §5, from the pass
                // over 1.63). Threading matches it against References stored unfolded.
                String id = mime.getMessageID();
                messageId = id == null ? null : LINE_BREAKS.matcher(id).replaceAll("");
            } catch (MessagingException e) {
                log.warn("{} Failed to read Message-ID for UID {} in {}: {}", LogCategory.IMAP, uid, folderName,
                        e.getMessage());
            }
        }

        return new FetchedMessage(uid, safeSubject, sender, replyTo, to, cc, bcc, receivedAt, seen, flagged, answered,
                messageId, inReplyTo, references, attachments, protection);
    }

    /**
     * The addresses of the message's {@code Reply-To}, joined with {@code ", "}, or
     * {@code null} when a reply to them is a reply to the sender. Most messages
     * carry no {@code Reply-To}, and the envelope the batch fetched then names the
     * author in its place (RFC 9051 §7.5.2). Only addresses the compose form
     * accepts are kept ({@link EmailAddresses}), so a malformed header leaves the
     * reply with the sender, and each once. The names are left out: a reply uses
     * the bare address.
     */
    private static @Nullable String replyToOtherThanSender(Message message, @Nullable Address @Nullable [] from,
            long uid, String folderName) {
        Address[] replyTo;
        try {
            replyTo = message.getReplyTo();
        } catch (MessagingException e) {
            log.warn("{} Failed to read Reply-To for UID {} in {}: {}", LogCategory.IMAP, uid, folderName,
                    e.getMessage());
            return null;
        }
        if (replyTo == null) {
            return null;
        }
        Set<String> addresses = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        List<String> kept = new ArrayList<>();
        for (Address address : replyTo) {
            if (address instanceof InternetAddress ia && EmailAddresses.isValid(ia.getAddress())
                    && addresses.add(ia.getAddress())) {
                kept.add(ia.getAddress());
            }
        }
        if (from != null && from.length > 0 && from[0] instanceof InternetAddress sender && kept.size() == 1
                && kept.getFirst().equalsIgnoreCase(sender.getAddress())) {
            return null;
        }
        return kept.isEmpty() ? null : String.join(", ", kept);
    }

    private @Nullable String joinAddresses(@Nullable Address[] addresses) {
        if (addresses == null || addresses.length == 0)
            return null;
        return String.join(", ", Arrays.stream(addresses).map(MessageFetcher::formatAddress).toArray(String[]::new));
    }

    /**
     * Renders an {@link Address} for display, decoding RFC 2047 encoded-words.
     *
     * Jakarta Mail parses the personal part via
     * {@link InternetAddress#getPersonal()}, which transparently decodes
     * encoded-words (e.g. {@code =?utf-8?q?Tren=C3=BDrk=C3=A1rna?=} →
     * {@code Trenýrkárna}). {@link Address#toString()} returns the raw RFC 5322
     * form, which leaks the encoded-word into the UI. We deliberately build
     * {@code "Personal <email>"} without quoting the personal part so the UI stays
     * clean — round-tripping through RFC 5322 isn't a concern, this is a display
     * label. It is one line: neither an encoded name nor an address, which Angus
     * hands over unchecked ({@link ImapConnectionManager}), brings a line break in.
     */
    static @Nullable String formatAddress(@Nullable Address addr) {
        String label = addressLabel(addr);
        return label == null ? null : LINE_BREAKS.matcher(label).replaceAll(" ");
    }

    private static @Nullable String addressLabel(@Nullable Address addr) {
        if (addr == null) {
            return null;
        }
        if (addr instanceof InternetAddress ia) {
            String personal = ia.getPersonal();
            String email = ia.getAddress();
            if (personal != null && !personal.isBlank()) {
                return email != null && !email.isBlank() ? personal + " <" + email + ">" : personal;
            }
            if (email != null && !email.isBlank()) {
                return email;
            }
        }
        // Non-InternetAddress (rare for IMAP) — best-effort decode of the raw form.
        try {
            return MimeUtility.decodeText(addr.toString());
        } catch (UnsupportedEncodingException e) {
            return addr.toString();
        }
    }

    private @Nullable String tryReadHeader(Message msg, String headerName, long uid, String folderName) {
        try {
            return getHeader(msg, headerName);
        } catch (MessagingException e) {
            log.warn("{} Failed to read header {} for UID {} in {}: {}", LogCategory.IMAP, headerName, uid, folderName,
                    e.getMessage());
            return null;
        }
    }

    /**
     * The message's subject, decoded, on one line. Angus unfolds a subject before
     * it decodes it, so a line break left in one came out of an encoded word
     * ({@code =?UTF-8?Q?Invoice=0D=0Adue?=}) or is one unfolding keeps. A reply and
     * a forward carry the subject into their own, and {@link MimeMessageBuilder}
     * refuses a line break in a header, so a subject stored with one made every
     * reply to the message and every forward of it impossible to save or send
     * (IMAP/SMTP audit §3b, found by the pass over 1.44). A run of line breaks
     * becomes one space, as unfolding leaves one where it removes a fold, so the
     * words on either side stay apart.
     */
    private static @Nullable String singleLineSubject(Message msg) throws MessagingException {
        String subject = msg.getSubject();
        return subject == null ? null : LINE_BREAKS.matcher(subject).replaceAll(" ");
    }

    /**
     * The header's first value, unfolded. Jakarta Mail returns a header as the wire
     * folded it, line break included, and RFC 5322 folds a header past 78
     * characters, which a {@code References} of two Message-IDs usually is. A reply
     * carries the original's {@code References} into its own, and
     * {@link MimeMessageBuilder} refuses a line break in a header, so a value
     * stored folded made every reply to the message impossible to save or send
     * (IMAP/SMTP audit §3b, found by the pass over 1.42). Unfolding is removing the
     * line breaks; {@link MimeUtility#unfold} would keep one the wire escaped with
     * a backslash, which the builder refuses just the same.
     */
    private @Nullable String getHeader(Message msg, String headerName) throws MessagingException {
        String[] headers = msg.getHeader(headerName);
        if (headers != null && headers.length > 0) {
            return LINE_BREAKS.matcher(headers[0]).replaceAll("");
        }
        return null;
    }
}
