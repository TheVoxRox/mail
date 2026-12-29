package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.*;
import jakarta.mail.internet.*;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.exception.MailFailureCause;
import org.voxrox.mailbackend.feature.account.AccountLastError;
import org.voxrox.mailbackend.feature.account.AccountLastErrorCode;
import org.voxrox.mailbackend.feature.account.dto.AccountConnectionDetails;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountConnectionDetailsService;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.MailRequest;
import org.voxrox.mailbackend.feature.mail.dto.SendNotification;
import org.voxrox.mailbackend.feature.mail.dto.SyncNotification;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageCopyRow;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.HeaderAddresses;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.LogMasker;

import module java.base;

@Service
public class SmtpMessageService {

    private static final Logger log = LoggerFactory.getLogger(SmtpMessageService.class);

    private final AccountService accountService;
    private final AccountConnectionDetailsService connectionDetailsService;
    private final AccountRepository accountRepository;
    private final MessageService messageService;
    private final ImapActionService imapActionService;
    private final ImapAppendService appendService;
    private final MailMetrics metrics;
    private final MimeMessageBuilder mimeMessageBuilder;
    private final SmtpTransportFactory transportFactory;
    private final SseNotificationService sseNotificationService;
    private final DraftPersistenceService draftPersistenceService;
    private final RetryTemplate dbWriteRetryTemplate;

    public SmtpMessageService(AccountService accountService, AccountConnectionDetailsService connectionDetailsService,
            AccountRepository accountRepository, MessageService messageService, ImapActionService imapActionService,
            ImapAppendService appendService, MailMetrics metrics, MimeMessageBuilder mimeMessageBuilder,
            SmtpTransportFactory transportFactory, SseNotificationService sseNotificationService,
            DraftPersistenceService draftPersistenceService,
            @Qualifier("dbWriteRetryTemplate") RetryTemplate dbWriteRetryTemplate) {
        this.accountService = accountService;
        this.connectionDetailsService = connectionDetailsService;
        this.accountRepository = accountRepository;
        this.messageService = messageService;
        this.imapActionService = imapActionService;
        this.appendService = appendService;
        this.metrics = metrics;
        this.mimeMessageBuilder = mimeMessageBuilder;
        this.transportFactory = transportFactory;
        this.sseNotificationService = sseNotificationService;
        this.draftPersistenceService = draftPersistenceService;
        this.dbWriteRetryTemplate = dbWriteRetryTemplate;
    }

    /**
     * Sends a composed message over SMTP off the request thread, then files the
     * Sent copy and settles the draft it supersedes.
     *
     * @param supersedesDraftId
     *            stableId of the draft this message was edited from, or
     *            {@code null} for a brand-new message. The draft is hard-deleted
     *            only AFTER successful delivery (the client must not delete it on
     *            the 202 — a failed async send would otherwise leave no copy of the
     *            content); on failure of a brand-new message the content is parked
     *            as a recovery draft instead.
     */
    @Async("userMailExecutor")
    public void sendEmailAsync(Long accountId, MailRequest request, String sendId, @Nullable String supersedesDraftId) {
        log.info("{} Starting e-mail send from account ID: {} for recipient: {}", LogCategory.SMTP, accountId,
                LogMasker.maskRecipients(request.to()));

        Transport transport = null;
        var sample = metrics.startSmtpSend();
        String outcome = MailMetrics.OUTCOME_SUCCESS;

        try {
            AccountConnectionDetails details = connectionDetailsService.getSmtpConnectionDetails(accountId);
            AccountEntity account = accountService.getAccountOrThrow(accountId);
            boolean serverFilesSentCopy = accountService.serverFilesSentCopy(accountId);

            Session session = transportFactory.createSession(details);
            transport = transportFactory.openTransport(accountId, session, details);

            MimeMessage message = mimeMessageBuilder.build(session, account, request,
                    MimeMessageBuilder.AddressPolicy.STRICT, MimeMessageBuilder.BodyFormat.MARKDOWN);
            transport.sendMessage(message, message.getAllRecipients());

            // Delivered. From here the send has happened, so nothing below may report a
            // send failure — that would make the user re-send and double-deliver. Resolve
            // the client's pending state on the fact of delivery, then do best-effort
            // bookkeeping whose failure is logged, not surfaced as a failed send.
            sseNotificationService.broadcast(SendNotification.completed(sendId, accountId));
            Set<FolderOfCopy> answeredIn = markAnswered(accountId, request.inReplyTo());
            try {
                log.info("{} E-mail sent successfully from account ID: {}", LogCategory.SMTP, accountId);
                AuditLog.success("mail_send", LogMasker.maskEmail(account.getEmail()),
                        "to=" + LogMasker.maskRecipients(request.to()));
                fileSentCopy(accountId, serverFilesSentCopy, message);
                if (supersedesDraftId != null && !supersedesDraftId.isBlank()) {
                    draftPersistenceService.deleteSupersededDraft(accountId, supersedesDraftId);
                }
                accountRepository.clearLastErrorIfCodeIn(accountId, AccountLastErrorCode.SEND_PIPELINE_CODES);
            } catch (Exception bookkeepingEx) {
                log.warn("{} Post-send bookkeeping failed for account {} after a successful send: {}", LogCategory.SMTP,
                        accountId, bookkeepingEx.getMessage());
            }
            writeAnsweredToServer(answeredIn);

        } catch (Exception e) {
            outcome = MailMetrics.OUTCOME_FAILURE;
            log.error("{} E-mail send failed from account ID {}", LogCategory.SMTP, accountId, e);
            AuditLog.failure("mail_send", "account=" + accountId, e.getClass().getSimpleName());
            /*
             * A brand-new message has no other copy anywhere once the composer is gone —
             * park it in Drafts before broadcasting the failure so the notification can
             * point at it. An edited draft still exists (its delete runs only post-delivery
             * above), so there is nothing to park.
             */
            String recoveryDraftId = (supersedesDraftId == null || supersedesDraftId.isBlank())
                    ? draftPersistenceService.saveRecoveryDraft(accountId, request)
                    : null;
            recordSendFailure(accountId, sendId, AccountLastErrorCode.SMTP_SEND_FAILED, "Send failed: ", e,
                    recoveryDraftId);
        } finally {
            transportFactory.closeQuietly(transport, accountId);
            metrics.recordSmtpSend(sample, outcome);
        }
    }

