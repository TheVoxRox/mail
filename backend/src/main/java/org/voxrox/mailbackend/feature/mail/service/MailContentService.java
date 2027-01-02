package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.Message;
import jakarta.mail.MessagingException;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageIncompleteBodyRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageProtectionRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.util.HtmlSanitizer;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.MimePartExtractor;

import module java.base;

@Service
public class MailContentService {
    private static final Logger log = LoggerFactory.getLogger(MailContentService.class);

    private final MessageFolderReader folderReader;
    private final MessageRepository messageRepository;
    private final MessageContentPersister contentPersister;
    private final MessageSource messageSource;
    private final SyncCrashGuard crashGuard;
    private final MessageProtectionRepository protectionRepository;
    private final MessageIncompleteBodyRepository incompleteBodyRepository;

    public MailContentService(MessageFolderReader folderReader, MessageRepository messageRepository,
            MessageContentPersister contentPersister, MessageSource messageSource, SyncCrashGuard crashGuard,
            MessageProtectionRepository protectionRepository,
            MessageIncompleteBodyRepository incompleteBodyRepository) {
        this.folderReader = folderReader;
        this.messageRepository = messageRepository;
        this.contentPersister = contentPersister;
        this.messageSource = messageSource;
        this.crashGuard = crashGuard;
        this.protectionRepository = protectionRepository;
        this.incompleteBodyRepository = incompleteBodyRepository;
    }

    /**
     * IMAP fetch result. {@code html} is the sanitized body, {@code incomplete}
     * when a part of it is missing; {@code oversize} marks a body over the
     * extractor's byte cap (audit B1-1) or the sanitizer's limits (B1-37), in which
     * case {@code html} is empty and the caller serves
     * {@link #oversizePlaceholder()}. {@code protection} is how the message on the
     * server is signed or encrypted; when it
     * {@linkplain MessageProtection#hidesContent() hides the content}, {@code html}
     * is empty and the caller serves
     * {@link #protectedPlaceholder(MessageProtection)}. Package-private for tests.
     */
    record FetchedBody(String html, boolean incomplete, boolean unsent, boolean oversize,
            MessageProtection protection) {
        private static final FetchedBody OVERSIZE = new FetchedBody("", false, false, true, MessageProtection.NONE);
    }

    /**
     * What versions up to 0.2.3 stored for a text the sanitizer failed on, as if
     * the sender had written it. Such a body is read from the server again, where
     * the missing text is now told as missing. With its style, which no sender's
     * text keeps, so a message that quotes the sentence is not taken for one.
     */
    static final String BLOCKED_BY_OLDER_VERSION = "<div style='color: red; padding: 10px; border: 1px solid red;"
            + " font-family: sans-serif;'>Email content was blocked for security reasons.</div>";

    /**
     * What the content endpoint serves for a message: its sanitized body, or, when
     * {@code bodyWithheld} is set, the localized sentence that stands in for a body
     * the app cannot show, one too large (audit B1-1, B1-37) or one of an encrypted
     * message ({@link MessageProtection#hidesContent()}). The flag lets a caller
     * tell the two apart without reading the text: a draft reopened for editing
     * must not take the sentence as its body (content-rendering audit, F6).
     *
     * <p>
     * {@code bodyIncomplete} says that the body is not the whole one, since a part
     * of it was too large, damaged or not sent. The reader is told, and such a
     * draft is not opened for editing either: a save would write over what the app
     * never read.
     */
    public record ShownContent(String html, boolean bodyWithheld, boolean bodyIncomplete) {
        static ShownContent body(String html, boolean incomplete) {
            return new ShownContent(html, false, incomplete);
        }

        static ShownContent withheld(String sentence) {
            return new ShownContent(sentence, true, false);
        }
    }

