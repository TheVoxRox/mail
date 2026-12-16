package org.voxrox.mailbackend.feature.mail.service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.feature.mail.event.FolderCycleRequestedEvent;
import org.voxrox.mailbackend.util.LogCategory;

/**
 * Skip-if-running guards for sync work, at two granularities:
 *
 * <ul>
 * <li><b>Account level</b> ({@link #tryLock}/{@link #unlock}) — serializes the
 * whole-account scheduled pass ({@code MailSyncService.syncAllFolders}); a
 * second account pass is dropped, not queued.</li>
 * <li><b>Folder level</b> ({@link #tryLockFolder}/{@link #unlockFolder}) —
 * deduplicates per-folder cycles. Every {@code GET /emails} dispatches a
 * background folder cycle; without this guard rapid page/folder navigation
 * stacks identical cycles that then serialize on the per-account IMAP
 * connection lock and burn executor permits doing duplicate work.</li>
 * </ul>
 *
 * Both are non-blocking {@code tryLock} guards — a raced cycle is skipped,
 * never queued. What the skip costs differs by level, so read the method you
 * are calling rather than this paragraph: the running <em>folder</em> cycle
 * publishes the same {@code sync_completed} event the skipped one would have,
 * so the client still refreshes; a dropped <em>account</em> pass is not
 * discarded but absorbed, see {@link #tryLock}. One folder-level caller may not
 * be skipped and is queued once instead: {@link #tryLockFolderOrRunAfter}.
 */
@Component
public class SyncLockManager {
    private static final Logger log = LoggerFactory.getLogger(SyncLockManager.class);

    private final ApplicationEventPublisher eventPublisher;

