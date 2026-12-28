package org.voxrox.mailbackend.feature.mail.service;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.core.dto.WindowedPage;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.exception.ValidationException;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.*;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.mapper.MessageMapper;
import org.voxrox.mailbackend.feature.mail.repository.MessageProtectionRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageReplyToRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.LogMasker;

import module java.base;

@Service
public class MailFacade {

    private static final Logger log = LoggerFactory.getLogger(MailFacade.class);

    private final MessageRepository messageRepository;
    private final MessageMapper mapper;
    private final MailSyncService mailSyncService;
    private final MailContentService mailContentService;
    private final ImapActionService imapActionService;
    private final ImapFolderService imapFolderService;
    private final AttachmentService attachmentService;
    private final AccountService accountService;
    private final MessageService messageService;
    private final MailDraftService mailDraftService;
    private final FolderCountCache folderCountCache;
    private final RemoteImageAllowlistService remoteImageAllowlistService;
    private final ConversationViewService conversationViewService;
    private final RetryTemplate dbWriteRetryTemplate;
    private final FolderEmptyingGuard emptyingGuard;
    private final MessageProtectionRepository protectionRepository;
    private final MessageReplyToRepository replyToRepository;
    private final PendingServerMoveRepository pendingMoves;

    public MailFacade(MessageRepository messageRepository, MessageMapper mapper, MailSyncService mailSyncService,
            MailContentService mailContentService, ImapActionService imapActionService,
            ImapFolderService imapFolderService, AttachmentService attachmentService, AccountService accountService,
            MessageService messageService, MailDraftService mailDraftService, FolderCountCache folderCountCache,
            RemoteImageAllowlistService remoteImageAllowlistService, ConversationViewService conversationViewService,
            @Qualifier("dbWriteRetryTemplate") RetryTemplate dbWriteRetryTemplate, FolderEmptyingGuard emptyingGuard,
            MessageProtectionRepository protectionRepository, MessageReplyToRepository replyToRepository,
            PendingServerMoveRepository pendingMoves) {
        this.messageRepository = messageRepository;
        this.mapper = mapper;
        this.mailSyncService = mailSyncService;
        this.mailContentService = mailContentService;
        this.imapActionService = imapActionService;
        this.imapFolderService = imapFolderService;
        this.attachmentService = attachmentService;
        this.accountService = accountService;
        this.messageService = messageService;
        this.mailDraftService = mailDraftService;
        this.folderCountCache = folderCountCache;
        this.remoteImageAllowlistService = remoteImageAllowlistService;
        this.conversationViewService = conversationViewService;
        this.dbWriteRetryTemplate = dbWriteRetryTemplate;
        this.emptyingGuard = emptyingGuard;
        this.protectionRepository = protectionRepository;
        this.replyToRepository = replyToRepository;
        this.pendingMoves = pendingMoves;
    }

    /*
     * Wraps a local DB write so a transient SQLITE_BUSY (a concurrent writer — a
     * multi-select trash firing several DELETEs at once, or a user action racing
     * the background sync) is retried instead of surfacing as a 500. Each attempt
     * must be self-contained: the wrapped call re-invokes a @Transactional write,
     * so a fresh transaction runs after the previous one rolled back.
     */
    private void withDbWriteRetry(Runnable write) {
        dbWriteRetryTemplate.execute(_ -> {
            write.run();
            return null;
        });
    }

    /*
     * Deliberately not @Transactional (same for prepareForward): fetchContentSafe
     * goes to IMAP when the body is not cached locally — a network round-trip
     * behind the per-account IMAP lock, which a running sync can hold for minutes.
     * A transaction here would pin one of the four pool connections for that long
     * (plus a second one for the REQUIRES_NEW content persister — a pool-deadlock
     * recipe). The reads involved need no shared transaction.
     */
    public MailRequest prepareReply(String stableId, boolean replyAll) {
        MessageEntity original = messageService.getByStableId(stableId).orElseThrow(
                () -> new ResourceNotFoundException("Message not found: " + stableId, "error.message.notFound"));
        MailContentService.ShownContent content = fetchContentSafe(original);
        return mailDraftService.createReplyDraft(original, replyToRepository.addressesOf(original.getId()),
                content.html(), content.bodyIncomplete(), replyAll);
    }