    /**
     * Main entry point for retrieving message content. If it is not in the DB,
     * fetches it from IMAP.
     * <p>
     * Errors are <strong>not suppressed</strong> — typed exceptions propagate:
     * <ul>
     * <li>{@link ResourceNotFoundException} — the message does not exist in the DB,
     * or has already been deleted on the server (UID has no matching message on
     * IMAP).</li>
     * <li>{@link MailOperationException} — IMAP communication failure, MIME parsing
     * failure, or an unexpected internal error. The caller (typically a controller)
     * lets it bubble up to GlobalExceptionHandler which returns ProblemDetail.</li>
     * </ul>
     * A body over the extractor's byte cap (audit B1-1) or the limits of what a
     * message may grow to (B1-37) is not an error: the method returns a localized
     * placeholder and persists {@code bodyOversize} so later opens skip IMAP
     * entirely. Neither is a message encrypted in S/MIME or OpenPGP, whose content
     * the app cannot show ({@link MessageProtection#hidesContent()}): the method
     * returns a localized sentence saying so, without IMAP once the message's
     * protection is stored. Either sentence comes back with
     * {@link ShownContent#bodyWithheld()} set.
     */
    public ShownContent getOrFetchMessageContent(Long messageInternalId) {
        return getOrFetch(messageInternalId, true);
    }

    /**
     * Body for quoting into a reply/forward draft. Identical to
     * {@link #getOrFetchMessageContent} except a body that cannot be shown,
     * oversized (B1-1) or encrypted, quotes as an empty string — quoting the
     * placeholder would send that sentence to the recipient as if it were the
     * original text. A body with a part missing comes with
     * {@link ShownContent#bodyIncomplete()} set, which the quote has to say.
     */
    public ShownContent getOrFetchQuotableContent(Long messageInternalId) {
        return getOrFetch(messageInternalId, false);
    }

    private ShownContent getOrFetch(Long messageInternalId, boolean withPlaceholders) {
        MessageEntity messageEntity = messageRepository.findById(messageInternalId)
                .orElseThrow(() -> new ResourceNotFoundException("Message id=" + messageInternalId + " not found.",
                        "error.message.notFound"));

        if (messageEntity.isBodyOversize()) {
            // B1-1: the body blew the extractor's byte cap on an earlier open.
            // Answer without touching IMAP again.
            return ShownContent.withheld(withPlaceholders ? oversizePlaceholder() : "");
        }

        String content = messageEntity.getContent();
        if (content != null && !content.isBlank() && !content.contains(BLOCKED_BY_OLDER_VERSION)) {
            return ShownContent.body(content, incompleteBodyRepository.existsById(messageInternalId));
        }

        /*
         * An encrypted message has no body the app can show, and the sync recorded that
         * when it stored the message (V4), so the sentence needs no IMAP. Read only
         * past the cache: a body cached above is never one of these.
         */
        MessageProtection stored = protectionRepository.kindOf(messageInternalId);
        if (stored.hidesContent()) {
            return ShownContent.withheld(withPlaceholders ? protectedPlaceholder(stored) : "");
        }

        Long accountId = messageEntity.getAccount().getId();
        /*
         * A paused account (SyncCrashGuard) downloads no body. The restarted app opens
         * the message it showed again, so a body that ends the process would come back
         * the same way a sync does; the user resumes the account with a manual sync,
         * which the message names.
         */
        if (crashGuard.isPaused(accountId)) {
            throw new MailOperationException(ErrorCode.MAIL_ACCOUNT_SYNC_PAUSED,
                    "Body not downloaded: the account's sync is paused after repeated crashes.", HttpStatus.CONFLICT,
                    "error.mail.accountSyncPaused");
        }

        log.info("{} Body missing. Fetching from IMAP server (uid={}, folder={})", LogCategory.SYNC,
                messageEntity.getUid(), messageEntity.getFolderName());

        long startTime = System.currentTimeMillis();

        /*
         * The network operation runs outside the main transaction. MessagingException
         * is translated by ImapFolderExecutor; IOException is wrapped here because
         * ImapFolderAction does not declare it. The crash guard counts a process that
         * ends in it, or in storing what it brought, as one that ended during the
         * account's sync: a body that ends the process while it is stored is not
         * stored, and opening it does the same again.
         */
        return crashGuard.whileFetching(accountId, () -> {
            FetchedBody fetched = readBody(messageEntity);
            log.debug("{} Fetched and sanitized in {} ms", LogCategory.SYNC, System.currentTimeMillis() - startTime);
            return keep(messageEntity, stored, fetched, withPlaceholders);
        });
    }

