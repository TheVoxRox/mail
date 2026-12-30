package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.*;
import jakarta.mail.event.MailEvent;

import org.hibernate.StaleObjectStateException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.exception.MailAuthenticationException;
import org.voxrox.mailbackend.exception.MailConnectionException;
import org.voxrox.mailbackend.exception.MailFailureCause;
import org.voxrox.mailbackend.feature.account.AccountLastError;
import org.voxrox.mailbackend.feature.account.AccountLastErrorCode;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity;
import org.voxrox.mailbackend.feature.mail.event.FolderCycleRequestedEvent;
import org.voxrox.mailbackend.feature.mail.event.MailSyncCompletedEvent;
import org.voxrox.mailbackend.feature.mail.event.MailSyncCycleCompletedEvent;
import org.voxrox.mailbackend.feature.mail.event.MailSyncErrorStateChangedEvent;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;
import org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.LogMasker;
import org.voxrox.mailbackend.util.Throwables;

import module java.base;

/**
 * E-mail synchronization orchestrator. Coordinates MessageDownloader (message
 * download) and FlagSyncService (flags and deletions).
 */
@Service
public class MailSyncService {

    private static final Logger log = LoggerFactory.getLogger(MailSyncService.class);

    private final ImapFolderService imapFolderService;
    private final MessageRepository messageRepository;
    private final SyncStateService syncStateService;
    private final SyncLockManager lockManager;
    private final MailboxMaintenanceService maintenanceService;
    private final TransactionTemplate transactionTemplate;
    private final MailClientProperties mailProps;
    private final ApplicationEventPublisher eventPublisher;
    private final MessageDownloader messageDownloader;
    private final FlagSyncService flagSyncService;
    private final MailMetrics metrics;
    private final AccountRepository accountRepository;
    private final FolderCountCache folderCountCache;
    private final SyncCrashGuard crashGuard;
    private final ImapActionService imapActionService;
    private final ExpectedArrivals expectedArrivals;

    public MailSyncService(ImapFolderService imapFolderService, MessageRepository messageRepository,
            SyncStateService syncStateService, SyncLockManager lockManager,
            MailboxMaintenanceService maintenanceService, TransactionTemplate transactionTemplate,
            MailClientProperties mailProps, ApplicationEventPublisher eventPublisher,
            MessageDownloader messageDownloader, FlagSyncService flagSyncService, MailMetrics metrics,
            AccountRepository accountRepository, FolderCountCache folderCountCache, SyncCrashGuard crashGuard,
            ImapActionService imapActionService, ExpectedArrivals expectedArrivals) {
        this.imapFolderService = imapFolderService;
        this.messageRepository = messageRepository;
        this.syncStateService = syncStateService;
        this.lockManager = lockManager;
        this.maintenanceService = maintenanceService;
        this.transactionTemplate = transactionTemplate;
        this.mailProps = mailProps;
        this.eventPublisher = eventPublisher;
        this.messageDownloader = messageDownloader;
        this.flagSyncService = flagSyncService;
        this.metrics = metrics;
        this.accountRepository = accountRepository;
        this.folderCountCache = folderCountCache;
        this.crashGuard = crashGuard;
        this.imapActionService = imapActionService;
        this.expectedArrivals = expectedArrivals;
    }

    private static final int LAST_ERROR_MAX_LENGTH = 950;

    /**
     * Syncs every role-matched folder of the account.
     *
     * @param trigger
     *            who asked. A {@link SyncTrigger#MANUAL} pass reports its
     *            completion to the client (see
     *            {@link MailSyncCycleCompletedEvent}); a scheduled one runs
     *            silently.
     */
    @Async("mailSyncExecutor")
    public void syncAllFolders(AccountEntity account, SyncTrigger trigger) {
        /*
         * A paused account (SyncCrashGuard) is skipped by everything but the user: a
         * manual sync is the one way out of the pause, and the message the toast and
         * Settings show says so.
         */
        if (account.isSyncPaused()) {
            if (trigger != SyncTrigger.MANUAL) {
                log.debug("{} Sync of {} is paused after repeated crashes; skipping the scheduled pass.",
                        LogCategory.SYNC, LogMasker.maskEmail(account.getEmail()));
                return;
            }
            crashGuard.resumeIfPaused(account);
        }
        boolean reportOnFinish = trigger == SyncTrigger.MANUAL;
        if (!lockManager.tryLock(account.getId(), reportOnFinish)) {
            // Not lost when it was a manual request: the running pass absorbed the
            // obligation to report and answers the user on its own completion.
            log.info("{} Skipping sync for {}, already running.", LogCategory.SYNC,
                    LogMasker.maskEmail(account.getEmail()));
            return;
        }

        /*
         * Captured before the pass runs: the writes below go through @Modifying queries
         * that bypass the persistence context, so the loaded entity keeps the pre-pass
         * value and can serve as the "before" side of the comparison in the finally
         * block.
         */
        String errorCodeBeforePass = account.getLastErrorCode();

        /*
         * Declared out here so the finally block can report them: the completion event
         * has to fire on the way out of a failed pass too, otherwise the one case where
         * the user most needs an answer is the one that leaves them waiting.
         *
         * allFoldersSynced starts false and is only raised by a loop that ran every
         * role-matched folder cleanly. It is what keeps the client from turning a zero
         * into "no new mail arrived": a folder skipped because its own cycle was
         * already running downloads into the same mailbox without this pass ever seeing
         * the count.
         */
        int newMessagesCount = 0;
        boolean allFoldersSynced = false;

        boolean guarded = false;
        try {
            /*
             * Inside the try, so the account lock taken above is released on every way out;
             * exit() pairs only with a sync the guard let run.
             */
            guarded = crashGuard.enter(account);
            if (!guarded) {
                log.info("{} Sync of {} waits for a later pass: it has a crash on record, and another account with one "
                        + "is syncing.", LogCategory.SYNC, LogMasker.maskEmail(account.getEmail()));
                return;
            }
            log.info("{} Starting account sync: {}", LogCategory.SYNC, LogMasker.maskEmail(account.getEmail()));
            List<FolderResponse> folders = listFoldersRetryingClosedConnection(account);
            if (folders == null) {
                return;
            }
            reconcileStoredRoles(account, folders);
            /*
             * Moves and deletes waiting for the server, out of any folder (#1063). The loop
             * below syncs only the folders with a role, so a move out of one of the user's
             * own folders would otherwise wait until the user opened it again. Each folder
             * cycle replays its own folder as well; after this, that finds nothing.
             */
            imapActionService.replayAllPendingMoves(account.getId());

            /*
             * The archive since #1128: archiving takes a message out of the Inbox, whose
             * cycle then deletes its row, and search reads the mirror, so archived mail
             * went unfound until the user opened the archive. Gmail's All Mail stays out:
             * its \All attribute maps to no role, and it holds a copy of every Inbox
             * message, which search would list twice (docs/DECISIONS.md, "The scheduled
             * pass fills the headers of the folders it syncs").
             */
            List<FolderRole> rolesToSync = List.of(FolderRole.INBOX, FolderRole.SENT, FolderRole.DRAFTS,
                    FolderRole.JUNK, FolderRole.TRASH, FolderRole.NEWSLETTERS, FolderRole.ARCHIVE);

            /*
             * Forward the FolderRole carried by FolderResponse — detected by
             * ImapFolderService via RFC 6154 attributes or a name fallback. No com.sun.mail
             * dependency.
             */
            List<FolderResponse> toSync = rolesToSync.stream()
                    .flatMap(role -> folders.stream().filter(f -> f.role() == role).limit(1)).toList();

            boolean allSucceeded = true;
            // Whether the pass synced every folder itself, for the crash guard.
            boolean everyFolderSynced = true;
            // The folders this pass cycled cleanly, in order, with the count each saw.
            Map<String, Long> cycled = new LinkedHashMap<>();
            for (FolderResponse f : toSync) {
                /*
                 * Folder-level skip-if-running: a user-triggered cycle (GET /emails →
                 * syncAndBackfillAsync) may already be syncing this folder. Skipping keeps the
                 * scheduled pass from queuing duplicate work behind the IMAP connection lock. A
                 * skipped folder counts as not-clean so this pass cannot clear a last_error the
                 * concurrent cycle may be about to record — the next fully clean pass clears
                 * it.
                 */
                if (!lockManager.tryLockFolder(account.getId(), f.folderRef())) {
                    allSucceeded = false;
                    everyFolderSynced = false;
                    continue;
                }
                try {
                    FolderSyncOutcome outcome = runFolderCycle(account, f.folderRef(), f.role());
                    allSucceeded &= outcome.succeeded();
                    if (outcome.succeeded()) {
                        cycled.put(f.folderRef(), outcome.serverCount());
                    }
                    /*
                     * Only mail that arrived for the user counts, so not what the user moved into
                     * the folder, which the outcome leaves out. SENT, DRAFTS, JUNK and TRASH are
                     * synced by the same loop, and a first pass mirrors all of them — reporting
                     * that total as "new messages" would announce hundreds of old sent items as new
                     * mail.
                     */
                    if (f.role().deliversNewMail()) {
                        newMessagesCount += outcome.newMessagesCount();
                    }
                } finally {
                    lockManager.unlockFolder(account.getId(), f.folderRef());
                }
            }
            replayPendingFlagsElsewhere(account, folders, toSync);
            /*
             * After every folder's cycle, so new mail anywhere is not held up by history,
             * and before passCompleted: the fill reads from the server as the cycles do,
             * and a process that ends in it has to count for the crash guard.
             */
            fillHeadersBelowMirrors(account, cycled);
            allFoldersSynced = allSucceeded;
            if (everyFolderSynced) {
                crashGuard.passCompleted(account);
            }

            /*
             * Clear last_error only after a fully clean pass over all role-matched folders.
             * The folders sync sequentially and last_error is a single account-scoped slot
             * — clearing after each successful folder cycle (the previous behavior) meant a
             * later folder's success silently erased the error an earlier folder had just
             * recorded (INBOX fails, TRASH succeeds → the user never learns INBOX is
             * broken). Recovery still works: the next scheduler pass where every folder
             * succeeds clears the slot.
             */
            if (allSucceeded) {
                accountRepository.clearLastError(account.getId(), LocalDateTime.now());
            }
        } catch (Exception e) {
            log.error("{} Account sync {} failed: {}", LogCategory.SYNC, LogMasker.maskEmail(account.getEmail()),
                    e.getMessage(), e);
            recordAccountSyncFailure(account, e);
        } finally {
            if (guarded) {
                crashGuard.exit(account.getId());
            }
            publishErrorStateTransition(account.getId(), errorCodeBeforePass);
            // Release first: the flag the lock carries is the authority on whether
            // anyone is waiting for this pass, and it is only readable on release.
            if (lockManager.unlock(account.getId())) {
                publishCycleCompletion(account.getId(), newMessagesCount, allFoldersSynced);
            }
        }
    }