    public MailRequest prepareForward(String stableId) {
        MessageEntity original = messageService.getByStableId(stableId).orElseThrow(
                () -> new ResourceNotFoundException("Message not found: " + stableId, "error.message.notFound"));
        MailContentService.ShownContent content = fetchContentSafe(original);
        return mailDraftService.createForwardDraft(original, content.html(), content.bodyIncomplete());
    }

    /**
     * The account's folders in the order the client shows them, see
     * {@link FolderDisplayOrder}. Only this listing is sorted: the internal callers
     * of {@link ImapFolderService#getFolders} keep the server's order.
     */
    public List<FolderResponse> getFolders(Long accountId) {
        return FolderDisplayOrder.sort(imapFolderService.getFolders(accountId), LocaleContextHolder.getLocale());
    }

    /**
     * What emptying the trash or the junk folder would remove, as the server
     * reports it (#1078). The count the confirmation shows comes from here, not
     * from the client's list, which mirrors only part of the folder.
     */
    public FolderEmptyPreviewResponse previewEmptyFolder(Long accountId, String folderRef) {
        accountService.getAccountOrThrow(accountId);
        requireEmptiable(accountId, folderRef);
        return imapActionService.previewEmptyFolder(accountId, folderRef);
    }

    /**
     * Empties the trash or the junk folder of what it held when its preview was
     * taken (#1078), on the server and locally; see
     * {@link ImapActionService#emptyFolder}.
     * <p>
     * Synchronous, unlike a move or a delete of one message, which is recorded
     * locally and carried out on the server in the background (#1063). Emptying is
     * a rare action the user asks for explicitly and waits on: a failure reaches
     * the user at once, and loses nothing, because the local rows go only once the
     * server has removed their messages (decided 2026-12-07, docs/DECISIONS.md).
     */
    public EmptyFolderResponse emptyFolder(Long accountId, EmptyFolderRequest request) {
        AccountEntity account = accountService.getAccountOrThrow(accountId);
        String folderRef = request.folderRef();
        requireEmptiable(accountId, folderRef);
        String maskedEmail = LogMasker.maskEmail(account.getEmail());
        ImapActionService.EmptiedFolder emptied;
        try {
            emptied = imapActionService.emptyFolder(accountId, folderRef, request.uidValidity(), request.uidNext());
        } catch (RuntimeException e) {
            AuditLog.failure("mail_empty_folder", maskedEmail,
                    "folder=" + folderRef + " " + e.getClass().getSimpleName());
            throw e;
        } finally {
            // Whatever part of it happened changed the folder's size on the server.
            folderCountCache.invalidate(accountId, folderRef);
        }
        AuditLog.success("mail_empty_folder", maskedEmail,
                "folder=" + folderRef + " removed=" + emptied.removed() + " expunge=" + emptied.expunge());
        log.info("{} Folder {} emptied: {} message(s) removed on the server and locally ({}).", LogCategory.IMAP,
                folderRef, emptied.removed(), emptied.expunge());
        if (emptied.refusedLeft() > 0) {
            // Brings the messages the answer tells of to the emptied list (RefusedMoves).
            mailSyncService.syncAndBackfillAsync(account, folderRef, 0);
        }
        return new EmptyFolderResponse(emptied.removed(), emptied.unreadLeft(), emptied.refusedLeft());
    }

    /**
     * Only the trash and the junk folder can be emptied, as the sync recorded their
     * roles. Anything else is refused, the newsletters folder included, which
     * Seznam tags {@code \Junk} although it is not spam.
     */
    private void requireEmptiable(Long accountId, String folderRef) {
        if (!imapFolderService.isRecordedWithRole(accountId, folderRef, FolderRole.TRASH)
                && !imapFolderService.isRecordedWithRole(accountId, folderRef, FolderRole.JUNK)) {
            throw new ValidationException("Folder " + folderRef + " is neither the trash nor the junk folder.",
                    "validation.folder.notEmptiable");
        }
    }

