package org.voxrox.mailbackend.feature.mail.service;

import java.util.List;
import java.util.Locale;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Folder;
import jakarta.mail.FolderClosedException;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;
import jakarta.mail.StoreClosedException;
import jakarta.mail.UIDFolder;
import jakarta.mail.event.MailEvent;

import org.eclipse.angus.mail.iap.ConnectionException;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.ResyncData;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;
import org.voxrox.mailbackend.util.LogCategory;

@Component
public class ImapFolderExecutor {
    private static final Logger log = LoggerFactory.getLogger(ImapFolderExecutor.class);
    private final ImapConnectionManager connectionManager;

    public ImapFolderExecutor(ImapConnectionManager connectionManager) {
        this.connectionManager = connectionManager;
    }

    /**
     * Runs the action on a folder in read-only mode.
     *
     * <p>
     * Every caller states its {@link Lane} — there is no default. A wrong lane is
     * not a compile error and shows up only as latency (a user's fetch queued
     * behind a sync, or a sync monopolizing the connection the user's work needs),
     * which is the kind of mistake nothing downstream would catch.
     */
    public <R> @Nullable R executeReadOnly(Long accountId, Lane lane, String folderName, ImapFolderAction<R> action) {
        return execute(accountId, lane, folderName, Folder.READ_ONLY, action);
    }

    /**
     * Runs the action on a folder in read-write mode.
     *
     * <p>
     * Closing the folder afterwards expunges nothing. An action that deletes a
     * message expunges that message itself, because the folder may hold others that
     * another client marked {@code \Deleted} and left for its user (#1067).
     */
    public <R> @Nullable R executeReadWrite(Long accountId, Lane lane, String folderName, ImapFolderAction<R> action) {
        return execute(accountId, lane, folderName, Folder.READ_WRITE, action);
    }

    /**
     * Read-only variant that asks the server to resynchronize the caller's known
     * window during SELECT (RFC 7162 QRESYNC) instead of leaving the client to
     * enumerate every UID afterwards.
     *
     * <p>
     * The action receives what the SELECT reported: a {@code VANISHED (EARLIER)}
     * response becomes a {@link org.eclipse.angus.mail.imap.MessageVanishedEvent}
     * carrying the expunged UIDs, a flag change becomes a
     * {@link jakarta.mail.event.MessageChangedEvent}. {@code null} means the folder
     * was opened without resynchronization — no {@code resync} was supplied, the
     * server does not advertise QRESYNC or rejected it, or the provider handed back
     * something that is not an {@link IMAPFolder}. An <em>empty</em> list is the
     * opposite statement: the resynchronization ran and nothing changed. Callers
     * must keep the two apart, because "not asked" and "asked, nothing vanished"
     * lead to different cleanup decisions.
     *
     * <p>
     * A folder that is not resynchronized is still opened with CONDSTORE enabled
     * where the server allows it, because the cycle that follows needs the folder's
     * HIGHESTMODSEQ either way — see {@code openForSync}. That does not change the
     * answer: the event list is still {@code null}.
     */
    public <R> @Nullable R executeReadOnlyResynced(Long accountId, Lane lane, String folderName,
            @Nullable ResyncRequest resync, ImapResyncFolderAction<R> action) {
        return execute(accountId, lane, folderName,
                (store, folder) -> openForSync(store, folder, Folder.READ_ONLY, resync, folderName), action);
    }

    /**
     * What the caller already mirrors of a folder, in the form the QRESYNC SELECT
     * parameter needs: the {@code uidValidity} the local rows were fetched under,
     * the MODSEQ they are current as of, and the UID range they span.
     *
     * <p>
     * The range is the point of the record. QRESYNC's optional known-uids argument
     * limits both the VANISHED and the FETCH half of the response to UIDs the
     * client cares about (RFC 7162 §3.2.5), and this client mirrors a recency
     * window, not the whole folder — without it a mailbox whose old mail was purged
     * server-side would report thousands of expunged UIDs the client never held.
     */
    public record ResyncRequest(long uidValidity, long modSeq, long minUid, long maxUid) {
    }

