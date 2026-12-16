package org.voxrox.mailbackend.feature.mail.service;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.core.config.mail.ImapIdleProperties;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.mail.dto.FolderConstants;
import org.voxrox.mailbackend.feature.mail.event.FolderCycleRequestedEvent;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

/**
 * Watches each account's Inbox over IMAP IDLE (RFC 2177), so that mail is
 * downloaded and announced within seconds of reaching the server rather than at
 * the next scheduled pass (#971).
 *
 * <p>
 * One connection per account, of its own ({@link InboxIdleWatcher}), where the
 * server advertises IDLE after the login. It holds the Inbox open read-only and
 * downloads nothing: when the server reports new mail ({@code * n EXISTS}) it
 * asks for a cycle of the Inbox ({@link FolderCycleRequestedEvent}), the same
 * cycle the scheduled pass runs, so what counts as arrived, the notification
 * and the client's refresh all stay on the one tested path. A request that
 * meets the Inbox's cycle already running is run again once that ends
 * ({@link SyncLockManager#tryLockFolderOrRunAfter}), since the running cycle
 * may have read the server before the message got there.
 *
 * <p>
 * The scheduled pass stays, and is what this falls back to: for the other
 * folders, for a server without IDLE, for an account whose server refuses the
 * extra connection, and while a connection that died without a word has not yet
 * been found out. That happens when the IDLE is ended to be sent again
 * ({@link ImapIdleProperties#reissueInterval()}), or at once when the wall
 * clock jumps, which is the computer waking from sleep: Angus ignores the read
 * timeout while an IDLE runs (it reads on past a timeout that transferred
 * nothing), so the first read that can time out is one that begins after the
 * client's {@code DONE} ({@link BoundedImapProtocol#readIdleResponse}).
 *
 * <p>
 * Which accounts are watched follows the scheduled pass: {@link #watch} is
 * given the accounts each pass syncs, starts a watcher for each that has none
 * and stops those no longer among them. An account the server says has no IDLE
 * is not tried again until the backend restarts. A watcher whose connection is
 * closed or lost asks whether its account is still one to watch before it opens
 * another, which is how a deleted, switched-off or signed-out account ends its
 * watch without waiting for the next pass
 * ({@link ImapConnectionManager#closeIdleStore}). A watch is not a sync for
 * {@link SyncCrashGuard}, which would count every crash against every watched
 * account; it has a guard of its own, {@link IdleCrashGuard}, that stops the
 * watch rather than the sync.
 */
@Component
public class InboxIdleService {

    private static final Logger log = LoggerFactory.getLogger(InboxIdleService.class);

    /**
     * How many check intervals the wall clock may move between two checks before
     * the gap is taken for the computer having slept. Generous, so a check delayed
     * by a busy machine does not end every IDLE.
     */
    private static final int SLEEP_GAP_CHECKS = 3;

    private final ImapConnectionManager connections;
    private final AccountRepository accountRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final IdleCrashGuard crashGuard;
    private final ImapIdleProperties props;

    private final Map<Long, InboxIdleWatcher> watchers = new ConcurrentHashMap<>();
    /**
     * Accounts whose server does not advertise IDLE, until the backend restarts.
     */
    private final Set<Long> withoutIdle = ConcurrentHashMap.newKeySet();
    /**
     * Accounts with a cycle request waiting out
     * {@link ImapIdleProperties#debounce()}, and the request.
     */
    private final Map<Long, ScheduledFuture<?>> pendingRequests = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer;
    private final ScheduledFuture<?> checks;
    private volatile long lastCheckMillis = System.currentTimeMillis();