    /**
     * Writes the flags the server has not stored yet in the folders this pass does
     * not cycle (#1063). The pass cycles only the role folders, so any other folder
     * (an archive, a folder of the user's, a Gmail label) is synced, and its marks
     * replayed by {@link #runFolderCycle}, only when it is opened; until then a
     * message read there during an outage stayed unread on the server.
     * <p>
     * A folder the listing no longer has is skipped, since there is nothing to
     * write to. The folder's cycle lock is not taken: {@link #syncAndBackfill}
     * skips a folder whose lock is held and leaves the refresh to the holder, which
     * a replay is not. A replay running beside that folder's own cycle is harmless,
     * since both wait for the same lane and the second finds nothing left to write.
     * It cannot fail the pass: the replay never throws, and a failed lookup of the
     * folders waits for the next pass.
     */
    private void replayPendingFlagsElsewhere(AccountEntity account, List<FolderResponse> folders,
            List<FolderResponse> cycled) {
        List<String> waiting;
        try {
            waiting = imapActionService.foldersWithPendingFlags(account.getId());
        } catch (RuntimeException e) {
            log.warn("{} Could not read which folders hold flags the server has not stored yet: {}", LogCategory.SYNC,
                    e.getMessage());
            return;
        }
        Set<String> cycledRefs = cycled.stream().map(FolderResponse::folderRef).collect(Collectors.toSet());
        Set<String> listed = folders.stream().map(FolderResponse::folderRef).collect(Collectors.toSet());
        for (String folderName : waiting) {
            if (!cycledRefs.contains(folderName) && listed.contains(folderName)) {
                imapActionService.replayPendingFlags(account.getId(), folderName);
            }
        }
    }

    /**
     * Extends the mirror of each folder the pass has just cycled one step further
     * into its past, headers only, until it holds the whole folder or reaches the
     * local window limit (#1128). Search reads the mirror, which held the newest
     * {@code window-size} messages after a first sync and grew only as the user
     * paged down, so a message below its edge was not found. Bodies still come down
     * when a message is opened.
     * <p>
     * One {@code header-fill-batch-size} step per folder and pass, on the
     * background lane, through the same extension the first page's backfill uses
     * ({@link #backfillOlderMessages}): one open folder each, inside the
     * open-folder budget, and the lane's fair lock lets a cycle the Inbox watch
     * asked for in between the folders. A folder the cycle saw mirrored whole, or
     * to the limit, is not opened again.
     * <p>
     * Gives way to a user. A press of Synchronise during the fill is waiting for
     * this pass's report, so the fill stops before the next folder; a manual pass
     * fills nothing at all. A folder whose own cycle has started since is skipped,
     * and its next pass continues from wherever the mirror then ends.
     * <p>
     * Never fails the pass: the regular cycles have run, and whatever stopped the
     * fill stops at the next pass's cycles if it lasts, and is recorded there. A
     * failure to open a folder ends the fill for this pass, since the next folder
     * would meet the same connection.
     *
     * @param cycled
     *            the folders the pass cycled cleanly, in its order, each with the
     *            message count its cycle saw
     */
    private void fillHeadersBelowMirrors(AccountEntity account, Map<String, Long> cycled) {
        for (Map.Entry<String, Long> entry : cycled.entrySet()) {
            String folderName = entry.getKey();
            if (lockManager.reportAwaited(account.getId())) {
                log.debug("{} Header fill of {} gives way: a user is waiting for the pass.", LogCategory.SYNC,
                        LogMasker.maskEmail(account.getEmail()));
                return;
            }
            try {
                long known = entry.getValue();
                if (known != FolderSyncOutcome.COUNT_UNKNOWN) {
                    // Mirrored whole, or to the limit, when the cycle looked: nothing to open.
                    long local = messageRepository.countByAccountIdAndFolderName(account.getId(), folderName);
                    if (local >= known || local >= listingDepth()) {
                        continue;
                    }
                }
                if (!lockManager.tryLockFolder(account.getId(), folderName)) {
                    continue;
                }
                try {
                    backfillOlderMessages(account, folderName, BackfillKind.HEADER_FILL);
                } finally {
                    lockManager.unlockFolder(account.getId(), folderName);
                }
            } catch (RuntimeException e) {
                log.warn("{} Header fill of {} stopped at folder {}: {}", LogCategory.SYNC,
                        LogMasker.maskEmail(account.getEmail()), folderName, e.getMessage());
                AuditLog.failure("sync_header_fill", LogMasker.maskEmail(account.getEmail()),
                        "folder=" + folderName + " " + e.getClass().getSimpleName());
                return;
            }
        }
    }