    /**
     * Sends an existing draft over SMTP. Pipeline:
     * <ol>
     * <li>Fetch raw MIME from the IMAP Drafts folder (the previous DB state gives
     * us the UID).</li>
     * <li>Detach into an independent {@link MimeMessage} via write-to-bytes +
     * re-parse — this disconnects the message from the IMAP store while preserving
     * all headers including Message-ID, In-Reply-To, References (to keep threading)
     * and the original MIME structure (multipart, encoding, attachments).</li>
     * <li>Clear the {@code \Draft} flag, set the current Date.</li>
     * <li>SMTP send.</li>
     * <li>Append into the Sent folder (best-effort), unless the account's server
     * files the copy itself.</li>
     * <li>Hard delete the original draft from Drafts (best-effort).</li>
     * <li>Mark the message it answers as answered (best-effort).</li>
     * </ol>
     *
     * MIME is deliberately NOT rebuilt from {@link MessageEntity} fields — doing so
     * would drop Message-ID, threading headers and binary fidelity of attachments.
     */
    @Async("userMailExecutor")
    public void sendDraftAsync(Long accountId, String stableId, String sendId) {
        log.info("{} Sending draft {} for account ID: {}", LogCategory.SMTP, stableId, accountId);

        MessageEntity draft;
        try {
            /*
             * Re-load in async context — the controller already validated ownership, but
             * the draft may have been deleted in the meantime (race with another client).
             */
            draft = messageService.getByStableId(stableId).orElse(null);
        } catch (Exception e) {
            log.error("{} Failed to load draft {} for account ID {}", LogCategory.SMTP, stableId, accountId, e);
            AuditLog.failure("mail_send", "account=" + accountId,
                    "draft=" + stableId + " " + e.getClass().getSimpleName());
            recordSendFailure(accountId, sendId, AccountLastErrorCode.DRAFT_SEND_FAILED, "Draft send failed: ", e);
            return;
        }
        if (draft == null || !draft.getAccount().getId().equals(accountId)) {
            log.warn("{} Draft {} no longer exists or does not belong to account {}", LogCategory.SMTP, stableId,
                    accountId);
            sseNotificationService.broadcast(
                    SendNotification.failed(sendId, accountId, AccountLastErrorCode.DRAFT_NOT_FOUND_ON_SERVER.name()));
            return;
        }

        Transport transport = null;
        var sample = metrics.startSmtpSend();
        String outcome = MailMetrics.OUTCOME_SUCCESS;

        try {
            // Read inside the try: getUid() unboxes a Long, so a corrupt draft row with a
            // null UID would NPE. Outside the try that NPE escapes the @Async method with
            // no send_failed broadcast, leaving the client's "sending…" indicator hung.
            String draftFolder = draft.getFolderName();
            long draftUid = draft.getUid();
            String maskedAccountEmail = LogMasker.maskEmail(draft.getAccount().getEmail());

            AccountConnectionDetails details = connectionDetailsService.getSmtpConnectionDetails(accountId);

            Session session = transportFactory.createSession(details);

            Optional<MimeMessage> detachedOpt = appendService.fetchAndDetachMime(accountId, draftFolder, draftUid,
                    session);
            if (detachedOpt.isEmpty()) {
                log.warn("{} Draft UID {} not found in IMAP folder {} (account {})", LogCategory.SMTP, draftUid,
                        draftFolder, accountId);
                outcome = MailMetrics.OUTCOME_FAILURE;
                refuseDraftSend(accountId, stableId, sendId, AccountLastErrorCode.DRAFT_NOT_FOUND_ON_SERVER,
                        "draft_not_found_on_server", "Draft to send was not found on the server.");
                return;
            }
            MimeMessage detached = detachedOpt.get();

            if (recipientsDiffer(expectedRecipients(draft), detached)) {
                log.warn("{} Refusing to send draft {} for account {}: the copy on the server names different"
                        + " recipients than the one stored locally.", LogCategory.SMTP, stableId, accountId);
                outcome = MailMetrics.OUTCOME_FAILURE;
                refuseDraftSend(accountId, stableId, sendId, AccountLastErrorCode.DRAFT_CHANGED_ON_SERVER,
                        "draft_changed_on_server", "The draft on the server no longer matches the one stored here.");
                return;
            }

            // Clear \Draft — a sent message is no longer a draft. Saving updates the
            // top-level headers only: the draft is an UntouchedDraft, whose content
            // goes out as the server holds it, never parsed into parts (B1-18).
            detached.setFlag(Flags.Flag.DRAFT, false);
            detached.setSentDate(Date.from(Instant.now()));
            detached.saveChanges();

            boolean serverFilesSentCopy = accountService.serverFilesSentCopy(accountId);
            transport = transportFactory.openTransport(accountId, session, details);
            transport.sendMessage(detached, detached.getAllRecipients());

            // Delivered. Everything below is post-send bookkeeping whose failure must not
            // be reported as a send failure — worse still here than in sendEmailAsync,
            // since a re-send has no draft to launch from once the delete below runs.
            sseNotificationService.broadcast(SendNotification.completed(sendId, accountId));
            log.info("{} Draft {} sent successfully from account ID: {}", LogCategory.SMTP, stableId, accountId);
            AuditLog.success("mail_send", maskedAccountEmail, "draft=" + stableId);
            Set<FolderOfCopy> answeredIn = markAnswered(accountId, draft.getInReplyTo());
            try {
                fileSentCopy(accountId, serverFilesSentCopy, detached);
                /*
                 * Hard-delete the old draft from Drafts. The message has already been sent, so
                 * a duplicate is a smaller evil than a false failure.
                 */
                imapActionService.hardDelete(accountId, draftFolder, draftUid);
                messageService.deleteByStableId(stableId);
                draftPersistenceService.setAsideTypedRecipients(accountId, draft.getMessageId());
                accountRepository.clearLastErrorIfCodeIn(accountId, AccountLastErrorCode.SEND_PIPELINE_CODES);
            } catch (Exception bookkeepingEx) {
                log.warn("{} Post-send bookkeeping failed for sent draft {} (UID {} in {}): {}", LogCategory.SMTP,
                        stableId, draftUid, draftFolder, bookkeepingEx.getMessage());
            }
            writeAnsweredToServer(answeredIn);
        } catch (Exception e) {
            outcome = MailMetrics.OUTCOME_FAILURE;
            log.error("{} Failed to send draft {} from account ID {}", LogCategory.SMTP, stableId, accountId, e);
            AuditLog.failure("mail_send", "account=" + accountId,
                    "draft=" + stableId + " " + e.getClass().getSimpleName());
            recordSendFailure(accountId, sendId, AccountLastErrorCode.DRAFT_SEND_FAILED, "Draft send failed: ", e);
        } finally {
            transportFactory.closeQuietly(transport, accountId);
            metrics.recordSmtpSend(sample, outcome);
        }
    }