    /**
     * Reads the body from the server and sanitizes it, or returns {@code null} when
     * the message is no longer there.
     */
    private @Nullable FetchedBody readBody(MessageEntity messageEntity) {
        return folderReader.read(messageEntity, (_, uidFolder) -> {
            Message message = uidFolder.getMessageByUID(messageEntity.getUid());
            if (message == null) {
                return null; // signal to outer code: the message is no longer on the server
            }
            try {
                MessageProtection protection = MimePartExtractor.protectionOf(message);
                if (protection.hidesContent()) {
                    return new FetchedBody("", false, false, false, protection);
                }
                try {
                    return readTexts(message, protection, false);
                } catch (HtmlSanitizer.BodyTooLargeException e) {
                    log.info("{} {} (uid={}); choosing its texts again.", LogCategory.SYNC, e.getMessage(),
                            messageEntity.getUid());
                }
                return readTexts(message, protection, true);
            } catch (HtmlSanitizer.BodyTooLargeException e) {
                log.warn("{} {} (uid={})", LogCategory.SYNC, e.getMessage(), messageEntity.getUid());
                return FetchedBody.OVERSIZE;
            } catch (IOException | RuntimeException e) {
                // RuntimeException too: a malformed MIME structure can throw an
                // unchecked JavaMail error. Wrap it so the caller gets a typed
                // mail error instead of a 500.
                throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "Error while extracting message text",
                        e);
            }
        });
    }

    /**
     * @param again
     *            whether the sanitizer refused a text the first reading chose. The
     *            texts are then chosen by what it takes, so that the plain form of
     *            that text is shown, or the others without it. What it refuses even
     *            so, for its pictures, is left out here, unless it is the first.
     */
    private static FetchedBody readTexts(Message message, MessageProtection protection, boolean again)
            throws MessagingException, IOException {
        MimePartExtractor.ExtractedBody body = again
                ? MimePartExtractor.extractBodySanitizing(message)
                : MimePartExtractor.extractBody(message);
        if (body.oversize()) {
            return FetchedBody.OVERSIZE;
        }
        // Only walk the MIME tree for pictures when a text actually
        // references a cid: image — the common case (no embedded images)
        // stays a single extraction pass, and only referenced parts are
        // ever read.
        Set<String> referencedCids = new HashSet<>();
        for (MimePartExtractor.BodyText text : body.texts()) {
            if (text.isHtml()) {
                referencedCids.addAll(HtmlSanitizer.referencedCids(text.text()));
            }
        }
        MimePartExtractor.InlineImages pictures = referencedCids.isEmpty()
                ? MimePartExtractor.InlineImages.NONE
                : MimePartExtractor.collectInlineImages(message, referencedCids);
        List<String> rendered = renderTexts(body.texts(), new HtmlSanitizer.MessageRoom(pictures.images()), again);
        boolean incomplete = body.incomplete() || pictures.lost() || rendered.size() < body.texts().size();
        // One text, as most messages have, is not copied again.
        String html = rendered.size() == 1 ? rendered.getFirst() : String.join("<br>", rendered);
        return new FetchedBody(html, incomplete, body.unsent(), false, protection);
    }

    /** Stores what the reading brought, and says what to show. */
    private ShownContent keep(MessageEntity messageEntity, MessageProtection stored, @Nullable FetchedBody fetched,
            boolean withPlaceholders) {
        Long messageInternalId = messageEntity.getId();
        if (fetched == null) {
            log.warn("{} Message uid={} no longer exists on the server.", LogCategory.SYNC, messageEntity.getUid());
            throw new ResourceNotFoundException(
                    "Message uid=" + messageEntity.getUid() + " no longer exists on the server.",
                    "error.message.goneFromServer");
        }

        if (fetched.oversize()) {
            log.warn("{} Body of uid={} is too large to show; persisting the oversize flag (audit B1-1).",
                    LogCategory.SYNC, messageEntity.getUid());
            try {
                contentPersister.markBodyOversize(messageInternalId);
            } catch (RuntimeException e) {
                // The flag only spares later opens the bounded re-fetch; a transient
                // persist failure must not turn the placeholder into a 500.
                log.warn("{} Could not persist the oversize flag for id={}: {}", LogCategory.SYNC, messageInternalId,
                        e.getMessage());
            }
            return ShownContent.withheld(withPlaceholders ? oversizePlaceholder() : "");
        }

        if (fetched.protection() != MessageProtection.NONE && fetched.protection() != stored) {
            recordProtection(messageInternalId, fetched.protection());
        }
        if (fetched.protection().hidesContent()) {
            return ShownContent.withheld(withPlaceholders ? protectedPlaceholder(fetched.protection()) : "");
        }

        if (fetched.unsent() || (fetched.html().isEmpty() && fetched.incomplete())) {
            // Not kept, so the next open asks the server again. A part it did not send this
            // time would otherwise be missing for good, and what it brings then must not
            // find the note that one is.
            return ShownContent.body(fetched.html(), true);
        }

        String html = contentPersister.updateLocalCache(messageInternalId, fetched.html(), fetched.incomplete());
        return ShownContent.body(html, fetched.incomplete());
    }

    /**
     * The texts of a body, each as HTML. Each is sanitized by itself, so markup one
     * leaves open cannot reach into the next. A genuine text/plain text is escaped
     * and wrapped, never parsed as HTML, so literal {@code <...>} sequences (code
     * snippets, {@code a<b and c>d}) render verbatim instead of being dropped as
     * bogus tags (F3).
     *
     * @param leaveOut
     *            whether a text after the first that does not fit is left out
     * @throws HtmlSanitizer.BodyTooLargeException
     *             when all of them together would take more memory than a message
     *             may
     */
    private static List<String> renderTexts(List<MimePartExtractor.BodyText> texts, HtmlSanitizer.MessageRoom room,
            boolean leaveOut) {
        List<String> rendered = new ArrayList<>();
        for (MimePartExtractor.BodyText text : texts) {
            try {
                String html = text.isHtml()
                        ? HtmlSanitizer.sanitize(text.text(), room)
                        : HtmlSanitizer.escapePlainText(text.text(), room);
                // Nothing comes back of a text the sanitizer failed on: it is left out, and
                // the body is incomplete.
                if (!html.isEmpty()) {
                    rendered.add(html);
                }
            } catch (HtmlSanitizer.BodyTooLargeException e) {
                if (!leaveOut || rendered.isEmpty()) {
                    throw e;
                }
                log.warn("{} A later text is left out: {}", LogCategory.SYNC, e.getMessage());
            }
        }
        return rendered;
    }

    /**
     * Localized "message too large" placeholder (audit B1-1), rendered through the
     * same plain-text wrapper as a real body so the client content path is
     * identical. Resolved per request locale and never persisted — {@code content}
     * stays NULL, keeping the FTS index free of placeholder text and letting the
     * wording follow the app language.
     */
    private String oversizePlaceholder() {
        String text = messageSource.getMessage("mail.message.bodyTooLarge", new Object[0],
                LocaleContextHolder.getLocale());
        return HtmlSanitizer.escapePlainText(text);
    }

    /**
     * Records the protection the server's copy showed, for a message the sync
     * stored before V4 recorded protections, or whose signature V4 could not tell
     * from its stored rows. Later opens of an encrypted message then skip IMAP, and
     * the detail of a signed one says it is signed. A failure only costs that: it
     * must not turn the body into a 500.
     */
    private void recordProtection(Long messageInternalId, MessageProtection protection) {
        try {
            protectionRepository.upsert(messageInternalId, protection.name());
        } catch (RuntimeException e) {
            log.warn("{} Could not record the protection of id={}: {}", LogCategory.SYNC, messageInternalId,
                    e.getMessage());
        }
    }

    /**
     * Localized sentence in place of a body the app cannot show because the message
     * is encrypted (or wrapped in S/MIME the app cannot open), rendered and kept
     * out of the database like {@link #oversizePlaceholder()}. Literal keys, one
     * per protection, so a key search finds each.
     */
    private String protectedPlaceholder(MessageProtection protection) {
        String key = switch (protection) {
            case OPENPGP_ENCRYPTED -> "mail.message.bodyEncryptedOpenpgp";
            case SMIME_OPAQUE -> "mail.message.bodyOpaqueSmime";
            default -> "mail.message.bodyEncryptedSmime";
        };
        String text = messageSource.getMessage(key, new Object[0], LocaleContextHolder.getLocale());
        return HtmlSanitizer.escapePlainText(text);
    }
}