    /**
     * Synchronous pre-validation for {@code POST /drafts/{stableId}/send}. Verifies
     * that the draft exists, belongs to the given account and actually lives in the
     * Drafts folder. An account mismatch is reported as 404 (not 403) so that the
     * existence of other users' messages is not leaked.
     */
    public MessageEntity verifyDraftForSend(Long accountId, String stableId) {
        MessageEntity entity = messageService.getByStableId(stableId).orElseThrow(
                () -> new ResourceNotFoundException("Draft not found: " + stableId, "error.draft.notFound"));
        if (!entity.getAccount().getId().equals(accountId)) {
            throw new ResourceNotFoundException("Draft not found: " + stableId, "error.draft.notFound");
        }
        String draftsFolder = imapFolderService.findFolderNameByRoleOrThrow(accountId, FolderRole.DRAFTS);
        if (!draftsFolder.equals(entity.getFolderName())) {
            throw new ValidationException("Message " + stableId + " is not in the Drafts folder",
                    "validation.draft.notInDrafts", stableId);
        }
        return entity;
    }

    /**
     * Lists drafts for the given account — internally resolves the IMAP Drafts
     * folder (by role) and delegates to the standard paginated load.
     */
    public Page<MailSummaryResponse> listDrafts(Long accountId, int page, int size) {
        String draftsFolder = imapFolderService.findFolderNameByRoleOrThrow(accountId, FolderRole.DRAFTS);
        return getEmails(accountId, draftsFolder, page, size);
    }

    public Page<MailSummaryResponse> getEmails(Long accountId, String folderName, int page, int size) {
        AccountEntity account = accountService.getAccountOrThrow(accountId);

        // Periodic sync (new mail, flag updates, optional page-0 backfill) runs in
        // the background — the user gets cached data immediately.
        mailSyncService.syncAndBackfillAsync(account, folderName, page);

        // Fast path: if the cached server count is still hot AND the requested page
        // fits within the locally cached rows, serve everything from the DB without
        // opening IMAP. This is the common case (page 0 of a warm folder) and
        // matters for clickability — the alternative is a 100–500 ms round-trip per
        // page navigation.
        long localCount = messageRepository.countByAccountIdAndFolderName(accountId, folderName);
        long needed = ((long) page + 1) * size;
        // Before the server's count, which can take a while: a move carried out in
        // between is then taken off a count that no longer holds it, and the local
        // count below catches that. Read after it, the move was in the count and no
        // longer among the waiting ones, and the total held a message that was gone.
        long waiting = pendingMoves.countWaiting(accountId, folderName);
        OptionalLong cached = folderCountCache.get(accountId, folderName);

        OptionalLong serverCount;
        if (cached.isPresent() && needed <= localCount) {
            serverCount = cached;
        } else {
            // Either the count is stale OR the page falls beyond the local window —
            // open IMAP for a fresh count, and lazy-fetch the missing range if
            // required so the user can browse as deep as the local window
            // without us mirroring it up front. Catches the narrow runtime-exception band
            // (IMAP wrappers throw RuntimeException for connection issues); checked
            // exceptions are handled inside the helper.
            try {
                serverCount = mailSyncService.fetchServerCountAndEnsurePageLocally(account, folderName, page, size);
            } catch (RuntimeException e) {
                log.warn("{} Server count unavailable for account {} folder {} ({}); serving local cache only.",
                        LogCategory.SYNC, accountId, folderName, e.getMessage());
                serverCount = cached;
            }
        }

        Pageable pageable = PageRequest.of(page, size);
        Page<MailSummaryResponse> localPage = messageRepository.findSummariesByAccountAndFolder(accountId, folderName,
                pageable);
        // The count stays the server's; the pager ends where the lazy fetch stops
        // extending the mirror (B1-9).
        long total = serverCount.isPresent()
                ? withoutWaitingMoves(serverCount.getAsLong(), waiting, localCount)
                : localCount;
        return new WindowedPage<>(localPage.getContent(), pageable, total, mailSyncService.listingDepth());
    }

