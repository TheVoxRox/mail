package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.protocol.IMAPResponse;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.voxrox.mailbackend.core.config.mail.ImapIdleProperties;
import org.voxrox.mailbackend.feature.mail.dto.FolderConstants;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

/**
 * One account's IDLE connection and the thread that owns it
 * ({@link InboxIdleService}).
 *
 * <p>
 * The thread opens a connection ({@link ImapConnectionManager#openIdleStore}),
 * checks that the server advertises IDLE, opens the Inbox read-only, so the
 * connection can change no flag, and runs {@code IMAPFolder.idle()} until it is
 * told to stop. Each IDLE ends when {@link #endIdleIfDue} asks, and the next
 * starts on the same open folder, so a response that arrives in between reaches
 * the folder all the same. When the connection is closed or lost, the thread
 * opens another after {@link ImapIdleProperties#reconnectDelay()}, doubling on
 * each failure in a row, for as long as the account is still one to watch.
 *
 * <p>
 * The connection is this thread's alone; new mail is reported from it too, as
 * it reads the response ({@link #reportArrivals}). Other threads touch it only
 * in ways Angus provides for: {@link #endIdle} runs
 * {@code IMAPFolder.doCommand} on a thread of its own, which Angus answers by
 * ending the IDLE ({@code DONE}) and waiting for the server's reply under the
 * folder's own lock; and {@link #stop} closes the connection, which ends the
 * IDLE with it. A call on the folder from any other thread would end the IDLE
 * too, which is why nothing else holds it.
 *
 * <p>
 * A watch is marked in the database while it runs ({@link IdleCrashGuard}), so
 * a backend that keeps ending while it does stops watching that Inbox.
 */
final class InboxIdleWatcher {

    private static final Logger log = LoggerFactory.getLogger(InboxIdleWatcher.class);

    /**
     * IDLEs in a row that the server ended by itself within {@link #QUICK_RETURN}
     * before the connection is given up as one that cannot idle. A server answers
     * an IDLE with its tagged reply only once the client sends {@code DONE} (RFC
     * 2177), so this is a server that does something else, and re-issuing at once
     * would be a loop of round trips.
     */
    private static final int QUICK_RETURNS_BEFORE_RECONNECT = 3;
    private static final Duration QUICK_RETURN = Duration.ofSeconds(1);

    private final Long accountId;
    private final ImapConnectionManager connections;
    private final InboxIdleService service;
    private final ImapIdleProperties props;

    private volatile boolean running = true;
    /**
     * The folder while an IDLE runs on it, else null; read by the other threads.
     */
    private volatile @Nullable IMAPFolder idling;
    private volatile long idleStartedNanos;
    /** Whether the IDLE in progress has been asked to end; reset as each starts. */
    private volatile boolean endRequested;
    /**
     * Whether a request to end an IDLE is on its way, so the timer sends no second
     * one meanwhile; over a connection that died it waits out one to two read
     * timeouts ({@link BoundedImapProtocol#readIdleResponse}). Held for the request
     * only, not for the IDLE it was meant for: a request that lands just before the
     * IDLE begins ends nothing, and the IDLE, still due, is asked again at the next
     * check.
     */
    private final AtomicBoolean ending = new AtomicBoolean();
    private final Object pause = new Object();
    /**
     * Whether the connection in use has answered the end of an IDLE; this thread's
     * own.
     */
    private boolean reissued;
    /** Whether any connection of this watch has; this thread's own. */
    private boolean proven;

    InboxIdleWatcher(Long accountId, ImapConnectionManager connections, InboxIdleService service,
            ImapIdleProperties props) {
        this.accountId = accountId;
        this.connections = connections;
        this.service = service;
        this.props = props;
    }

    void start() {
        Thread.ofVirtual().name("imap-idle-" + accountId).start(this::run);
    }

    /**
     * Ends the watch: the connection is closed, which ends the IDLE in progress,
     * and a wait before the next connection is cut short. Closed rather than asked
     * to end the IDLE, since the watch has no further use for it, and a close
     * cannot miss the IDLE the way a request sent just before it begins does. The
     * flag is set first, so a connection the thread is still opening finds it and
     * goes unused.
     */
    void stop() {
        running = false;
        synchronized (pause) {
            pause.notifyAll();
        }
        connections.closeIdleStore(accountId);
    }

    /**
     * Ends the IDLE in progress when it has run for the re-issue interval, or
     * whatever its age when {@code slept}.
     */
    void endIdleIfDue(long nowNanos, boolean slept) {
        if (idling != null && (slept || nowNanos - idleStartedNanos >= props.reissueInterval().toNanos())) {
            endIdle();
        }
    }

    /**
     * Ends the IDLE in progress, unless no IDLE runs or a request to end one is
     * still on its way. On a thread of its own: {@code doCommand} returns once the
     * server has answered the {@code DONE}, which on a connection that died is
     * after one to two read timeouts, and the caller is the timer every watcher
     * shares.
     */
    private void endIdle() {
        IMAPFolder folder = idling;
        if (folder == null || !ending.compareAndSet(false, true)) {
            return;
        }
        endRequested = true;
        try {
            Thread.ofVirtual().name("imap-idle-end-" + accountId).start(() -> {
                try {
                    folder.doCommand(_ -> null);
                } catch (MessagingException | RuntimeException e) {
                    // The watcher's own thread meets the same failure and handles it.
                    log.debug("{} Ending the IDLE of account {} failed: {}", LogCategory.IMAP, accountId,
                            e.getMessage());
                } finally {
                    ending.set(false);
                }
            });
        } catch (RuntimeException e) {
            ending.set(false);
            throw e;
        }
    }