    /**
     * How a folder gets opened: plainly for every caller but the sync cycle, which
     * brings its own sequence. Returns what the SELECT reported, with the meaning
     * {@link #executeReadOnlyResynced} gives it.
     */
    @FunctionalInterface
    private interface FolderOpener {
        @Nullable
        List<MailEvent> open(Store store, Folder folder) throws MessagingException;
    }

    /**
     * Internal method wrapping the logic of acquiring the store, opening the folder
     * and handling errors. The lambda (store) -> { ... } now matches the
     * StoreAction interface in ImapConnectionManager.
     */
    private <R> @Nullable R execute(Long accountId, Lane lane, String folderName, int mode,
            ImapFolderAction<R> action) {
        return execute(accountId, lane, folderName, (_, folder) -> {
            folder.open(mode);
            return null;
        }, (folder, uidFolder, _) -> action.apply(folder, uidFolder));
    }

    private <R> @Nullable R execute(Long accountId, Lane lane, String folderName, FolderOpener opener,
            ImapResyncFolderAction<R> action) {
        return connectionManager.executeWithLock(accountId, lane, store -> {
            Folder folder = null;
            try {
                /*
                 * Open the folder through connectionManager, which guarantees that the Store is
                 * connected.
                 */
                folder = store.getFolder(folderName);

                if (!folder.exists()) {
                    throw new ResourceNotFoundException("Folder '" + folderName + "' was not found on the server.",
                            "error.folder.notFoundOnServer");
                }

                List<MailEvent> resyncEvents;
                try {
                    resyncEvents = opener.open(store, folder);
                } catch (MessagingException e) {
                    throw closedConnectionAsStoreClosed(store, e);
                }

                if (!(folder instanceof UIDFolder uidFolder)) {
                    throw new MailOperationException(ErrorCode.INTERNAL_ERROR,
                            "Folder " + folderName + " does not support UID operations.");
                }

                return action.apply(folder, uidFolder, resyncEvents);

            } catch (AuthenticationFailedException e) {
                /*
                 * Let it propagate out of the action lambda so that
                 * ImapConnectionManager.executeWithLock can refresh the OAuth token once and
                 * retry the whole action. After a failed retry ConnectionManager wraps it as
                 * MailConnectionException, which GlobalExceptionHandler translates into HTTP
                 * 503 / the precise error code.
                 */
                throw e;

            } catch (MessagingException e) {
                /*
                 * Log with the full stack trace — the exception is converted below, into a
                 * ResourceNotFoundException that carries no cause or a MailOperationException
                 * that keeps it, so on the first path this is the last place the original stack
                 * is visible.
                 *
                 * Except a connection the server closed: the sync's retry reconnects and logs
                 * it again, and an ERROR with a stack for a drop it recovers from reads as a
                 * failure in the log. The MailOperationException below keeps the cause for
                 * whoever records a failure that lasts.
                 */
                if (TransientMailErrors.isClosedConnection(e)) {
                    log.warn("{} The server closed the connection in folder {}: {}", LogCategory.IMAP, folderName,
                            e.getMessage());
                } else {
                    log.error("{} IMAP error in folder {}: {}", LogCategory.IMAP, folderName, e.getMessage(), e);
                }

                /*
                 * Best-effort classification from the server message. JavaMail does not expose
                 * structured IMAP result codes, so this is a substring heuristic — and the
                 * message is provider/locale-dependent and may be null. Guard the null before
                 * matching (mirrors ImapActionService); do not "improve" this by assuming a
                 * localized server reply.
                 */
                String errorMsg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
                if (errorMsg.contains("not found") || errorMsg.contains("no such folder")) {
                    throw new ResourceNotFoundException("Folder '" + folderName + "' was not found on the server.",
                            "error.folder.notFoundOnServer");
                }

                throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR,
                        "Failed to communicate with the server", e);

            } catch (ResourceNotFoundException | MailOperationException e) {
                // AppException subtypes — pass through to GlobalExceptionHandler unchanged
                throw e;
            } catch (TransientImapException e) {
                /*
                 * A transient connectivity blip raised by the caller's action (the sync cycle).
                 * Pass it through unchanged — mirroring the AuthenticationFailedException
                 * pass-through above — so the caller's bounded retry loop can reconnect and
                 * retry, instead of it being flattened into a generic MailOperationException
                 * and logged here as an "unexpected" error.
                 */
                throw e;
            } catch (Exception e) {
                log.error("{} Unexpected error: {}", LogCategory.IMAP, e.getMessage(), e);
                throw new MailOperationException(ErrorCode.INTERNAL_ERROR, "Unexpected IMAP error", e);
            } finally {
                if (folder != null && folder.isOpen()) {
                    try {
                        /*
                         * close(false) in both modes, never close(true) and never the inherited no-arg
                         * close(), which is close(true). Folder does implement AutoCloseable, so a
                         * try-with-resources compiles here, and that is the reason this is a
                         * try/finally and not a resource block.
                         *
                         * close(true) is IMAP CLOSE on a read-write folder, and CLOSE removes every
                         * message carrying \Deleted (RFC 3501 §6.4.2), not only the ones this client
                         * marked: a message another client left marked deleted in the folder was
                         * permanently gone after this client set a flag beside it (#1067). An action
                         * that deletes a message expunges that message itself
                         * (ImapActionService.expungeOnly). close(false) on a read-write folder is
                         * UNSELECT where advertised, otherwise EXAMINE and then CLOSE; on a read-only
                         * one it is CLOSE, which expunges nothing there.
                         */
                        folder.close(false);
                    } catch (MessagingException e) {
                        log.warn("{} Error while closing folder {}: {}", LogCategory.IMAP, folderName, e.getMessage());
                    }
                }
            }
        });
    }

    /**
     * The open's report of a connection the server closed, in the type every other
     * IMAP command reports one with.
     *
     * <p>
     * Under any other command Angus turns a {@code BYE}, sent by the server or read
     * as the end of the stream, into a {@link StoreClosedException} or a
     * {@link FolderClosedException} ({@code IMAPFolder.doCommand}), and
     * {@link TransientMailErrors#isClosedConnection} reads those. The open alone
     * reports it as a plain {@link MessagingException} around the
     * {@link ConnectionException} ({@code IMAPFolder.logoutAndThrow}). That shape
     * is also the one a server refusing a new connection takes, with a {@code BYE}
     * greeting ({@code IMAPStore.protocolConnect}), so the classification cannot
     * read it without retrying refused connections too, which connecting retries
     * already (#739). Here it means only the first: the open had its connection
     * before the EXAMINE or SELECT the {@code BYE} answered, and a connection the
     * store could not open for it arrives as {@code "connection failure"}, with no
     * cause.
     *
     * <p>
     * Measured on 2026-12-16: seznam.cz dropped a pooled connection at the EXAMINE
     * ({@code Connection dropped by server?}), and Outlook.com ended a session
     * whose OAuth token had expired
     * ({@code Session invalidated - AccessTokenExpired}). Both failed the whole
     * pass until the next one, five minutes later.
     *
     * @return {@code e} itself unless it is that shape
     */
    private static MessagingException closedConnectionAsStoreClosed(Store store, MessagingException e) {
        if (e instanceof StoreClosedException || e instanceof FolderClosedException
                || !(e.getCause() instanceof ConnectionException)) {
            return e;
        }
        return new StoreClosedException(store, e.getMessage(), e);
    }

    /**
     * Opens the folder for a sync cycle, asking the SELECT for as much of the
     * cycle's work as the server can do there. Each step is the fallback of the one
     * before it:
     * <ol>
     * <li><b>QRESYNC</b>, when the caller has a {@link ResyncRequest} and the
     * server advertises QRESYNC. The only step that returns events.</li>
     * <li><b>CONDSTORE</b> ({@code EXAMINE folder (CONDSTORE)}): nothing is
     * resynchronized, but the response now carries HIGHESTMODSEQ, which the cycle
     * stores as the MODSEQ the next QRESYNC SELECT resumes from, and which a
     * CONDSTORE-only server's cycle compares against.</li>
     * <li><b>Plain</b>, otherwise.</li>
     * </ol>
     *
     * <p>
     * The CONDSTORE step exists because a plain SELECT is not required to report
     * HIGHESTMODSEQ at all: RFC 7162 §3.1.2.1 asks for it only once the client has
     * issued a CONDSTORE enabling command, and Dovecot keeps to that. Without this
     * step a Dovecot folder never had a MODSEQ to resynchronize from
     * ({@code MailSyncQresyncDovecotIT}; what the missing value did instead is on
     * {@code FolderSyncStateEntity.getModseqBaseline}).
     *
     * <p>
     * A failed step degrades instead of failing the cycle. Advertising an extension
     * and honouring it are two different things — an intermediary, or a server
     * whose CAPABILITY outruns its SELECT, can reject the ENABLE or the parameter —
     * and a folder that can only be opened one way must still be syncable. Without
     * this the cycle would end in last_error, retry, and fail identically forever:
     * an account no user could fix. Re-opening the same Folder is safe because the
     * failure happened before it became open: Angus sets {@code opened} only after
     * SELECT/EXAMINE returns, and both failure paths release the protocol and throw
     * ahead of that.
     *
     * <p>
     * Capabilities are probed here rather than by the caller because the
     * {@link Store} only exists inside the lock this class holds; asking for an
     * extension the server does not advertise is a protocol error, not a graceful
     * degradation. Angus sends the required {@code ENABLE} itself — it has to
     * happen before the mailbox is selected (RFC 5161), which is exactly the window
     * {@link IMAPFolder#open(int, ResyncData)} owns and no caller of ours does.
     *
     * <p>
     * Every step logs why it was skipped, because a skip is otherwise invisible: a
     * server that advertises neither CONDSTORE nor QRESYNC never stores a MODSEQ
     * baseline, so {@code resync} arrives null and the folder is opened plainly
     * without a word — which reads exactly like a QRESYNC path that is broken.
     * Telling the two apart on the seznam.cz account took reading
     * `folder_sync_state` out of the database and walking three classes; it should
     * take one line of the log.
     */
    private static @Nullable List<MailEvent> openForSync(Store store, Folder folder, int mode,
            @Nullable ResyncRequest resync, String folderName) throws MessagingException {
        if (!(folder instanceof IMAPFolder imapFolder)) {
            log.debug("{} Opening folder {} plainly: the provider returned a folder that is not an IMAPFolder.",
                    LogCategory.IMAP, folderName);
            folder.open(mode);
            return null;
        }
        ImapCapabilities caps = ImapCapabilities.probe(store);

        String notResynced;
        if (resync == null) {
            notResynced = "the folder has no MODSEQ baseline or no local UID range yet";
        } else if (!caps.hasQresync()) {
            notResynced = "the server does not advertise QRESYNC";
        } else {
            try {
                List<MailEvent> events = imapFolder.open(mode,
                        new ResyncData(resync.uidValidity(), resync.modSeq(), resync.minUid(), resync.maxUid()));
                log.debug("{} Opened folder {} with QRESYNC (uidvalidity {}, modseq {}, UIDs {}-{}): {} event(s).",
                        LogCategory.IMAP, folderName, resync.uidValidity(), resync.modSeq(), resync.minUid(),
                        resync.maxUid(), events == null ? 0 : events.size());
                return events == null ? List.of() : events;
            } catch (MessagingException e) {
                log.warn("{} QRESYNC open of folder {} failed ({}); opening it without resynchronization.",
                        LogCategory.IMAP, folderName, e.getMessage());
                notResynced = "the QRESYNC open failed";
            }
        }

        String noCondstore;
        if (!caps.canSelectWithCondstore()) {
            noCondstore = "the server does not advertise both CONDSTORE and ENABLE";
        } else {
            try {
                imapFolder.open(mode, ResyncData.CONDSTORE);
                log.debug("{} Opened folder {} with CONDSTORE (HIGHESTMODSEQ {}), not resynchronized: {}.",
                        LogCategory.IMAP, folderName, imapFolder.getHighestModSeq(), notResynced);
                return null;
            } catch (MessagingException e) {
                log.warn("{} CONDSTORE open of folder {} failed ({}); opening it plainly instead.", LogCategory.IMAP,
                        folderName, e.getMessage());
                noCondstore = "the CONDSTORE open failed";
            }
        }

        log.debug("{} Opening folder {} plainly: {}, and {}.", LogCategory.IMAP, folderName, notResynced, noCondstore);
        folder.open(mode);
        return null;
    }
}