    public SyncLockManager(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /**
     * Accounts with a pass in flight, mapped to whether that pass has to report its
     * completion to the client. The flag rides along with the lock instead of
     * living in {@code MailSyncService} so that absorbing a dropped request (see
     * {@link #tryLock}) is atomic against the release — held anywhere else, the
     * running pass could finish in between and the request would be left with
     * nothing to carry it.
     */
    private final ConcurrentMap<Long, Boolean> activeSyncs = new ConcurrentHashMap<>();
    /**
     * Folders with a cycle in flight, mapped to whether another cycle is due once
     * it ends ({@link #tryLockFolderOrRunAfter}). In the lock's own entry for the
     * reason {@link #activeSyncs} carries its flag: recorded anywhere else, the
     * request could land after the release and be left with no cycle to follow.
     */
    private final ConcurrentMap<FolderKey, Boolean> activeFolderSyncs = new ConcurrentHashMap<>();

    /**
     * Attempts to acquire the lock for an account.
     *
     * <p>
     * A dropped pass is not simply discarded when it was asked to report: the pass
     * already running <em>absorbs</em> the obligation and reports for both. The
     * user pressed Synchronise and a sync is indeed running, so its completion
     * answers them truthfully; without this the request would vanish and the client
     * would sit on "Synchronising…" until its own fallback timer gave up.
     *
     * @param reportOnFinish
     *            whether the caller needs the finished pass reported to the client
     * @return true if the lock was acquired, false if a sync is already in
     *         progress.
     */
    public boolean tryLock(Long accountId, boolean reportOnFinish) {
        /*
         * compute() hands back the new value, not whether the entry was created, so the
         * answer is smuggled out of the remapping function. It has to be one operation:
         * a putIfAbsent followed by a separate escalation loses the flag when the
         * running pass releases the lock between the two.
         */
        boolean[] acquired = {false};
        activeSyncs.compute(accountId, (_, running) -> {
            if (running == null) {
                acquired[0] = true;
                return reportOnFinish;
            }
            return running || reportOnFinish;
        });

        if (acquired[0]) {
            log.debug("{} Acquired lock for account id={}", LogCategory.SYNC, accountId);
        } else {
            log.warn("{} Duplicate lock attempt for account id={} rejected{}", LogCategory.SYNC, accountId,
                    reportOnFinish ? "; the running pass will report its completion" : "");
        }
        return acquired[0];
    }

    /**
     * Releases the account lock.
     *
     * @return true when the released pass was asked to report its completion — by
     *         its own caller, or by a request it absorbed while running.
     */
    public boolean unlock(Long accountId) {
        Boolean reportOnFinish = activeSyncs.remove(accountId);
        if (reportOnFinish == null) {
            log.trace("{} Attempted to release a non-existent lock for account id={}", LogCategory.SYNC, accountId);
            return false;
        }
        log.debug("{} Released lock for account id={}", LogCategory.SYNC, accountId);
        return reportOnFinish;
    }

    /**
     * Whether someone is waiting for the report of the account's running pass: its
     * own caller pressed Synchronise, or a press met it running and was absorbed
     * ({@link #tryLock}). Read by work the pass does after its folders, which gives
     * way so the answer is not held back for it (#1128).
     */
    public boolean reportAwaited(Long accountId) {
        return Boolean.TRUE.equals(activeSyncs.get(accountId));
    }

    /**
     * Attempts to acquire the per-folder cycle lock. Callers skip the cycle when
     * this returns {@code false} — an identical cycle is already running and will
     * deliver the same result.
     */
    public boolean tryLockFolder(Long accountId, String folderName) {
        boolean acquired = activeFolderSyncs.putIfAbsent(new FolderKey(accountId, folderName), Boolean.FALSE) == null;
        if (!acquired) {
            log.debug("{} Folder cycle for account id={} folder {} already running; skipping.", LogCategory.SYNC,
                    accountId, folderName);
        }
        return acquired;
    }

    /**
     * {@link #tryLockFolder} for a caller whose cycle the running one cannot stand
     * in for: one asked for because mail arrived (#971). The running cycle may have
     * read the server before the message got there, so skipping would leave the
     * message for the next scheduled pass, the wait the request exists to avoid.
     * When the lock is held, the request is recorded on it instead, and
     * {@link #unlockFolder} publishes a {@link FolderCycleRequestedEvent} once the
     * running cycle ends. Requests that meet the same running cycle make one cycle
     * after it, not one each.
     *
     * @return whether the lock was acquired; {@code false} when the request was
     *         recorded for after the running cycle.
     */
    public boolean tryLockFolderOrRunAfter(Long accountId, String folderName) {
        boolean[] acquired = {false};
        activeFolderSyncs.compute(new FolderKey(accountId, folderName), (_, running) -> {
            if (running == null) {
                acquired[0] = true;
                return Boolean.FALSE;
            }
            return Boolean.TRUE;
        });
        if (!acquired[0]) {
            log.debug("{} Folder cycle for account id={} folder {} already running; another follows it.",
                    LogCategory.SYNC, accountId, folderName);
        }
        return acquired[0];
    }

    /**
     * Releases the folder lock, and asks for the cycle a request recorded on it is
     * owed ({@link #tryLockFolderOrRunAfter}). The event goes out after the lock is
     * free, so the cycle it starts can take it. Its failure is logged and goes no
     * further: the callers release in a {@code finally}, where an exception would
     * replace the one that sent them there, and the next scheduled pass syncs the
     * folder anyway.
     */
    public void unlockFolder(Long accountId, String folderName) {
        Boolean runAfter = activeFolderSyncs.remove(new FolderKey(accountId, folderName));
        if (Boolean.TRUE.equals(runAfter)) {
            try {
                eventPublisher.publishEvent(new FolderCycleRequestedEvent(accountId, folderName));
            } catch (RuntimeException e) {
                log.warn("{} Could not ask for the cycle of folder {} of account id={} that was due after this one: {}",
                        LogCategory.SYNC, folderName, accountId, e.getMessage());
            }
        }
    }

    private record FolderKey(Long accountId, String folderName) {
    }
}