    /** A folder holding a copy of the message that was answered. */
    private record FolderOfCopy(Long accountId, String folderName) {
    }

    /**
     * Marks the message this one answers as answered, as Outlook and Thunderbird
     * do. The flag was only ever read from the server, so a reply written here left
     * the message looking unanswered, here and in every other client.
     *
     * <p>
     * The lists reload on the event a changed folder sends; with no message in it,
     * it announces nothing. Best-effort like the rest of the bookkeeping: the
     * message has gone out, so nothing here may report a failed send. A database
     * another writer holds is asked again, as for the user's own marks: nothing
     * would make up for a mark that was lost.
     *
     * @return the folders whose server has yet to be told, for
     *         {@link #writeAnsweredToServer}
     */
    private Set<FolderOfCopy> markAnswered(Long accountId, @Nullable String inReplyTo) {
        if (inReplyTo == null || inReplyTo.isBlank()) {
            return Set.of();
        }
        Set<FolderOfCopy> folders = new LinkedHashSet<>();
        try {
            for (MessageCopyRow copy : dbWriteRetryTemplate
                    .execute(_ -> messageService.markAnsweredByUser(accountId, inReplyTo.trim()))) {
                folders.add(new FolderOfCopy(copy.accountId(), copy.folderName()));
            }
            for (FolderOfCopy folder : folders) {
                sseNotificationService.broadcast(new SyncNotification("sync_completed", folder.accountId(),
                        folder.folderName(), 0, 0, Instant.now()));
            }
        } catch (Exception e) {
            log.warn("{} Marking the answered message failed for account {} after a successful send: {}",
                    LogCategory.SMTP, accountId, e.getMessage());
        }
        return Collections.unmodifiableSet(folders);
    }