    /**
     * The server's count without the messages the user has moved or deleted out of
     * the folder and the server still holds (#1063). Their rows are gone here, so
     * counting them promised a page with nothing on it: "page 2 of 3" right after
     * the delete that emptied page 3, and for as long as the server could not be
     * reached. Never below what is held locally: between the server's answer to a
     * move and the end of its record the move is missing from the count already.
     */
    private static long withoutWaitingMoves(long serverCount, long waiting, long localCount) {
        return waiting == 0 ? serverCount : Math.max(serverCount - waiting, localCount);
    }

    /**
     * Conversation-grouped folder listing; see
     * {@link ConversationViewService#getConversations}.
     */
    public Page<ConversationSummaryResponse> getConversations(Long accountId, String folderName, int page, int size) {
        return conversationViewService.getConversations(accountId, folderName, page, size);
    }

    @Transactional(readOnly = true)
    public Page<MailSummaryResponse> searchEmails(Long accountId, String query, int page, int size) {
        return messageService.search(accountId, query, page, size).map(mapper::withDisplayFallbacks);
    }

    /**
     * Returns the message detail — headers, flags and attachment metadata — from
     * the local DB only. The body is not part of it: {@link #getMessageContentOnly}
     * serves it and fetches it from IMAP when it is not cached yet. Keeping the
     * network out of the detail means it never waits on the mail server, and a
     * client asking for both at once no longer fetches an uncached body twice.
     */
    @Transactional(readOnly = true)
    public MailDetailResponse getEmailDetailByStableId(String stableId) {
        /*
         * findByStableIdWithAttachments loads attachments via JOIN FETCH in a single
         * query instead of lazy N+1 selects.
         */
        MessageEntity entity = messageRepository.findByStableIdWithAttachments(stableId).orElseThrow(
                () -> new ResourceNotFoundException("Message not found: " + stableId, "error.message.notFound"));
        String replyTo = mailDraftService.replyToOtherThanSender(entity, replyToRepository.addressesOf(entity.getId()));
        return mapper.toDto(entity, protectionRepository.kindOf(entity.getId()), replyTo);
    }

    /**
     * The thread a conversation row expands into, scoped to that row's view; see
     * {@link ConversationViewService#getThread}.
     */
    public ThreadResponse getThread(Long accountId, String threadId, @Nullable String folderRef) {
        return conversationViewService.getThread(accountId, threadId, folderRef);
    }

    /*
     * Deliberately not @Transactional (same for moveToFolder): the folder
     * resolution can fall back to a live IMAP LIST behind the per-account lock, and
     * the only local write is the single-statement delete inside executeMove, which
     * manages its own short transaction. Holding a write transaction across the
     * IMAP wait would stall every other writer on the single-writer SQLite.
     */
    public void moveToTrash(String stableId) {
        MessageEntity entity = messageService.getByStableId(stableId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found for deletion: " + stableId,
                        "error.message.notFound"));

        Long accountId = entity.getAccount().getId();

        String trashFolderName = imapFolderService.findFolderNameByRoleOrThrow(accountId, FolderRole.TRASH);

        /*
         * A message already sitting in the trash cannot be "moved to trash" again — a
         * trash→trash IMAP MOVE is a server-side no-op, so the message survives on the
         * server and the next folder sync resurrects the locally deleted row. Delete in
         * trash therefore means permanent delete (\Deleted + EXPUNGE).
         */
        if (trashFolderName.equals(entity.getFolderName())) {
            executePurge(entity);
            return;
        }