    public InboxIdleService(ImapConnectionManager connections, AccountRepository accountRepository,
            ApplicationEventPublisher eventPublisher, IdleCrashGuard crashGuard, ImapIdleProperties props) {
        this.connections = connections;
        this.accountRepository = accountRepository;
        this.eventPublisher = eventPublisher;
        this.crashGuard = crashGuard;
        this.props = props;
        this.timer = Executors
                .newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("imap-idle-timer").factory());
        long check = props.checkInterval().toMillis();
        this.checks = timer.scheduleWithFixedDelay(this::check, check, check, TimeUnit.MILLISECONDS);
    }

    /**
     * Brings the watched accounts in line with {@code accounts}, the ones the
     * scheduled pass has just synced: a watcher for each that has none, and none
     * for an account not among them. An account whose sync is paused after repeated
     * crashes ({@link SyncCrashGuard}) is not watched either, since its server is
     * what the pause keeps the backend from reading, nor one whose watch was
     * stopped after repeated crashes ({@link IdleCrashGuard}).
     */
    public void watch(Collection<AccountEntity> accounts) {
        if (!props.enabled()) {
            return;
        }
        Set<Long> wanted = new HashSet<>();
        for (AccountEntity account : accounts) {
            if (!account.isSyncPaused() && crashGuard.allows(account) && !withoutIdle.contains(account.getId())) {
                wanted.add(account.getId());
            }
        }
        for (Long accountId : List.copyOf(watchers.keySet())) {
            if (!wanted.contains(accountId)) {
                stop(accountId);
            }
        }
        for (Long accountId : wanted) {
            if (!watchers.containsKey(accountId)) {
                InboxIdleWatcher watcher = new InboxIdleWatcher(accountId, connections, this, props);
                if (watchers.putIfAbsent(accountId, watcher) == null) {
                    watcher.start();
                }
            }
        }
    }

    /** Ends the account's watch, if it has one. */
    void stop(Long accountId) {
        InboxIdleWatcher watcher = watchers.remove(accountId);
        if (watcher != null) {
            watcher.stop();
        }
    }

    // @callerless The tests' view of the watch: production acts on what the watch
    // does (connections, cycles), and only a test has to know that it ended, so
    // the next test starts without a watcher from the last one.
    /** Whether a watcher runs for the account. */
    boolean isWatching(Long accountId) {
        return watchers.containsKey(accountId);
    }

    /**
     * The server reported new mail in the account's Inbox, or the watcher has just
     * opened the Inbox and cannot know what arrived while nothing watched it. Asks
     * for a cycle of the Inbox once {@link ImapIdleProperties#debounce()} has
     * passed, so a burst of responses, or of mail, is one cycle.
     *
     * <p>
     * Called on the watcher's own thread: from its response handler while the
     * protocol reads the IDLE's responses, and once it has opened the Inbox. It
     * must not touch the folder, which that thread is reading from, and any call on
     * it from another thread ends the IDLE.
     */
    void mailArrived(Long accountId) {
        try {
            pendingRequests.computeIfAbsent(accountId, id -> timer.schedule(() -> requestInboxCycle(id),
                    props.debounce().toMillis(), TimeUnit.MILLISECONDS));
        } catch (RejectedExecutionException e) {
            // Shutting down: nothing is left to run the cycle.
            log.debug("{} Not asking for a cycle of the Inbox of account {}: shutting down.", LogCategory.SYNC,
                    accountId);
        }
    }

    private void requestInboxCycle(Long accountId) {
        pendingRequests.remove(accountId);
        try {
            eventPublisher.publishEvent(new FolderCycleRequestedEvent(accountId, FolderConstants.INBOX));
        } catch (RuntimeException e) {
            log.warn("{} Could not ask for a cycle of the Inbox of account {}: {}", LogCategory.SYNC, accountId,
                    e.getMessage());
        }
    }

    /**
     * Whether the account is still one to watch, asked by its watcher before it
     * opens another connection: still there, switched on, signed in and not paused.
     * A database that cannot answer keeps the watch going; the next pass's
     * {@link #watch} corrects it.
     */
    boolean stillWatched(Long accountId) {
        if (!props.enabled() || withoutIdle.contains(accountId)) {
            return false;
        }
        try {
            return accountRepository.findById(accountId)
                    .filter(a -> a.isActive() && !a.isRequiresReauth() && !a.isSyncPaused()).isPresent();
        } catch (RuntimeException e) {
            log.debug("{} Could not read whether account {} is still to be watched: {}", LogCategory.IMAP, accountId,
                    e.getMessage());
            return true;
        }
    }

    /**
     * The account's server does not advertise IDLE: its mail comes with the
     * scheduled pass.
     */
    void idleUnsupported(Long accountId) {
        if (withoutIdle.add(accountId)) {
            log.info("{} The mail server of account {} does not offer IDLE; its new mail is checked for on the "
                    + "scheduled pass only.", LogCategory.IMAP, accountId);
        }
    }

    /** A watcher's thread has started, before it opens its first connection. */
    void watchStarted(Long accountId) {
        crashGuard.started(accountId);
    }

    /**
     * A watcher's connection answered the end of an IDLE, so what its server sends
     * has not ended the process.
     */
    void proven(Long accountId) {
        crashGuard.proven(accountId);
    }

    /**
     * A watcher's thread is ending; forget it unless another has taken its place.
     */
    void ended(Long accountId, InboxIdleWatcher watcher) {
        watchers.remove(accountId, watcher);
        crashGuard.ended(accountId);
    }

    /**
     * Ends each IDLE that has run for {@link ImapIdleProperties#reissueInterval()},
     * so its watcher sends the next, and every IDLE when the wall clock has jumped
     * past what the checks account for: the computer slept, and a connection that
     * lived through that is the exception.
     */
    void check() {
        try {
            long nowMillis = System.currentTimeMillis();
            long gap = nowMillis - lastCheckMillis;
            lastCheckMillis = nowMillis;
            boolean slept = gap > SLEEP_GAP_CHECKS * props.checkInterval().toMillis();
            if (slept && !watchers.isEmpty()) {
                log.info("{} {} s passed between two checks, so the computer probably slept; ending every IDLE so a "
                        + "connection lost meanwhile is found out now.", LogCategory.IMAP, gap / 1000);
            }
            long nowNanos = System.nanoTime();
            for (InboxIdleWatcher watcher : watchers.values()) {
                watcher.endIdleIfDue(nowNanos, slept);
            }
        } catch (RuntimeException e) {
            // A scheduled task that throws is never run again.
            log.warn("{} The IDLE check failed: {}", LogCategory.IMAP, e.getMessage(), e);
        }
    }

    @PreDestroy
    void shutdown() {
        checks.cancel(false);
        pendingRequests.values().forEach(request -> request.cancel(false));
        timer.shutdownNow();
        for (Long accountId : List.copyOf(watchers.keySet())) {
            stop(accountId);
        }
    }
}
