package org.voxrox.mailbackend.feature.mail.service;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.LogMasker;

import module java.base;

/**
 * Stops watching the Inbox of an account whose watch keeps ending the backend
 * process (#971).
 *
 * <p>
 * The watch ({@link InboxIdleService}) holds a connection open all the time and
 * reads whatever the server sends on it. The protocol's bounds apply there as
 * on every connection ({@link BoundedImapProtocol}), and {@link SyncCrashGuard}
 * is what closes the restart loop for a shape nobody has found yet: but it
 * cannot cover the watch. It counts a crash against every account whose sync
 * was running, and a watch is always running, so every crash, whatever its
 * cause, would count against every account and pause them all.
 *
 * <p>
 * So the watch has a guard of its own, which costs less when it is wrong: at
 * the limit it stops the watch, not the sync, and the account's mail comes with
 * the scheduled pass, as it did before the watch existed. It counts the way
 * {@link SyncCrashGuard} does: a marker in the database while the account's
 * watch runs, read at startup, and counted only when the shell says it
 * restarted the backend after an exit it did not ask for
 * ({@value SyncCrashGuard#PREVIOUS_EXIT_VARIABLE}). The count starts over:
 * <ul>
 * <li>when a watch sees its connection answer the end of an IDLE, every nine
 * minutes by default, which a connection whose server keeps ending the process
 * does not live to do; and</li>
 * <li>at every start the shell did not report as a restart after a crash, for
 * every account. An account whose watch was stopped by a loop another account
 * caused gets it back the next time the app starts, and one whose server ends
 * the process costs, each time the user starts the app, the three restarts the
 * shell makes before it gives up, which the sync's guard costs once.</li>
 * </ul>
 *
 * <p>
 * A safety net, not a gate, like {@link SyncCrashGuard}: a write it cannot make
 * is logged, and the watch goes on.
 */
@Component
public class IdleCrashGuard implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(IdleCrashGuard.class);

    /**
     * Crashes in a row during an account's watch before the watch is stopped; the
     * sync's, for the same reason: the shell restarts the backend three times
     * within a minute before it gives up.
     */
    static final int CRASHES_BEFORE_STOP = SyncCrashGuard.CRASHES_BEFORE_PAUSE;

    private final AccountRepository accountRepository;
    private final Environment environment;

    /**
     * Watches of one account running in this process: a watch that was stopped can
     * still be ending when the next one starts, and the marker may only be cleared
     * when the last of them ends.
     */
    private final ConcurrentMap<Long, Running> running = new ConcurrentHashMap<>();

    private static final class Running {
        private int count;
    }

    public IdleCrashGuard(AccountRepository accountRepository, Environment environment) {
        this.accountRepository = accountRepository;
        this.environment = environment;
    }

    /**
     * Runs once every singleton exists, which is before the scheduler starts the
     * first watch.
     */
    @Override
    public void afterSingletonsInstantiated() {
        reconcileInterruptedWatches(environment.getProperty(SyncCrashGuard.PREVIOUS_EXIT_VARIABLE));
    }

    /**
     * Counts the watches the previous process left running, or, when the shell did
     * not restart it after a crash, starts every account's count over. Catches
     * every runtime exception, as {@link SyncCrashGuard} does: it runs inside the
     * context's startup, which an exception would end.
     *
     * @param previousExit
     *            the exit code the shell reports for the previous process, or
     *            {@code null} when it asked for that exit or did not see it
     */
    void reconcileInterruptedWatches(@Nullable String previousExit) {
        try {
            if (previousExit == null || previousExit.isBlank()) {
                int reset = accountRepository.resetIdleCrashGuard();
                if (reset > 0) {
                    log.info("{} Started rather than restarted after a crash: the Inbox watch of {} account(s) "
                            + "starts afresh.", LogCategory.IMAP, reset);
                }
                return;
            }
            for (AccountEntity account : accountRepository.findByIdleStartedAtIsNotNull()) {
                reconcile(account, previousExit);
            }
        } catch (RuntimeException e) {
            log.warn("{} Could not read which Inbox watches the previous backend left running: {}", LogCategory.IMAP,
                    e.getMessage());
        }
    }

    private void reconcile(AccountEntity account, String previousExit) {
        String maskedEmail = LogMasker.maskEmail(account.getEmail());
        int crashes = account.getIdleCrashes() + 1;
        accountRepository.recordIdleCrash(account.getId(), crashes);
        if (crashes < CRASHES_BEFORE_STOP) {
            log.warn(
                    "{} The previous backend ended (exit {}) while it watched the Inbox of {}: crash {} of {} "
                            + "before the watch stops.",
                    LogCategory.IMAP, previousExit, maskedEmail, crashes, CRASHES_BEFORE_STOP);
            return;
        }
        log.error(
                "{} The backend ended (last exit {}) while it watched the Inbox of {} {} times in a row; its new "
                        + "mail now comes with the scheduled pass.",
                LogCategory.IMAP, previousExit, maskedEmail, crashes);
        AuditLog.failure("idle_watch_stopped_after_crashes", maskedEmail,
                "crashes=" + crashes + " exit=" + previousExit);
    }

    /** Whether the account's Inbox may be watched. */
    boolean allows(AccountEntity account) {
        return account.getIdleCrashes() < CRASHES_BEFORE_STOP;
    }

    /**
     * Marks the start of a watch of the account, which must be paired with
     * {@link #ended} however it ends.
     */
    void started(Long accountId) {
        Running watches = running.computeIfAbsent(accountId, _ -> new Running());
        synchronized (watches) {
            watches.count++;
            if (watches.count == 1) {
                write(() -> accountRepository.markIdleStarted(accountId, LocalDateTime.now()), accountId);
            }
        }
    }

    /** Marks the end of a watch {@link #started} marked. */
    void ended(Long accountId) {
        Running watches = running.get(accountId);
        if (watches == null) {
            return;
        }
        synchronized (watches) {
            if (watches.count == 0) {
                return;
            }
            watches.count--;
            if (watches.count == 0) {
                write(() -> accountRepository.clearIdleStarted(accountId), accountId);
            }
        }
    }

    /**
     * A watch of the account saw its connection answer the end of an IDLE: what the
     * server sends there has not ended the process, so its count starts over.
     */
    void proven(Long accountId) {
        write(() -> accountRepository.clearIdleCrashes(accountId), accountId);
    }

    /**
     * Every runtime exception, as in {@link SyncCrashGuard}: a transaction that
     * cannot begin is a {@code TransactionException}.
     */
    private void write(Runnable update, Long accountId) {
        try {
            update.run();
        } catch (RuntimeException e) {
            log.warn("{} Could not record the Inbox watch of account {} for its crash guard: {}", LogCategory.IMAP,
                    accountId, e.getMessage());
        }
    }
}