    /**
     * Stores the flag on the server, last: it waits for the account's connection,
     * and the Sent copy, which nothing would repeat, must not wait behind it. A
     * write that fails or never runs is made up by the folder's next sync
     * ({@link ImapActionService#replayPendingFlags}, which never throws).
     */
    private void writeAnsweredToServer(Set<FolderOfCopy> folders) {
        for (FolderOfCopy folder : folders) {
            imapActionService.replayPendingFlags(folder.accountId(), folder.folderName());
        }
    }

    /**
     * Files the Sent copy of a delivered message, unless the account's servers file
     * one themselves (#1145). Gmail and Exchange Online put every message submitted
     * over SMTP into Sent on their own, Exchange under a {@code Message-ID} it
     * mints in place of ours, so an appended copy was a second one there and
     * carried an ID the recipient never saw. Asked before the send, so a failure to
     * find out is a failed send rather than a guess made after one. Best-effort
     * like the rest of the bookkeeping: the append never throws.
     */
    private void fileSentCopy(Long accountId, boolean filedByServer, MimeMessage message) {
        if (filedByServer) {
            log.debug("{} The server of account {} files the Sent copy itself; none appended.", LogCategory.SMTP,
                    accountId);
            return;
        }
        appendService.appendByRole(accountId, FolderRole.SENT, message, true);
    }

    /**
     * Failure tail of the two refusals in {@link #sendDraftAsync}: the draft is
     * gone from the server, or the copy there names other recipients (B1-5). Audits
     * the refusal, records it as the account's last error and tells the client.
     * Unlike {@link #recordSendFailure}, nothing here is caught — no exception
     * caused the refusal, and one thrown while persisting last_error goes to the
     * caller's catch, which reports the send as DRAFT_SEND_FAILED instead.
     */
    private void refuseDraftSend(Long accountId, String stableId, String sendId, AccountLastErrorCode code,
            String auditReason, String detail) {
        AuditLog.failure("mail_send", "account=" + accountId, "draft=" + stableId + " reason=" + auditReason);
        accountRepository.updateLastError(accountId, AccountLastError.of(code, detail), LocalDateTime.now());
        sseNotificationService.broadcast(SendNotification.failed(sendId, accountId, code.name()));
    }