        executeMove(entity, trashFolderName, "mail_trash");
    }

    /**
     * Permanent delete for a message already in the trash folder: sync local delete
     * + async server expunge + audit log. Same local-write-first ordering as
     * {@link #executeMove} — the provider action is dispatched only once the local
     * delete has committed — and the same record kept until the server has expunged
     * the message.
     */
    private void executePurge(MessageEntity entity) {
        Long accountId = entity.getAccount().getId();
        String folderName = entity.getFolderName();
        String stableId = entity.getStableId();

        withDbWriteRetry(() -> messageService.deleteByUser(stableId, null));
        imapActionService.hardDeleteAsync(accountId, folderName, entity.getUid());

        AuditLog.success("mail_purge", LogMasker.maskEmail(entity.getAccount().getEmail()),
                "stable_id=" + stableId + " folder=" + folderName);
        log.info("{} Message {} permanently deleted from {} (deleted locally, provider expunge dispatched).",
                LogCategory.DATABASE, stableId, folderName);
    }

    /**
     * Moves the message to a user-selected folder. Validation runs synchronously
     * (folder existence, source != target); the actual provider action runs
     * asynchronously. The local entity is deleted immediately and reappears after
     * the target folder sync according to the provider.
     * <p>
     * The source folder corresponds to {@code entity.getFolderName()}; the target
     * is supplied by the caller as an opaque folderRef chosen by the client from
     * the folder list.
     */
    public void moveToFolder(String stableId, String targetFolderRef) {
        if (targetFolderRef == null || targetFolderRef.isBlank()) {
            throw new ValidationException("Target folder must not be empty.", "validation.mail.targetFolderRequired");
        }
        MessageEntity entity = messageService.getByStableId(stableId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found for move: " + stableId,
                        "error.message.notFound"));

        Long accountId = entity.getAccount().getId();
        String sourceFolder = entity.getFolderName();

        if (sourceFolder.equals(targetFolderRef)) {
            throw new ValidationException("Source and target folders are the same: " + targetFolderRef,
                    "validation.mail.sameSourceAndTargetFolder", targetFolderRef);
        }

        /*
         * Verify the target folder against the provider folder list. Look up by
         * folderRef (not role), because the user moves to a specific folder.
         */
        boolean targetExists = imapFolderService.getFolders(accountId).stream()
                .anyMatch(f -> targetFolderRef.equals(f.folderRef()));
        if (!targetExists) {
            throw new ResourceNotFoundException("Target folder does not exist: " + targetFolderRef,
                    "error.folder.notFoundOnServer");
        }

        executeMove(entity, targetFolderRef, "mail_move");
    }

    /**
     * Shared path for moving a message between folders: sync local delete + async
     * provider move + audit log. Called from {@link #moveToTrash} and
     * {@link #moveToFolder}; the only difference is the audit action name.
     */
    private void executeMove(MessageEntity entity, String targetFolder, String auditAction) {
        Long accountId = entity.getAccount().getId();
        String sourceFolder = entity.getFolderName();
        String stableId = entity.getStableId();

        /*
         * Local delete first — it commits in its own transaction, so the provider
         * action is only dispatched once the local write has definitely succeeded. The
         * previous order dispatched from inside a still-open transaction: a rollback
         * after the dispatch left the server-side move running anyway and the local row
         * resurrected.
         *
         * The same transaction records the move as not yet carried out by the server
         * (#1063), and the server write deletes the record once the server has. A write
         * that fails leaves it, so the folder's next sync moves the message again, and
         * no download brings it back here meanwhile. Before, a failed write was logged
         * and dropped: the sync then downloaded the message back, undoing the move, or,
         * for the newest message of the folder, never did, leaving it gone here and
         * still on the server. The record also takes the flags the server has not
         * stored yet, whose mark goes with the row, and every attempt at the move
         * stores them first.
         *
         * Not while the source folder is being emptied (#1078): the emptying could not
         * spare a move it did not see, and would expunge the message the user moved
         * out. The move is refused with a 409 then, before anything is recorded.
         */
        emptyingGuard.recordMoveOut(accountId, sourceFolder,
                () -> withDbWriteRetry(() -> messageService.deleteByUser(stableId, targetFolder)));
        imapActionService.moveOnServerAsync(accountId, sourceFolder, entity.getUid());

        AuditLog.success(auditAction, LogMasker.maskEmail(entity.getAccount().getEmail()),
                "stable_id=" + stableId + " from=" + sourceFolder + " to=" + targetFolder);
        log.info("{} Message {} moved from {} to {} (deleted locally, provider action dispatched).",
                LogCategory.DATABASE, stableId, sourceFolder, targetFolder);
    }

    /*
     * Deliberately not @Transactional: the local flag update commits in its own
     * short transaction (MessageService.updateFlagByUser), so by the time the async
     * server action is dispatched the local write is durable — a rollback can no
     * longer undo it while the server-side flag change proceeds.
     *
     * That transaction also marks the flag as waiting for the server (#1063), and
     * the server write clears the mark once the server has stored the value. A
     * write that fails leaves it, so the folder's next sync writes the flag again
     * and its reconciliation does not undo the change meanwhile. Before, a failed
     * write was logged and dropped: a server without CONDSTORE then put the old
     * value back on the next sync, and one with it never reported the message
     * again.
     */
    public void updateMessageFlag(String stableId, MessageFlag flag, boolean value) {
        MessageEntity entity = messageService.getByStableId(stableId)
                .orElseThrow(() -> new ResourceNotFoundException("Message not found for flag update: " + stableId,
                        "error.message.notFound"));

        withDbWriteRetry(() -> messageService.updateFlagByUser(stableId, flag, value));

        imapActionService.writePendingFlagsAsync(entity.getAccount().getId(), entity.getFolderName(), entity.getUid());
    }

    public InputStream getAttachment(String stableId, String partPath) {
        return attachmentService.getAttachmentStreamByStableId(stableId, partPath);
    }

    /**
     * All-or-nothing endpoint for the message content itself. On failure the
     * exception propagates — the caller (controller) lets it fall through to
     * {@code GlobalExceptionHandler}, which returns a ProblemDetail with
     * {@code errorCode}. No error-fallback strings in the {@code content} field;
     * the two deliberate substitutions are the sentences {@link MailContentService}
     * serves as the canonical content of a body it cannot show: one over the byte
     * cap (B1-1), and one of a message encrypted in S/MIME or OpenPGP. Either one
     * comes with {@code bodyWithheld} set, which is how the composer knows not to
     * open such a draft for editing: it would take the sentence as the draft's
     * body, and the first save would replace the draft on the server with it
     * (content-rendering audit, F6).
     */
    public MailContentResponse getMessageContentOnly(String stableId) {
        MessageEntity entity = messageService.getByStableId(stableId).orElseThrow(
                () -> new ResourceNotFoundException("Message not found: " + stableId, "error.message.notFound"));
        MailContentService.ShownContent content = mailContentService.getOrFetchMessageContent(entity.getId());
        // Metadata for the remote-image opt-in (audit F2): the bare sender is the
        // allow-list key, and whether it is already trusted lets the client auto-load.
        // Not in junk: the key is the spoofable From, and a message forged in a
        // trusted sender's name is exactly what a server files there. Auto-loading
        // its images would confirm the open to whoever forged it, so the list is
        // neither applied nor offered for extension from such a message.
        String senderEmail = entity.getFromEmailOnly();
        Long accountId = entity.getAccount().getId();
        boolean trustOffered = !imapFolderService.isRecordedWithRole(accountId, entity.getFolderName(),
                FolderRole.JUNK);
        boolean allowed = trustOffered && remoteImageAllowlistService.isAllowed(accountId, senderEmail);
        return new MailContentResponse(content.html(), content.bodyWithheld(), content.bodyIncomplete(), senderEmail,
                allowed, trustOffered);
    }

    /**
     * Per-item isolation for reply/forward drafts: if the current content cannot be
     * loaded, the draft is not abandoned — it uses the cached DB version or an
     * empty string. The caller (UI) may surface a user-friendly hint, but the draft
     * is functional. An oversized body (B1-1) quotes as empty — never as the
     * "message too large" placeholder (see
     * {@link MailContentService#getOrFetchQuotableContent}).
     * <p>
     * The failure is logged loudly with a full stack trace — this is not a "silent
     * fallback".
     */
    private MailContentService.ShownContent fetchContentSafe(MessageEntity entity) {
        try {
            return mailContentService.getOrFetchQuotableContent(entity.getId());
        } catch (MailOperationException | ResourceNotFoundException e) {
            log.warn("{} Unable to load content for draft (message {}, {}): {}", LogCategory.SYNC, entity.getStableId(),
                    e.getCode(), e.getMessage(), e);
            return new MailContentService.ShownContent(Objects.requireNonNullElse(entity.getContent(), ""), false,
                    false);
        }
    }
}