    /**
     * The pass's folder listing, retried under the bound a folder cycle has in
     * {@link #runFolderCycle} when the server closed the connection under it.
     *
     * <p>
     * The listing is the first IMAP command of a pass, so it is the one that meets
     * a pooled connection the server closed since the previous pass. Without the
     * retry that connection failed the whole pass: on 2026-10-13 a short network
     * drop closed the connections of two accounts at once, Gmail met it inside a
     * folder cycle and retried, and seznam.cz met it here
     * ({@code StoreClosedException}) and showed {@code MAIL_SYNC_CONNECTION_FAILED}
     * until the next pass five minutes later.
     *
     * <p>
     * Only a closed connection ({@link TransientMailErrors#isClosedConnection}),
     * not every transient error. A server that cannot be reached fails in the
     * connect step, which ImapConnectionManager already retries; retrying the
     * listing on top of it ran out this budget too on every outage, which the
     * accelerated soak reported as an exhausted retry. The connect that follows a
     * closed connection is the connect retry's again, so an outage that starts
     * there fails once.
     *
     * @return the folders, or {@code null} when the retries ran out, which is then
     *         recorded here as the pass's failure, or when the backoff was
     *         interrupted. Any other failure propagates to the pass's own catch, as
     *         it did before the retry.
     */
    private @Nullable List<FolderResponse> listFoldersRetryingClosedConnection(AccountEntity account) {
        int maxAttempts = mailProps.retry().maxAttempts();
        String maskedEmail = LogMasker.maskEmail(account.getEmail());
        for (int attempt = 1;; attempt++) {
            try {
                return imapFolderService.getFolders(account.getId());
            } catch (RuntimeException e) {
                if (!TransientMailErrors.isClosedConnection(e)) {
                    throw e;
                }
                if (attempt >= maxAttempts) {
                    log.error(
                            "{} Folder listing of {} still failing after {} transient-retry attempt(s); recording it: {}",
                            LogCategory.SYNC, maskedEmail, attempt, e.getMessage(), e);
                    recordAccountSyncFailure(account, e);
                    return null;
                }
                log.warn(
                        "{} Transient IMAP error during folder listing of {} (attempt {}/{}); reconnecting and retrying: {}",
                        LogCategory.SYNC, maskedEmail, attempt, maxAttempts, e.getMessage());
                imapFolderService.invalidateConnection(account.getId());
                if (!sleepBeforeRetry(attempt)) {
                    return null;
                }
            }
        }
    }

    /**
     * Audits and records a failure of the whole pass. Shared by the pass's catch
     * and the exhausted listing retry, so both write the same audit record and the
     * same {@code last_error}.
     */
    private void recordAccountSyncFailure(AccountEntity account, Exception e) {
        AuditLog.failure("sync_account", LogMasker.maskEmail(account.getEmail()), e.getClass().getSimpleName());
        accountRepository.updateLastErrorUnlessReauth(account.getId(), buildAccountSyncError(e), LocalDateTime.now());
    }

    /**
     * Publishes {@link MailSyncCycleCompletedEvent} for a pass someone is waiting
     * on. Swallows its own failures for the same reason as
     * {@link #publishErrorStateTransition}: it runs in a {@code finally} block and
     * must not replace the exception that sent us there.
     */
    private void publishCycleCompletion(Long accountId, int newMessagesCount, boolean allFoldersSynced) {
        try {
            eventPublisher.publishEvent(
                    new MailSyncCycleCompletedEvent(accountId, newMessagesCount, allFoldersSynced, Instant.now()));
        } catch (Exception e) {
            log.warn("{} Could not report the completed sync pass of account {}: {}", LogCategory.SYNC, accountId,
                    e.getMessage());
        }
    }

    /**
     * Publishes {@link MailSyncErrorStateChangedEvent} when the pass started or
     * stopped the account failing — not when it merely swapped one failure code for
     * another; see the comment on the guard. Runs in the {@code finally} block so
     * an abrupt failure still reports it, and swallows its own failures: a
     * notification that cannot be produced must not turn a completed sync into a
     * failed one, nor leak past the {@code finally} and swallow the original
     * exception.
     */
    private void publishErrorStateTransition(Long accountId, @Nullable String errorCodeBeforePass) {
        try {
            String errorCodeAfterPass = accountRepository.findLastErrorCode(accountId).orElse(null);
            /*
             * Presence, not identity. The client never reads the code: it picks sync_failed
             * vs sync_recovered from whether errorCode is null, and takes the text from the
             * account's localized last_error. A failure-to-failure change therefore carries
             * nothing new — and costs a second persistent toast, announced assertively over
             * whatever the screen reader was saying.
             *
             * It is not a rare shape either. last_error is one account-scoped slot and
             * syncAndBackfill writes MAIL_SYNC_FOLDER_FAILED into it without publishing
             * anything (this method has a single caller, the pass below), so while a mail
             * server is down the code flips FOLDER -> ACCOUNT -> FOLDER and every scheduled
             * cycle used to look like a fresh transition. Measured during an NVDA session
             * on 2026-09-03: two identical announcements 71 seconds apart, both
             * MAIL_SYNC_ACCOUNT_FAILED, the second one reaching the user while they were
             * already reading the same error in Settings.
             */
            if ((errorCodeBeforePass == null) == (errorCodeAfterPass == null)) {
                return;
            }
            eventPublisher
                    .publishEvent(new MailSyncErrorStateChangedEvent(accountId, errorCodeAfterPass, Instant.now()));
        } catch (Exception e) {
            log.warn("{} Could not evaluate the sync error state of account {}: {}", LogCategory.SYNC, accountId,
                    e.getMessage());
        }
    }

    /**
     * Stores the roles the listing just detected, lowering as well as raising (see
     * {@link SyncStateService#reconcileRoles}). The listing is the only point in a
     * pass that sees every folder's role at once. A failure is logged and the pass
     * goes on: the stored roles stay as they were, which is what the pass worked
     * with before this step existed, and the next pass tries again.
     */
    private void reconcileStoredRoles(AccountEntity account, List<FolderResponse> folders) {
        Map<String, FolderRole> detected = new HashMap<>();
        folders.forEach(f -> detected.put(f.folderRef(), f.role()));
        try {
            syncStateService.reconcileRoles(account.getId(), detected);
        } catch (DataAccessException e) {
            log.warn("{} Could not reconcile stored folder roles for account {}: {}", LogCategory.SYNC, account.getId(),
                    e.getMessage());
        }
    }

    public boolean performFullSyncCycle(AccountEntity account, String folderName) {
        return performFullSyncCycle(account, folderName, FolderRole.USER);
    }

    /**
     * Main sync cycle with persistence of the detected role into the DB. The role
     * comes from RFC 6154 IMAP attributes — no com.sun.mail dependency.
     *
     * @return {@code true} when the cycle completed without errors, {@code false}
     *         when it failed; last_error then says why, unless the database could
     *         not be written either. The cycle itself never clears last_error —
     *         only a fully clean {@link #syncAllFolders} pass does, so one folder's
     *         success cannot mask another folder's standing failure.
     */
    public boolean performFullSyncCycle(AccountEntity account, String folderName, FolderRole detectedRole) {
        return runFolderCycle(account, folderName, detectedRole).succeeded();
    }

    /**
     * What one folder cycle did. Callers that only decide whether the account still
     * has a standing error use {@link #performFullSyncCycle}; the whole-account
     * pass needs the count as well, because the completion it reports to a waiting
     * user is about the pass, not about a single folder.
     *
     * @param newMessagesCount
     *            the messages the cycle downloaded, without those the user moved
     *            into the folder ({@link ExpectedArrivals})
     * @param serverCount
     *            the folder's message count as the cycle left it, or
     *            {@link #COUNT_UNKNOWN}; the header fill reads it to leave a folder
     *            mirrored whole unopened (#1128)
     */
    private record FolderSyncOutcome(boolean succeeded, int newMessagesCount, long serverCount) {

        private static final long COUNT_UNKNOWN = -1;

        private static FolderSyncOutcome failed(int newMessagesCount) {
            return new FolderSyncOutcome(false, newMessagesCount, COUNT_UNKNOWN);
        }

        private FolderSyncOutcome plusDownloaded(int extra) {
            return extra == 0 ? this : new FolderSyncOutcome(succeeded, newMessagesCount + extra, serverCount);
        }
    }