    private void run() {
        Duration delay = props.reconnectDelay();
        boolean lost = false;
        service.watchStarted(accountId);
        try {
            while (running) {
                Store store = null;
                Exception failure = null;
                reissued = false;
                try {
                    store = connections.openIdleStore(accountId);
                    if (!ImapCapabilities.advertisesIdle(store)) {
                        service.idleUnsupported(accountId);
                        return;
                    }
                    IMAPFolder inbox = (IMAPFolder) store.getFolder(FolderConstants.INBOX);
                    inbox.open(Folder.READ_ONLY);
                    reportArrivals(inbox);
                    /*
                     * Whatever reached the Inbox while nothing watched it — before this watch
                     * began, or while its connection was down — has no EXISTS coming for it. One
                     * cycle now takes it, rather than the next scheduled pass.
                     */
                    service.mailArrived(accountId);
                    if (lost) {
                        log.info("{} Watching the Inbox of account {} over IDLE again.", LogCategory.IMAP, accountId);
                    } else {
                        log.debug("{} Watching the Inbox of account {} over IDLE.", LogCategory.IMAP, accountId);
                    }
                    lost = false;
                    idleUntilStopped(inbox);
                } catch (MessagingException | RuntimeException e) {
                    failure = e;
                } finally {
                    if (store != null) {
                        connections.releaseIdleStore(accountId, store);
                    }
                }
                /*
                 * Asked before the failure is reported: an account that was deleted, switched
                 * off or signed out has its connection closed under the watch, and that is the
                 * end of the watch rather than a failure to report.
                 */
                if (!running || !service.stillWatched(accountId)) {
                    return;
                }
                if (lost) {
                    log.debug("{} The IDLE connection of account {} failed again: {}", LogCategory.IMAP, accountId,
                            failure == null ? "ended" : failure.getMessage());
                } else {
                    log.warn(
                            "{} The IDLE connection of account {} failed: {}; new mail waits for the scheduled "
                                    + "pass until it is back.",
                            LogCategory.IMAP, accountId, failure == null ? "ended" : failure.getMessage());
                }
                lost = true;
                /*
                 * The wait starts over only after a connection that answered the end of an
                 * IDLE: one the server closes, or that a response past a bound closes, before
                 * that is no better than one that failed to open, so a server that does it
                 * every time is reconnected to less and less often rather than every
                 * reconnect-delay, each with the Inbox cycle a new connection asks for.
                 */
                if (reissued) {
                    delay = props.reconnectDelay();
                }
                pause(delay);
                delay = min(delay.multipliedBy(2), props.reconnectMaxDelay());
            }
        } finally {
            service.ended(accountId, this);
        }
    }

    /**
     * Hands an EXISTS that raises the Inbox's count to the service, as the protocol
     * reads it. Not through a {@code MessageCountListener}: with one registered,
     * Angus makes a message object for every message an EXISTS announces, and for
     * every EXPUNGE, and the folder keeps them while it is open
     * ({@code IMAPFolder.handleResponse}, read from the 2.0.5 bytecode), so a
     * server that announces two million messages would have this connection hold
     * two million objects for as long as it watches. Without one, an EXISTS grows
     * the folder's two arrays only, which the protocol's bound on the count already
     * prices (B1-3).
     *
     * <p>
     * Runs on the thread that reads the response, this one, while it idles.
     */
    private void reportArrivals(IMAPFolder inbox) throws MessagingException {
        AtomicInteger known = new AtomicInteger(inbox.getMessageCount());
        inbox.doCommand(protocol -> {
            protocol.addResponseHandler(response -> {
                if (!(response instanceof IMAPResponse untagged)) {
                    return;
                }
                if (untagged.keyEquals("EXISTS")) {
                    int count = untagged.getNumber();
                    if (count > known.getAndSet(count)) {
                        service.mailArrived(accountId);
                    }
                } else if (untagged.keyEquals("EXPUNGE")) {
                    known.decrementAndGet();
                }
            });
            return null;
        });
    }

    /**
     * IDLE after IDLE on the open Inbox until the watcher is stopped or the
     * connection fails, which Angus reports by throwing.
     */
    private void idleUntilStopped(IMAPFolder inbox) throws MessagingException {
        int quickReturns = 0;
        while (running) {
            endRequested = false;
            idleStartedNanos = System.nanoTime();
            idling = inbox;
            try {
                inbox.idle();
            } finally {
                idling = null;
            }
            boolean quick = System.nanoTime() - idleStartedNanos < QUICK_RETURN.toNanos();
            if (endRequested) {
                // The server answered the end of an IDLE: the connection works.
                quickReturns = 0;
                reissued = true;
                if (!proven) {
                    proven = true;
                    service.proven(accountId);
                }
            } else if (quick) {
                if (++quickReturns >= QUICK_RETURNS_BEFORE_RECONNECT) {
                    throw new MessagingException(
                            "the server ended " + quickReturns + " IDLE commands in a row without being asked");
                }
            } else {
                quickReturns = 0;
            }
        }
    }

    private void pause(Duration delay) {
        long deadline = System.nanoTime() + delay.toNanos();
        synchronized (pause) {
            long left;
            while (running && (left = deadline - System.nanoTime()) > 0) {
                try {
                    TimeUnit.NANOSECONDS.timedWait(pause, left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    running = false;
                }
            }
        }
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