    /**
     * Who the draft should go to, as far as this client knows (IMAP/SMTP audit
     * B1-5). Sending an untouched draft sends the server's copy to the recipients
     * <em>that copy</em> names, so a hostile or compromised IMAP server could add a
     * Bcc to mail the user sends themselves, on the user's own action. What this
     * side means differs by where the draft was written, and the guarantee follows:
     * <ul>
     * <li>Composed here — the recipients the user typed, which
     * {@code DraftPersistenceService} keeps apart from the row for as long as the
     * draft lives, under the Message-ID the save minted, so a server that moves the
     * draft to another folder does not lose them. Not the row: the sync writes that
     * from the server's copy whenever it creates it, which the server can cause at
     * will by withholding APPENDUID, changing UIDVALIDITY or presenting the draft
     * under a new UID.</li>
     * <li>Composed in another client — the row, which comes from the sync, so the
     * check compares the server's copy now against its copy at the last sync. It
     * catches a change made in that window, not one made before this client ever
     * saw the draft.</li>
     * </ul>
     */
    private Set<String> expectedRecipients(MessageEntity draft) {
        return draftPersistenceService.typedRecipients(draft.getAccount().getId(), draft.getMessageId())
                .map(typed -> addressSet(typed.getRecipientsTo(), typed.getRecipientsCc(), typed.getRecipientsBcc()))
                .orElseGet(
                        () -> addressSet(draft.getRecipientsTo(), draft.getRecipientsCc(), draft.getRecipientsBcc()));
    }

    /**
     * Whether the copy fetched from the server addresses anyone
     * {@link #expectedRecipients} does not, or vice versa. Addresses only: display
     * names are cosmetic and a server that rewrites one has changed nothing about
     * where the mail goes. Order and duplicates do not count either — both sides
     * are read as sets.
     */
    private static boolean recipientsDiffer(Set<String> stored, MimeMessage fetched) throws MessagingException {
        Set<String> onServer = new HashSet<>();
        for (Message.RecipientType type : List.of(Message.RecipientType.TO, Message.RecipientType.CC,
                Message.RecipientType.BCC)) {
            Address[] addresses = fetched.getRecipients(type);
            if (addresses == null) {
                continue;
            }
            for (Address address : addresses) {
                onServer.add(normalizeAddress(address.toString()));
            }
        }
        onServer.remove("");
        return !stored.equals(onServer);
    }

    /** The addresses named by raw header fields, lower-cased and de-duplicated. */
    private static Set<String> addressSet(@Nullable String... rawFields) {
        Set<String> addresses = new HashSet<>();
        for (String raw : rawFields) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            // The same tokenizer the harvest and the send path use, so the three cannot
            // drift apart on what counts as an address in a header field.
            for (InternetAddress token : HeaderAddresses.parseValidTokens(raw)) {
                String address = token.getAddress();
                if (address != null && !address.isBlank()) {
                    addresses.add(normalizeAddress(address));
                }
            }
        }
        return addresses;
    }

    /**
     * An address reduced to what decides where mail goes. A display name around it
     * is dropped when one is there to parse; the rest is trimmed and lower-cased,
     * which is stricter than RFC 5321 allows for the local part but is what every
     * mailbox this client meets does.
     */
    private static String normalizeAddress(String raw) {
        InternetAddress[] tokens = HeaderAddresses.parseValidTokens(raw);
        String address = tokens.length == 1 && tokens[0].getAddress() != null ? tokens[0].getAddress() : raw;
        return address.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Shared failure tail of the send pipelines: records last_error with the
     * exception detail and pushes the SSE failure notification for the send the
     * client is watching. Log + audit stay at the call sites — their wording and
     * context differ per pipeline step.
     */
    private void recordSendFailure(Long accountId, String sendId, AccountLastErrorCode code, String messagePrefix,
            Exception e) {
        recordSendFailure(accountId, sendId, code, messagePrefix, e, null);
    }

    private void recordSendFailure(Long accountId, String sendId, AccountLastErrorCode code, String messagePrefix,
            Exception e, @Nullable String recoveryDraftStableId) {
        // The client's pending indicator is resolved only by the SSE event, so the
        // broadcast must run even if persisting last_error fails — otherwise a DB error
        // while recording the failure would leave the send "sending…" forever.
        try {
            MailFailureCause failure = MailFailureCause.classify(e);
            accountRepository.updateLastError(accountId, AccountLastError.of(code,
                    java.util.Map.of(AccountLastErrorCode.CAUSE, failure.name()), messagePrefix + failure),
                    LocalDateTime.now());
        } catch (Exception dbEx) {
            log.error("{} Failed to persist last_error for account {} while recording a send failure: {}",
                    LogCategory.SMTP, accountId, dbEx.getMessage());
        }
        sseNotificationService
                .broadcast(SendNotification.failed(sendId, accountId, code.name(), recoveryDraftStableId));
    }

}