    private FolderSyncOutcome runFolderCycle(AccountEntity account, String folderName, FolderRole detectedRole) {
        // Bounded retry around the whole folder cycle for transient IMAP blips (bug D,
        // #78). Reuses the IMAP connect-retry tuning (mail.client.retry.*) as the
        // single "transient network blip" knob. Worst case is bounded: maxAttempts here
        // times the connect-time retry inside ImapConnectionManager — a few seconds for
        // a background @Async sync — before the failure is recorded as last_error.
        int maxAttempts = mailProps.retry().maxAttempts();
        /*
         * Flags the user changed that the server has not stored yet go first (#1063),
         * so the reconciliation below reads the server with them. It runs on a
         * read-only open, which takes no STORE, hence a write of its own; it opens
         * nothing when no flag waits. A failure is the replay's to log: the marks stay,
         * the reconciliation leaves those flags alone, and the next cycle writes them
         * again.
         */
        imapActionService.replayPendingFlags(account.getId(), folderName);
        /*
         * Moves and deletes the user made that the server has not carried out yet go
         * first as well (#1063), so a message the user took out of this folder is gone
         * from it on the server before the cycle looks for messages missing here. A
         * failure is the replay's to log: the records stay, and the download guard in
         * MessageDownloader keeps those messages out of the mirror meanwhile.
         */
        imapActionService.replayPendingMoves(account.getId(), folderName);
        /*
         * Carried across attempts, because an abandoned attempt does not undo its work:
         * batches are persisted in their own transactions and advance lastKnownUid as
         * they go, so the retry starts above them and can never account for them.
         * Dropping the number here made a pass that did deliver mail report none — and
         * the client now says so out loud.
         */
        int downloadedInAbandonedAttempts = 0;
        for (int attempt = 1;; attempt++) {
            long countChanges = folderCountCache.changesSoFar(account.getId(), folderName);
            try {
                FolderSyncOutcome outcome = imapFolderService.executeInFolderResynced(account.getId(), Lane.BACKGROUND,
                        folderName, buildResyncRequest(account.getId(), folderName),
                        (folder, uidFolder, resyncEvents) -> syncFolderOnce(account, folderName, detectedRole, folder,
                                uidFolder, resyncEvents, countChanges));
                return outcome != null
                        ? outcome.plusDownloaded(downloadedInAbandonedAttempts)
                        : FolderSyncOutcome.failed(downloadedInAbandonedAttempts);
            } catch (RuntimeException e) {
                Throwable cause;
                String reason;
                if (e instanceof TransientImapException transientError) {
                    downloadedInAbandonedAttempts += transientError.downloadedBeforeFailure();
                    cause = transientError.originalCause();
                    reason = e.getMessage();
                } else if (TransientMailErrors.isClosedConnection(e)) {
                    /*
                     * The server closed the connection before the action ran, while the folder was
                     * being opened (ImapFolderExecutor): the connection passed the pool's liveness
                     * probe, and the EXAMINE met a BYE. On 2026-12-16 that failed the whole pass of
                     * two accounts, Outlook.com's once its OAuth token had expired, and each showed
                     * an error until the next pass five minutes later. Reconnecting takes a fresh
                     * token, since the cache counts an expired one as stale.
                     *
                     * Only a closed connection, as for the listing: a server that cannot be reached
                     * fails in the connect step, which has its own retry (#739).
                     */
                    cause = e;
                    // The wrapper says only that the server could not be talked to; its
                    // cause carries the server's BYE.
                    Throwable closed = e.getCause();
                    reason = closed == null ? e.getMessage() : closed.getMessage();
                } else {
                    throw e;
                }
                if (attempt >= maxAttempts) {
                    log.error("{} Folder sync {} still failing after {} transient-retry attempt(s); recording it: {}",
                            LogCategory.SYNC, folderName, attempt, reason, cause);
                    recordFolderSyncFailure(account, folderName, cause);
                    return FolderSyncOutcome.failed(downloadedInAbandonedAttempts);
                }
                log.warn("{} Transient IMAP error during folder sync {} (attempt {}/{}); reconnecting and retrying: {}",
                        LogCategory.SYNC, folderName, attempt, maxAttempts, reason);
                imapFolderService.invalidateConnection(account.getId());
                if (!sleepBeforeRetry(attempt)) {
                    return FolderSyncOutcome.failed(downloadedInAbandonedAttempts);
                }
            }
        }
    }

    /**
     * One pass of the folder sync cycle against an already-open folder: UID
     * validity check, new-message download, flag sync plus deletion cleanup,
     * last-sync bookkeeping and the completion event. A transient connectivity blip
     * is rethrown as {@link TransientImapException} so the retry loop in
     * {@link #runFolderCycle} can reconnect and retry; any other failure is
     * recorded as last_error and the pass reports itself as not succeeded.
     */
    private FolderSyncOutcome syncFolderOnce(AccountEntity account, String folderName, FolderRole detectedRole,
            Folder folder, UIDFolder uidFolder, @Nullable List<MailEvent> resyncEvents, long countChanges) {
        String maskedEmail = LogMasker.maskEmail(account.getEmail());

        var sample = metrics.startSync();
        int totalDownloaded = 0;
        int arrived = 0;
        int movedHere = 0;
        String outcome = MailMetrics.OUTCOME_SUCCESS;
        try {
            // Inside the try: it waits for the database's write lock, and a lock it does
            // not get is this folder's failure like any later one.
            FolderSyncStateEntity syncState = transactionTemplate
                    .execute(_ -> syncStateService.getOrCreateState(account.getId(), folderName, detectedRole));
            FolderSyncContext ctx = new FolderSyncContext(account, folderName, folder, uidFolder, syncState);

            boolean uidValidityOk = flagSyncService.handleUidValidity(ctx);
            if (uidValidityOk) {
                /*
                 * Asked before the download, which moves lastKnownUid. Only the forward
                 * download into a folder that delivers new mail counts as mail that arrived:
                 * the initial window is old mail the app is seeing for the first time, a mirror
                 * of Sent or Trash is the user's own, and the holes re-downloaded below sit
                 * inside the window already mirrored. Nor does a message the user moved here,
                 * which comes down as a new one because the move gave it a new UID.
                 *
                 * The role is the stored one, not the one this cycle was called with. Opening a
                 * folder syncs it as USER (performFullSyncCycle), and getOrCreateState keeps a
                 * known role over that; going by the argument, mail the read path happened to
                 * download first would arrive without ever being announced, since the next pass
                 * starts above it.
                 */
                boolean continuesMirror = !MessageDownloader.takesInitialWindow(ctx.syncState());
                FolderRole storedRole = ctx.syncState().getRole();
                long mirroredUpTo = continuesMirror ? ctx.syncState().getLastKnownUid() : 0L;
                totalDownloaded = messageDownloader.syncNewMessages(ctx);
                if (continuesMirror && storedRole != null && storedRole.deliversNewMail()) {
                    movedHere = expectedArrivals.countDownloaded(account.getId(), folderName, mirroredUpTo);
                    arrived = totalDownloaded - movedHere;
                }
                List<Long> serverOnlyHoles = syncFlagsAndDeletions(ctx, folder, resyncEvents);
                /*
                 * The cleanup's UID set also reveals server-only messages sitting in a hole
                 * inside the mirrored window — invisible to the user otherwise (forward sync
                 * only fetches above lastKnownUid, cleanup only deletes), yet counted by the
                 * folder's unread badge. Re-download them so the mirror is contiguous; they
                 * count as downloaded so the completion event refreshes the client.
                 */
                totalDownloaded += messageDownloader.reconcileServerOnlyUids(ctx, serverOnlyHoles, totalDownloaded);
                // A move the server refused leaves the message here on the server; it
                // comes back to the mirror where it is (#1063).
                totalDownloaded += messageDownloader.restoreRefusedMoves(ctx, totalDownloaded);
            } else {
                /*
                 * UID validity has changed — the IMAP server has reset the mailbox state. That
                 * means local UIDs no longer match the server and the sync state will be
                 * rebuilt from scratch. Data integrity is at risk → CRITICAL.
                 */
                AuditLog.critical("sync_uid_validity_reset", maskedEmail, "folder=" + folderName);
            }

            /*
             * Targeted UPDATE — sync is serialized per (account, folder) via
             * SyncLockManager. Calling save(detached) would fail on the optimistic lock
             * because the version was already bumped in handleUidValidity /
             * saveMessagesBatchAtomic earlier in the cycle.
             *
             * Not after a UIDVALIDITY reset: that pass has discarded the mirror and left
             * the state of a folder never synced, and a completed cycle is what tells a
             * folder mirrored empty from one never mirrored (takesInitialWindow). Stamped
             * here, the rebuilt window the next pass downloads would count as arrived.
             */
            if (uidValidityOk) {
                LocalDateTime now = LocalDateTime.now();
                syncStateService.touchLastSyncAt(ctx.syncState().getId(), now);
                ctx.syncState().setLastSyncAt(now);
            }

            maintenanceService.enforceLocalWindowLimitAsync(ctx.getAccountId(), ctx.folderName());

            eventPublisher.publishEvent(new MailSyncCompletedEvent(account.getId(), folderName, totalDownloaded,
                    arrived, ctx.changedMessages().get(), Instant.now()));

            // Refresh the cached server count — folder is already open, getMessageCount
            // is cheap, and this lets the read path serve paginator totals without an
            // extra IMAP roundtrip for at least the cache TTL. Wrapped so a failure to
            // read the count does not pollute last_error after an otherwise successful
            // cycle.
            long serverCount = FolderSyncOutcome.COUNT_UNKNOWN;
            try {
                serverCount = folder.getMessageCount();
                folderCountCache.put(account.getId(), folderName, serverCount, countChanges);
            } catch (MessagingException e) {
                log.debug("{} Failed to refresh folder count cache for {} ({}); read path will refresh next time.",
                        LogCategory.SYNC, folderName, e.getMessage());
            }

            return new FolderSyncOutcome(true, totalDownloaded - movedHere, serverCount);
        } catch (MessagingException | RuntimeException e) {
            outcome = MailMetrics.OUTCOME_FAILURE;
            if (TransientMailErrors.isTransient(e)) {
                /*
                 * A transient connectivity blip (e.g. Angus "failed to create new store
                 * connection" when its internal pool grows mid-cycle). Do NOT record last_error
                 * here — escape to the bounded retry loop in runFolderCycle, which drops the
                 * connection, backs off and retries. Only an exhausted retry becomes a hard,
                 * user-visible failure.
                 */
                throw new TransientImapException(folderName, e, totalDownloaded - movedHere);
            }
            /*
             * Log with the full stack trace — this catch is the last place the exception is
             * seen (it is converted into last_error and swallowed), so without it the root
             * cause would be unrecoverable from the logs.
             */
            log.error("{} Critical error during folder sync {}: {}", LogCategory.SYNC, folderName, e.getMessage(), e);
            recordFolderSyncFailure(account, folderName, e);
            return FolderSyncOutcome.failed(totalDownloaded - movedHere);
        } finally {
            metrics.recordSync(sample, outcome, totalDownloaded);
        }
    }

    /**
     * Flag changes and deletions for one cycle, in whichever dialect the server
     * speaks. Three paths, cheapest first:
     * <ul>
     * <li><b>QRESYNC</b> (RFC 7162 §3.2) — the SELECT already reported both, so
     * this cycle issues no command of its own. The full UID enumeration stays as an
     * hourly hole scan, not as the way deletions are found.</li>
     * <li><b>CONDSTORE</b> — flags are O(changes) via {@code CHANGEDSINCE}, but
     * deletions still need the UID enumeration every cycle: without VANISHED there
     * is nothing else that names them.</li>
     * <li><b>Neither</b> — a full sweep bounded to the local window.</li>
     * </ul>
     * The capability is probed only when the SELECT did not resynchronize; when it
     * did, the server has already proven it speaks QRESYNC by answering.
     */
    private List<Long> syncFlagsAndDeletions(FolderSyncContext ctx, Folder folder,
            @Nullable List<MailEvent> resyncEvents) throws MessagingException {
        if (resyncEvents != null) {
            flagSyncService.applyResyncEvents(ctx, resyncEvents);
            return flagSyncService.cleanupDeletedViaUidEnumerationIfDue(ctx);
        }

        // Off the folder's connection: asking the store here logs a new one in.
        ImapCapabilities caps = ImapCapabilities.probe(folder);
        /*
         * The only place the probe result is observable. Without it, a server that
         * advertises neither capability is indistinguishable from a broken QRESYNC
         * path: both simply never log anything, and the difference costs an hour of
         * reading the database and the code to establish. Measured on the seznam.cz
         * account, which advertises neither and therefore never stores a MODSEQ
         * baseline, which is what silently keeps the QRESYNC SELECT from ever being
         * asked for.
         */
        log.debug("{} Folder {} flag sync capabilities: {}.", LogCategory.IMAP, ctx.folderName(), caps);
        if (caps.hasCondstore()) {
            flagSyncService.syncMessageFlagsCondstore(ctx);
            return flagSyncService.cleanupDeletedViaUidEnumeration(ctx);
        }
        flagSyncService.syncMessageFlagsBatched(ctx);
        return flagSyncService.cleanupDeletedInWindow(ctx);
    }

    /**
     * The QRESYNC parameters for this folder's next SELECT, or {@code null} when
     * the folder cannot be resynchronized, yet or at all.
     *
     * <p>
     * Every null but the last is a first-cycle condition rather than error
     * handling; the last is a UID range too wide to ask about. The row itself does
     * not exist until the folder's first cycle creates it — read, never created,
     * precisely so that asking about a folder the server does not have leaves
     * nothing behind. A folder has no MODSEQ baseline until a CONDSTORE cycle has
     * stored one (see {@code FlagSyncService.syncMessageFlagsCondstore}), and no
     * UID range until it holds rows. So a fresh folder is opened without
     * resynchronization once and resynchronizes from the cycle after.
     */
    private @Nullable ResyncRequest buildResyncRequest(Long accountId, String folderName) {
        FolderSyncStateEntity syncState = syncStateService.findState(accountId, folderName).orElse(null);
        if (syncState == null) {
            return null;
        }

        Long uidValidity = syncState.getUidValidity();
        Long modseqBaseline = syncState.getModseqBaseline();
        if (uidValidity == null || modseqBaseline == null) {
            return null;
        }

        Long minUid = messageRepository.findMinUid(accountId, folderName);
        Long maxUid = messageRepository.findMaxUid(accountId, folderName);
        if (minUid == null || maxUid == null) {
            return null;
        }
        /*
         * A range wider than a VANISHED (EARLIER) may name would let a server that
         * keeps to it be refused by BoundedImapProtocol, and the next SELECT would ask
         * about the same range. Such a folder takes the CONDSTORE path instead, which
         * needs no bound: it enumerates UIDs rather than being told them.
         */
        if (maxUid - minUid >= BoundedImapProtocol.MAX_EARLIER_VANISHED_UIDS) {
            log.debug("{} Folder {} spans UIDs {}-{}, wider than one VANISHED may name; not resynchronizing it.",
                    LogCategory.SYNC, folderName, minUid, maxUid);
            return null;
        }
        return new ResyncRequest(uidValidity, modseqBaseline, minUid, maxUid);
    }

    /**
     * Detects an optimistic-lock conflict in the exception cause chain. Spring
     * usually wraps Hibernate {@link StaleObjectStateException} into
     * {@link OptimisticLockingFailureException}, but the raw Hibernate version may
     * propagate too.
     */
    private static boolean isOptimisticLockConflict(Throwable e) {
        for (Throwable cur : Throwables.causalChain(e)) {
            if (cur instanceof OptimisticLockingFailureException || cur instanceof StaleObjectStateException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Audits and records a folder-sync failure into the account's
     * {@code last_error} slot. Shared by the permanent-failure path inside the
     * cycle and the exhausted-retry path in {@link #runFolderCycle} so both
     * classify the audit action (optimistic-lock vs generic) and build the error
     * identically.
     * <p>
     * Never throws for the database: a write lock another program keeps is often
     * the very failure to be recorded, and the exception ended the cycle in place
     * of its answer. The next cycle meets the failure again if it still stands.
     */
    private void recordFolderSyncFailure(AccountEntity account, String folderName, Throwable e) {
        String auditAction = isOptimisticLockConflict(e) ? "sync_optimistic_lock_conflict" : "sync_folder";
        AuditLog.failure(auditAction, LogMasker.maskEmail(account.getEmail()),
                "folder=" + folderName + " " + e.getClass().getSimpleName());
        try {
            accountRepository.updateLastErrorUnlessReauth(account.getId(), buildFolderSyncError(folderName, e),
                    LocalDateTime.now());
        } catch (DataAccessException | TransactionException notRecorded) {
            log.warn("{} Could not record the sync failure of folder {} for account {}: {}", LogCategory.SYNC,
                    folderName, account.getId(), notRecorded.getMessage());
        }
    }

    /**
     * Jittered exponential backoff between transient sync retries, reusing the IMAP
     * connect-retry tuning ({@code mail.client.retry.*}). Returns {@code false}
     * when the wait was interrupted (shutdown) so the caller aborts the retry
     * quietly.
     */
    private boolean sleepBeforeRetry(int attempt) {
        var retry = mailProps.retry();
        long capped = Math.min(retry.maxDelay().toMillis(),
                (long) (retry.initialDelay().toMillis() * Math.pow(retry.multiplier(), (double) attempt - 1)));
        if (capped <= 0) {
            return true;
        }
        // Jitter to [capped/2, capped] so accounts recovering from the same outage do
        // not retry in lockstep.
        long delay = ThreadLocalRandom.current().nextLong(capped / 2 + 1, capped + 1);
        try {
            Thread.sleep(delay);
            return true;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            log.debug("{} Sync retry backoff interrupted; aborting retry.", LogCategory.SYNC);
            return false;
        }
    }

    /**
     * The cause behind a sync failure, when it is one the user can be told about in
     * their own language. {@code last_error} is read out loud — it is the text of
     * the failure toast and of the row in Settings — and the generic codes carry
     * {@code e.getMessage()}, which is an English developer string. An NVDA session
     * on 2026-09-03 heard the whole of one: a Czech frame wrapped around "Critical
     * IMAP error for account 1: Couldn't connect to host, port: imap.gmail.com,
     * 993; timeout 30000", internal account id, port and timeout included.
     *
     * Both branches are our own wrapper types, thrown by
     * {@code ImapConnectionManager}, so this classifies on the contract rather than
     * by matching text. Anything else keeps the generic code, where the developer
     * string is still better than nothing.
     */
    private static @Nullable AccountLastErrorCode classifyCause(Throwable e) {
        // A refused server response ends the connection the way a network failure
        // does, but telling the user to check their connection would send them the
        // wrong way: the generic code carries the refused-response cause instead.
        if (MailFailureCause.classify(e) == MailFailureCause.REFUSED_RESPONSE) {
            return null;
        }
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof MailAuthenticationException) {
                return AccountLastErrorCode.MAIL_SYNC_AUTH_FAILED;
            }
            if (cause instanceof MailConnectionException) {
                return AccountLastErrorCode.MAIL_SYNC_CONNECTION_FAILED;
            }
        }
        return null;
    }

    /*
     * The fallback text stored beside the code names the exception's class and the
     * cause, never its message: that is a library's, a server's or a database's
     * text — the SQL of a failed statement, for one — and it is logged where the
     * failure is caught (API surface audit, §3).
     */
    private static AccountLastError buildFolderSyncError(String folderName, Throwable e) {
        MailFailureCause failure = MailFailureCause.classify(e);
        String base = "Folder sync " + folderName + " failed: " + e.getClass().getSimpleName() + " (" + failure + ")";
        if (base.length() > LAST_ERROR_MAX_LENGTH) {
            base = base.substring(0, LAST_ERROR_MAX_LENGTH);
        }
        AccountLastErrorCode cause = classifyCause(e);
        if (cause != null) {
            return AccountLastError.of(cause, Map.of(), base);
        }
        return AccountLastError.of(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED,
                Map.of("folder", folderName, AccountLastErrorCode.CAUSE, failure.name()), base);
    }

    private static AccountLastError buildAccountSyncError(Exception e) {
        MailFailureCause failure = MailFailureCause.classify(e);
        String base = "Account sync failed: " + e.getClass().getSimpleName() + " (" + failure + ")";
        AccountLastErrorCode cause = classifyCause(e);
        if (cause != null) {
            return AccountLastError.of(cause, Map.of(), base);
        }
        return AccountLastError.of(AccountLastErrorCode.MAIL_SYNC_ACCOUNT_FAILED,
                Map.of(AccountLastErrorCode.CAUSE, failure.name()), base);
    }

    /**
     * How deep a folder listing can be browsed: the local window limit, which is as
     * deep as the lazy fetch extends the mirror and as deep as
     * {@code MailboxMaintenanceService} keeps it (IMAP/SMTP audit B1-9). Past it
     * the mail is on the server only.
     */
    public int listingDepth() {
        return mailProps.sync().localWindowLimit();
    }

    /**
     * Synchronous helper for the read path: opens the folder, reads the server's
     * message count (used as {@code totalElements} so the paginator reflects the
     * real folder size, not just what we hold locally), and lazy-fetches the IMAP
     * sequence range that covers the requested page when it falls below the local
     * cache. With this in place the user can navigate as deep as
     * {@link #listingDepth} without us mirroring the folder up front.
     * <p>
     * The "local = contiguous newest" invariant holds because lazy fetch only fires
     * when {@code (page+1)*size > localCount} and fills the range immediately below
     * the current local edge, so the local DB always matches the latest
     * {@code localCount} server positions. Initial sync, periodic sync (which only
     * adds newer UIDs at the top) and the existing page-0 backfill also extend the
     * cache contiguously.
     * <p>
     * A server that does not say how many messages the folder holds gives an empty
     * answer, and the caller falls back to the local count, so a transient outage
     * does not break the read path — the user keeps seeing whatever is cached.
     * <p>
     * Split across both lanes, and the split is the point of this method now. The
     * count is what the paginator announces ("page X of Y") and the only part the
     * user is blocked on, so it runs on {@link Lane#INTERACTIVE} where no sync
     * cycle can be in front of it — behind one it was the measured 5.0 s / 7.0 s /
     * 59.3 s. Filling in missing messages stays on {@link Lane#BACKGROUND}, for the
     * reason in {@link #lazyFetchPageRange}.
     */
    public OptionalLong fetchServerCountAndEnsurePageLocally(AccountEntity account, String folderName, int page,
            int size) {
        long needed = ((long) page + 1) * size;
        long countChanges = folderCountCache.changesSoFar(account.getId(), folderName);

        Long serverCount = imapFolderService.executeInFolder(account.getId(), Lane.INTERACTIVE, folderName,
                Folder.READ_ONLY, (folder, _) -> {
                    try {
                        long count = folder.getMessageCount();
                        folderCountCache.put(account.getId(), folderName, count, countChanges);
                        return count;
                    } catch (MessagingException e) {
                        log.warn("{} Server count unavailable for account {} folder {}: {}", LogCategory.SYNC,
                                account.getId(), folderName, e.getMessage(), e);
                        AuditLog.failure("lazy_page_fetch", LogMasker.maskEmail(account.getEmail()),
                                "folder=" + folderName + " page=" + page + " " + e.getClass().getSimpleName());
                        return null;
                    }
                });
        if (serverCount == null) {
            return OptionalLong.empty();
        }
        lazyFetchPageRange(account, folderName, page, needed);
        return OptionalLong.of(serverCount);
    }

    /**
     * Downloads the sequence range covering the requested page when the local
     * mirror does not reach that far back.
     *
     * <p>
     * Deliberately on {@link Lane#BACKGROUND} — the lane the sync cycle also uses,
     * so the connection lock keeps serializing the two exactly as it did before the
     * lanes existed. This is a read-modify-write: it derives a sequence range from
     * the current local row count and inserts what that range yields, so two of
     * them interleaving would aim at the same range and the second insert would hit
     * the {@code (account, folder, uid)} unique constraint.
     * {@code MessageDownloader.dropAlreadyPersisted} does not cover that case — it
     * drops rows a concurrent writer has already <i>committed</i>, and the losing
     * case here is two writers getting past that check at once. Moving this to the
     * interactive lane would remove the serialization and bring back the
     * concurrent-insert failure from the v0.1.0 smoke (bug F).
     *
     * <p>
     * Only the count above it moved lanes, and the count is what the user waits
     * for; a page that needs downloading waits for the download, which is real work
     * rather than queuing. The cost is one extra folder open, paid only when the
     * requested page actually falls below the mirror.
     *
     * <p>
     * <b>The message count is re-read here and the interactive one is not passed
     * in.</b> IMAP sequence numbers are relative to the currently selected folder,
     * so a count taken during a different SELECT cannot be used to address
     * positions in this one: two messages arriving between the two selects shift
     * every position by two and the range would quietly download the wrong window,
     * leaving a gap below it that nothing fills. The count above serves the
     * paginator; this one addresses messages, and the two must not be the same
     * variable.
     */
    private void lazyFetchPageRange(AccountEntity account, String folderName, int page, long needed) {
        // Cheap pre-check outside the lock: the common case (page within the mirror)
        // must not open a second folder just to find there is nothing to do. Both
        // counts are re-read inside, where they are authoritative.
        long depth = listingDepth();
        long localBefore = messageRepository.countByAccountIdAndFolderName(account.getId(), folderName);
        if (needed <= localBefore || localBefore >= depth) {
            return;
        }
        /*
         * Best-effort, and the try has to wrap the open as well as the action. Opening
         * the folder is its own failure: ImapFolderExecutor turns a folder that
         * vanished into ResourceNotFoundException and other IMAP errors into
         * MailOperationException, both unchecked and both raised before the lambda
         * runs. Letting either out would throw away the server count this method has
         * already fetched and cached, and the caller would fall back to the local count
         * for a listing whose real size it knew.
         */
        try {
            imapFolderService.executeInFolder(account.getId(), Lane.BACKGROUND, folderName, Folder.READ_ONLY,
                    (folder, uidFolder) -> {
                        try {
                            /*
                             * Both counts read inside the connection lock, against this folder's own
                             * SELECT: the local one because a concurrent sync cycle must not add rows
                             * between the count and the sequence-range computation, the server one because
                             * the range is expressed in this session's sequence numbers.
                             */
                            long localCount = messageRepository.countByAccountIdAndFolderName(account.getId(),
                                    folderName);
                            long count = folder.getMessageCount();
                            /*
                             * Never past the listing depth (B1-9): a page below it would be pruned again
                             * after the next folder cycle, and the range down to a deep page was taken in
                             * one getMessages and one FETCH, as large as the folder made it.
                             */
                            long target = Math.min(Math.min(needed, count), depth);
                            if (target <= localCount) {
                                return null;
                            }
                            FolderSyncStateEntity syncState = transactionTemplate.execute(_ -> syncStateService
                                    .getOrCreateState(account.getId(), folderName, FolderRole.USER));
                            FolderSyncContext ctx = new FolderSyncContext(account, folderName, folder, uidFolder,
                                    syncState);
                            int endSeq = (int) (count - localCount);
                            int startSeq = (int) Math.max(1L, count - target + 1L);
                            // In windows of the sync's size, newest first, so each getMessages and
                            // FETCH holds one window rather than the whole range.
                            int window = mailProps.sync().windowSize();
                            int fetched = 0;
                            for (int high = endSeq; high >= startSeq; high -= window) {
                                int low = Math.max(startSeq, high - window + 1);
                                fetched += messageDownloader.downloadSequenceRange(ctx, low, high);
                            }
                            log.info("{} Lazy page fetch {}: page {} (seq {}-{}), {} messages added.", LogCategory.SYNC,
                                    folderName, page, startSeq, endSeq, fetched);
                        } catch (MessagingException e) {
                            recordLazyFetchFailure(account, folderName, page, e);
                        }
                        return null;
                    });
        } catch (RuntimeException e) {
            recordLazyFetchFailure(account, folderName, page, e);
        }
    }

    private void recordLazyFetchFailure(AccountEntity account, String folderName, int page, Exception cause) {
        log.warn("{} Lazy page fetch failed for account {} folder {}: {}", LogCategory.SYNC, account.getId(),
                folderName, cause.getMessage(), cause);
        AuditLog.failure("lazy_page_fetch", LogMasker.maskEmail(account.getEmail()),
                "folder=" + folderName + " page=" + page + " " + cause.getClass().getSimpleName());
    }

    @Async("mailSyncExecutor")
    public void syncAndBackfillAsync(AccountEntity account, String folderName, int page) {
        try {
            syncAndBackfill(account, folderName, page);
        } catch (Exception e) {
            log.error("{} Async sync/backfill of folder {} for account {} failed: {}", LogCategory.SYNC, folderName,
                    LogMasker.maskEmail(account.getEmail()), e.getMessage(), e);
            AuditLog.failure("sync_backfill_async", LogMasker.maskEmail(account.getEmail()),
                    "folder=" + folderName + " " + e.getClass().getSimpleName());
            accountRepository.updateLastErrorUnlessReauth(account.getId(), buildFolderSyncError(folderName, e),
                    LocalDateTime.now());
        }
    }

    public void syncAndBackfill(AccountEntity account, String folderName, int page) {
        syncFolder(account, folderName, page == 0, false);
    }

    /**
     * Runs a cycle that something outside the sync asked for
     * ({@link FolderCycleRequestedEvent}): the Inbox's IDLE connection saw mail
     * arrive (#971), or such a request met the folder's cycle running and is due
     * now that it has ended. On the sync executor, as the read path's cycles are.
     * An account that has left the set anything syncs since the request was made
     * (deleted, switched off, waiting for a new sign-in) is skipped.
     *
     * <p>
     * The folder is synced under the name its mirror has
     * ({@link SyncStateService#mirrorName}): the watch asks for the Inbox as INBOX,
     * which the mirror keeps as "Inbox" for an Outlook.com account. A new account's
     * watch starts beside its first pass and can ask before that pass has recorded
     * the Inbox. Such a request is left out: the pass that records it reads the
     * Inbox after that, and brings the same mail.
     */
    @Async("mailSyncExecutor")
    @EventListener
    public void onFolderCycleRequested(FolderCycleRequestedEvent event) {
        Optional<AccountEntity> found = accountRepository.findById(event.accountId())
                .filter(a -> a.isActive() && !a.isRequiresReauth());
        if (found.isEmpty()) {
            return;
        }
        AccountEntity account = found.get();
        String folderName = event.folderName();
        try {
            Optional<String> mirror = syncStateService.mirrorName(account.getId(), folderName);
            if (mirror.isEmpty()) {
                log.debug("{} Requested sync of folder {} for account {} left to the pass that records it first.",
                        LogCategory.SYNC, folderName, account.getId());
                return;
            }
            folderName = mirror.get();
            syncFolder(account, folderName, false, true);
        } catch (Exception e) {
            log.error("{} Requested sync of folder {} for account {} failed: {}", LogCategory.SYNC, folderName,
                    LogMasker.maskEmail(account.getEmail()), e.getMessage(), e);
            AuditLog.failure("sync_on_request", LogMasker.maskEmail(account.getEmail()),
                    "folder=" + folderName + " " + e.getClass().getSimpleName());
            accountRepository.updateLastErrorUnlessReauth(account.getId(), buildFolderSyncError(folderName, e),
                    LocalDateTime.now());
        }
    }

    /**
     * One cycle of a folder outside the scheduled pass, under the folder's lock.
     *
     * @param backfill
     *            whether to extend the mirror one batch further back afterwards,
     *            which the read path does when the first page is listed
     * @param runAfterRunning
     *            whether a cycle that finds the folder's own running is owed one
     *            once it ends ({@link SyncLockManager#tryLockFolderOrRunAfter})
     *            rather than skipped
     */
    private void syncFolder(AccountEntity account, String folderName, boolean backfill, boolean runAfterRunning) {
        /*
         * A paused account (SyncCrashGuard) is not synced from the read path either:
         * opening the folder is what the restarted app does first, so this is the route
         * by which the crash would come back before any scheduled pass.
         */
        if (account.isSyncPaused()) {
            log.debug("{} Sync of {} is paused after repeated crashes; serving folder {} from the local copy.",
                    LogCategory.SYNC, LogMasker.maskEmail(account.getEmail()), folderName);
            return;
        }
        /*
         * Skip-if-running per (account, folder): every GET /emails dispatches this
         * cycle, so rapid pagination or folder switching would otherwise stack
         * identical cycles that serialize on the per-account IMAP lock and hold
         * executor permits doing duplicate work. The already-running cycle publishes
         * the same sync_completed event on finish, so the client still refreshes.
         *
         * Not for a cycle asked for because mail arrived: the running cycle may have
         * read the server before the message got there. That one is recorded on the
         * lock and runs once the running cycle has ended.
         */
        boolean locked = runAfterRunning
                ? lockManager.tryLockFolderOrRunAfter(account.getId(), folderName)
                : lockManager.tryLockFolder(account.getId(), folderName);
        if (!locked) {
            return;
        }
        boolean guarded = false;
        try {
            guarded = crashGuard.enter(account);
            if (!guarded) {
                log.debug(
                        "{} Sync of {} waits: it has a crash on record, and another account with one is syncing; "
                                + "serving folder {} from the local copy.",
                        LogCategory.SYNC, LogMasker.maskEmail(account.getEmail()), folderName);
                return;
            }
            performFullSyncCycle(account, folderName);

            if (backfill) {
                backfillOlderMessages(account, folderName, BackfillKind.FIRST_PAGE);
            }
        } finally {
            if (guarded) {
                crashGuard.exit(account.getId());
            }
            lockManager.unlockFolder(account.getId(), folderName);
        }
    }

    /**
     * Why the mirror is extended into the past, which sets the step and names the
     * extension in the log.
     */
    private enum BackfillKind {
        /** The first page of a folder was listed ({@link #syncAndBackfill}). */
        FIRST_PAGE("History backfill", "sync_backfill"),
        /** The scheduled pass fills what it syncs (#1128). */
        HEADER_FILL("Header fill", "sync_header_fill");

        private final String label;
        private final String auditEvent;

        BackfillKind(String label, String auditEvent) {
            this.label = label;
            this.auditEvent = auditEvent;
        }
    }

    /**
     * Extends the local mirror one step further back in history: the
     * {@code backfill-batch-size} messages below its edge when the first page of a
     * folder is listed, the {@code header-fill-batch-size} ones when the scheduled
     * pass fills it, and never past the local window limit. Private because both
     * callers, {@link #syncFolder} and {@link #fillHeadersBelowMirrors}, hold the
     * per-folder lock this body assumes — an outside caller could not honour that
     * precondition.
     * <p>
     * In windows of {@code window-size}, newest first, as the lazy page fetch takes
     * its range: one {@code getMessages} and one FETCH hold a window, and a step
     * cut short (a refused budget, a dropped connection) has stored the windows
     * next to the mirror, so it stays contiguous and the next step goes on from its
     * new edge.
     * <p>
     * The batch is addressed by IMAP sequence number, not by a UID window below the
     * oldest local UID. The UID space is sparse — messages moved or deleted years
     * ago leave gaps of thousands of UIDs — so a fixed-width UID window below the
     * local minimum routinely covers no message at all. It then downloads nothing,
     * the local minimum does not move, and the next folder open computes the very
     * same empty range: an IMAP round trip per folder open that can never make
     * progress, and never reaches the older mail it is supposed to fetch. Sequence
     * numbers are dense and contiguous (RFC 3501), so a step below the local edge
     * always covers exactly as many real messages as it asks for, and the mirror
     * grows on every pass. Same reasoning, and the same fix, as
     * {@code MessageDownloader.downloadInitialWindowBySequence}, which moved the
     * initial window off UIDs for this exact reason.
     * <p>
     * The local edge sits at sequence {@code messageCount - localCount}: the read
     * path maintains "local = the newest localCount server positions, contiguous"
     * (see {@link #fetchServerCountAndEnsurePageLocally}), so the position directly
     * below the mirror is where history continues.
     */
    private void backfillOlderMessages(AccountEntity account, String folderName, BackfillKind why) {
        int step = why == BackfillKind.HEADER_FILL
                ? mailProps.sync().headerFillBatchSize()
                : mailProps.sync().backfillBatchSize();
        imapFolderService.executeInFolder(account.getId(), Lane.BACKGROUND, folderName, Folder.READ_ONLY,
                (folder, uidFolder) -> {
                    /*
                     * Counted inside the per-account lock, exactly as the lazy page fetch does it:
                     * a concurrent pass must not add rows between the count and the sequence-range
                     * computation, or the range overlaps UIDs that are already saved.
                     */
                    long localCount = messageRepository.countByAccountIdAndFolderName(account.getId(), folderName);
                    long depth = listingDepth();
                    if (localCount >= depth) {
                        /*
                         * At the cap, MailboxMaintenanceService prunes the oldest rows after every
                         * folder cycle. Backfilling past it would hand the pruner exactly the batch
                         * just downloaded, and the two would trade the same messages back and forth for
                         * as long as the user keeps opening the folder, or the pass keeps filling it.
                         */
                        log.debug("{} {} of {} stops at the local window limit ({} rows).", LogCategory.SYNC, why.label,
                                folderName, depth);
                        return null;
                    }

                    try {
                        long count = folder.getMessageCount();
                        long endSeq = count - localCount;
                        if (endSeq < 1) {
                            // The mirror already reaches the oldest message on the server.
                            return null;
                        }
                        // How many of the newest positions are local after the step: the step, the
                        // folder and the limit, whichever ends first. Below the limit for the same
                        // reason the guard above stops at it.
                        long target = Math.min(Math.min(localCount + step, count), depth);
                        long startSeq = Math.max(1L, count - target + 1L);

                        // USER = "do not change the existing role". Backfill targets an
                        // already-synced folder whose role was set by performFullSyncCycle.
                        FolderSyncStateEntity syncState = transactionTemplate.execute(
                                _ -> syncStateService.getOrCreateState(account.getId(), folderName, FolderRole.USER));
                        FolderSyncContext ctx = new FolderSyncContext(account, folderName, folder, uidFolder,
                                syncState);

                        Set<Long> backBefore = messageDownloader.restoredMoves(ctx);
                        int window = mailProps.sync().windowSize();
                        int fetched = 0;
                        for (long high = endSeq; high >= startSeq; high -= window) {
                            long low = Math.max(startSeq, high - window + 1L);
                            fetched += messageDownloader.downloadSequenceRange(ctx, (int) low, (int) high);
                        }
                        /*
                         * Older history is not announced: the client asks for it page by page. A
                         * message whose move the server refused is, since the user saw it leave the
                         * list (#1063).
                         */
                        int restored = (int) messageDownloader.restoredMoves(ctx).stream()
                                .filter(uid -> !backBefore.contains(uid)).count();
                        if (restored > 0) {
                            log.info("{} {} message(s) whose move the server refused are back in {}.", LogCategory.SYNC,
                                    restored, folderName);
                            eventPublisher.publishEvent(new MailSyncCompletedEvent(account.getId(), folderName,
                                    restored, 0, 0, Instant.now()));
                        }
                        log.info("{} {} of {}: sequence {}-{}, {} message(s) added.", LogCategory.SYNC, why.label,
                                folderName, startSeq, endSeq, fetched);
                    } catch (MessagingException e) {
                        if (why == BackfillKind.HEADER_FILL) {
                            // A warning: the pass tries again in five minutes, and a step that keeps
                            // failing would put an error in the log at every pass.
                            log.warn("{} Error during {} of folder {}: {}", LogCategory.SYNC, why.label, folderName,
                                    e.getMessage());
                        } else {
                            log.error("{} Error during {} of folder {}: {}", LogCategory.SYNC, why.label, folderName,
                                    e.getMessage());
                        }
                        AuditLog.failure(why.auditEvent, LogMasker.maskEmail(account.getEmail()),
                                "folder=" + folderName + " " + e.getClass().getSimpleName());
                    }
                    return null;
                });
    }
}
