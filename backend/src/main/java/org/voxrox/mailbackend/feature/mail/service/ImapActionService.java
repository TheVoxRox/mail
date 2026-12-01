package org.voxrox.mailbackend.feature.mail.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Gatherers;

import jakarta.mail.*;

import org.eclipse.angus.mail.iap.BadCommandException;
import org.eclipse.angus.mail.iap.CommandFailedException;
import org.eclipse.angus.mail.iap.ProtocolException;
import org.eclipse.angus.mail.iap.Response;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagRow;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagWriteRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.Throwables;

@Service
public class ImapActionService {
    private static final Logger log = LoggerFactory.getLogger(ImapActionService.class);

    /** RFC 4315, which brings {@code UID EXPUNGE}. */
    private static final String CAP_UIDPLUS = "UIDPLUS";

    /**
     * RFC 5530 response codes with which a NO says the server could not do it now,
     * not that it will not: a subsystem is down, the server hit a bug of its own,
     * or someone else holds what the command needs. {@code LIMIT} is not among
     * them: the same command meets the same limit next time.
     */
    private static final Set<String> TRANSIENT_NO_CODES = Set.of("UNAVAILABLE", "SERVERBUG", "INUSE");

    private final ImapFolderExecutor folderExecutor;
    private final ImapConnectionManager connectionManager;
    private final MailMetrics metrics;
    private final FolderListCache folderListCache;
    private final PendingFlagWriteRepository pendingFlagWrites;
    private final SyncStateService syncStateService;
    private final MailClientProperties mailProps;

    public ImapActionService(ImapFolderExecutor folderExecutor, ImapConnectionManager connectionManager,
            MailMetrics metrics, FolderListCache folderListCache, PendingFlagWriteRepository pendingFlagWrites,
            SyncStateService syncStateService, MailClientProperties mailProps) {
        this.folderExecutor = folderExecutor;
        this.connectionManager = connectionManager;
        this.metrics = metrics;
        this.folderListCache = folderListCache;
        this.pendingFlagWrites = pendingFlagWrites;
        this.syncStateService = syncStateService;
        this.mailProps = mailProps;
    }

    /**
     * Asynchronously moves a message between folders on the server.
     * <p>
     * Three strategies in order of preference:
     * <ol>
     * <li><b>RFC 6851 IMAP MOVE</b> — atomic server-side move via
     * {@link IMAPFolder#moveMessages(Message[], Folder)}. Requires the server
     * CAPABILITY {@code MOVE}; failure surfaces as {@link MessagingException} with
     * {@code "MOVE not supported"} → fallback below.</li>
     * <li><b>COPY fallback</b> — when MOVE is not available, COPY + STORE
     * {@code \Deleted} + {@link #expungeOnly}, which removes only this message
     * where the server advertises UIDPLUS and every message marked {@code \Deleted}
     * in the folder where it does not.</li>
     * </ol>
     */
    @Async("userMailExecutor")
    public void moveOnServerAsync(Long accountId, String sourceFolder, String targetFolder, long uid,
            @Nullable PendingFlagRow waitingFlags) {
        try {
            folderExecutor.executeReadWrite(accountId, Lane.BACKGROUND, sourceFolder, (src, uidFolderSrc) -> {
                Folder dest = null;
                try {
                    log.info("{} Moving UID {} from {} to {}", LogCategory.IMAP, uid, sourceFolder, targetFolder);

                    /*
                     * src.getStore() rather than a lookup by account: the destination must be
                     * opened on the very connection whose lock this action holds. An account has
                     * one Store per lane now, so anything that resolves a Store by id could hand
                     * back the other lane's.
                     */
                    dest = connectionManager.openFolder(src.getStore(), targetFolder, Folder.READ_WRITE);

                    Message msg = uidFolderSrc.getMessageByUID(uid);
                    if (msg == null) {
                        log.warn("{} moveOnServerAsync: UID {} not found in folder {}, move skipped.", LogCategory.IMAP,
                                uid, sourceFolder);
                        metrics.recordMove(MailMetrics.OUTCOME_FAILURE);
                        return null;
                    }

                    storeWaitingFlags(accountId, uidFolderSrc, msg, waitingFlags, sourceFolder);
                    performMove(src, dest, msg, sourceFolder, targetFolder, uid);
                    metrics.recordMove(MailMetrics.OUTCOME_SUCCESS);
                    // The server-side counts of both folders just changed — drop the
                    // cached folder list so the next sidebar refresh re-reads them.
                    folderListCache.invalidate(accountId);
                } catch (MessagingException e) {
                    log.error("{} Error moving UID {}: {}", LogCategory.IMAP, uid, e.getMessage());
                    AuditLog.failure("imap_move", "account=" + accountId,
                            "uid=" + uid + " " + e.getClass().getSimpleName());
                    metrics.recordMove(MailMetrics.OUTCOME_FAILURE);
                } finally {
                    if (dest != null && dest.isOpen()) {
                        try {
                            // close(false), not the AutoCloseable close() — that one is
                            // close(true) and would expunge. See ImapFolderExecutor.
                            dest.close(false);
                        } catch (MessagingException e) {
                            log.debug("{} Closing the move destination folder failed: {}", LogCategory.IMAP,
                                    e.getMessage());
                        }
                    }
                }
                return null;
            });
        } catch (Exception e) {
            log.error("{} Async move of UID {} from {} to {} failed: {}", LogCategory.IMAP, uid, sourceFolder,
                    targetFolder, e.getMessage(), e);
            AuditLog.failure("imap_move", "account=" + accountId, "uid=" + uid + " " + e.getClass().getSimpleName());
            metrics.recordMove(MailMetrics.OUTCOME_FAILURE);
        }
    }

    /**
     * The flags the user changed on a message the server had not stored when the
     * user moved it (#1063), stored before the move so that they travel with it.
     * The move deleted the local row, and the mark with it, so the write that was
     * waiting for the lane finds nothing; this is the only write they get.
     * <p>
     * A refusal of any kind does not stop the move: the flags are worth less than
     * the move, and with the row gone there is nothing to keep a mark on. A UID of
     * another UIDVALIDITY names another message now, so nothing is stored then. A
     * connection that goes away fails the move as it always has.
     */
    private void storeWaitingFlags(Long accountId, UIDFolder uidFolder, Message msg,
            @Nullable PendingFlagRow waitingFlags, String folderName) throws MessagingException {
        if (waitingFlags == null || waitingFlags.uidValidity() != uidFolder.getUIDValidity()) {
            return;
        }
        for (MessageFlag flag : MessageFlag.values()) {
            if (!waitingFlags.isPending(flag)) {
                continue;
            }
            try {
                msg.setFlag(toJavaMailFlag(flag), waitingFlags.value(flag));
                log.debug("{} Flag {}={} stored for UID {} in folder {} before its move.", LogCategory.IMAP, flag,
                        waitingFlags.value(flag), waitingFlags.uid(), folderName);
            } catch (MessagingException e) {
                if (!isServerAnswer(e)) {
                    throw e;
                }
                log.warn("{} The server refused flag {} for UID {} in folder {} before its move: {}", LogCategory.IMAP,
                        flag, waitingFlags.uid(), folderName, e.getMessage());
                AuditLog.failure("imap_flag_update", "account=" + accountId,
                        "folder=" + folderName + " refused " + flag);
            }
        }
    }

    private void performMove(Folder src, Folder dest, Message msg, String sourceFolder, String targetFolder, long uid)
            throws MessagingException {
        Message[] msgs = new Message[]{msg};

        // 1) Attempt atomic RFC 6851 MOVE
        if (src instanceof IMAPFolder imapSrc) {
            try {
                imapSrc.moveMessages(msgs, dest);
                log.info("{} Move of UID {} from {} to {} completed via IMAP MOVE.", LogCategory.IMAP, uid,
                        sourceFolder, targetFolder);
                return;
            } catch (MessagingException e) {
                // Substring heuristic: JavaMail exposes no structured IMAP code, so we detect
                // "MOVE not supported" from the (nullable, provider-dependent) message. Any
                // other error is a real failure and must propagate.
                String m = e.getMessage();
                if (m == null || !m.toUpperCase(Locale.ROOT).contains("MOVE")) {
                    throw e; // different IMAP error — propagate
                }
                log.debug("{} Server does not support MOVE ({}), falling back to COPY+EXPUNGE.", LogCategory.IMAP, m);
            }
        }

        // 2) Fallback: COPY + STORE \Deleted + (UID) EXPUNGE
        src.copyMessages(msgs, dest);
        msg.setFlag(Flags.Flag.DELETED, true);
        String expunge = expungeOnly(src, msg) ? "UID EXPUNGE" : "EXPUNGE";
        log.info("{} Move of UID {} from {} to {} completed (COPY + {}).", LogCategory.IMAP, uid, sourceFolder,
                targetFolder, expunge);
    }

    /**
     * Expunges {@code msg}, which the caller has just marked {@code \Deleted}, and
     * where the server allows it nothing else.
     *
     * <p>
     * The folder may hold other messages marked {@code \Deleted}: another client in
     * "mark as deleted" mode leaves them there for its user to purge or restore,
     * and RFC 3501 gives the expunge to whoever asks for it. A plain
     * {@code EXPUNGE} would remove them all (#1067). RFC 4315 {@code UID EXPUNGE}
     * names the message, so it is used wherever the folder's connection advertises
     * UIDPLUS. A server without UIDPLUS offers no way to remove one message, and
     * the plain {@code EXPUNGE} sent there removes the others with it. That is what
     * this client cannot avoid there, not what it chose.
     *
     * <p>
     * The capability is read off the folder's own connection, through
     * {@link IMAPFolder#doCommand}, and that sends nothing: Angus keeps the
     * capabilities a connection was given. Asking the {@link jakarta.mail.Store}
     * instead could take a second connection from the pool while this folder holds
     * the first. Angus would also refuse {@code UID EXPUNGE} by itself without
     * UIDPLUS, but only as a message string to match ("UID EXPUNGE not supported").
     *
     * @return {@code true} when only {@code msg} was expunged
     *         ({@code UID EXPUNGE}), {@code false} when the whole folder's
     *         {@code \Deleted} messages were
     */
    private static boolean expungeOnly(Folder folder, Message msg) throws MessagingException {
        if (folder instanceof IMAPFolder imapFolder
                && Boolean.TRUE.equals(imapFolder.doCommand(protocol -> protocol.hasCapability(CAP_UIDPLUS)))) {
            imapFolder.expunge(new Message[]{msg});
            return true;
        }
        folder.expunge();
        return false;
    }

    /**
     * Synchronously hard-deletes a message from the server — sets {@code \Deleted}
     * and immediately expunges it, by UID where the server allows
     * ({@link #expungeOnly}). Used for the previous draft revision during
     * {@code POST /drafts?replaces=...} and for the sent draft in
     * {@link SmtpMessageService#sendDraftAsync}, where we do not want the trash
     * folder cluttered with working versions.
     * <p>
     * The operation is <b>idempotent</b>: its postcondition is "the message is
     * absent from {@code folderName}". When the UID is already gone the goal is
     * already met, so this is a no-op success — logged at DEBUG, not WARN. A draft
     * can legitimately be removed by a concurrent cleanup path before this runs:
     * the send handler issues a best-effort hard delete of the draft
     * ({@code SmtpMessageService.sendDraft}, post-send bookkeeping) that races the
     * autosave {@code replaces} hard-delete of the same revision
     * ({@code DraftPersistenceService.saveDraftAsync}), and on an
     * eventually-consistent async pipeline either may win. Idempotency keeps that
     * race correct instead of trying to serialise the two paths.
     *
     * @return {@code true} when the postcondition holds (expunged now or already
     *         absent), {@code false} when the IMAP operation failed
     */
    public boolean hardDelete(Long accountId, String folderName, long uid) {
        Boolean expunged = folderExecutor.executeReadWrite(accountId, Lane.BACKGROUND, folderName,
                (folder, uidFolder) -> {
                    try {
                        Message msg = uidFolder.getMessageByUID(uid);
                        if (msg == null) {
                            // Already gone — a concurrent cleanup path expunged or moved it first.
                            // The desired end state already holds, so this is a no-op, not an anomaly.
                            log.debug("{} hardDelete: UID {} already absent from folder {}, nothing to do.",
                                    LogCategory.IMAP, uid, folderName);
                            return true;
                        }
                        msg.setFlag(Flags.Flag.DELETED, true);
                        String expunge = expungeOnly(folder, msg) ? "UID EXPUNGE" : "EXPUNGE";
                        log.info("{} Hard delete of UID {} from folder {} completed ({}).", LogCategory.IMAP, uid,
                                folderName, expunge);
                        return true;
                    } catch (MessagingException e) {
                        log.error("{} Error during hard delete of UID {} from folder {}: {}", LogCategory.IMAP, uid,
                                folderName, e.getMessage());
                        return false;
                    }
                });
        return Boolean.TRUE.equals(expunged);
    }

    /**
     * Asynchronously and permanently deletes a message from the server — the
     * user-initiated variant of {@link #hardDelete} for a delete issued in the
     * trash folder. A trash→trash "move" would be a server-side no-op and the next
     * sync would resurrect the locally deleted row, so delete-in-trash purges
     * instead. Mirrors {@link #moveOnServerAsync} in error handling: audit + metric
     * on failure, folder-list cache invalidation on success.
     */
    @Async("userMailExecutor")
    public void hardDeleteAsync(Long accountId, String folderName, long uid) {
        try {
            if (hardDelete(accountId, folderName, uid)) {
                metrics.recordPurge(MailMetrics.OUTCOME_SUCCESS);
                // The server-side trash count just changed — drop the cached
                // folder list so the next sidebar refresh re-reads it.
                folderListCache.invalidate(accountId);
            } else {
                AuditLog.failure("imap_purge", "account=" + accountId, "folder=" + folderName + " uid=" + uid);
                metrics.recordPurge(MailMetrics.OUTCOME_FAILURE);
            }
        } catch (Exception e) {
            log.error("{} Async hard delete of UID {} from folder {} failed: {}", LogCategory.IMAP, uid, folderName,
                    e.getMessage(), e);
            AuditLog.failure("imap_purge", "account=" + accountId,
                    "folder=" + folderName + " uid=" + uid + " " + e.getClass().getSimpleName());
            metrics.recordPurge(MailMetrics.OUTCOME_FAILURE);
        }
    }

    /**
     * Writes to the server the flags of one message that the user changed: the
     * dispatch of {@link MailFacade#updateMessageFlag}, which has already marked
     * them on the row as waiting for the server (#1063).
     * <p>
     * What it writes is the row's value at the time it holds the account's lane,
     * not the value of the click that dispatched it. Writes wait for the lane on
     * threads of their own and take it in any order, so a click's value can be
     * older than one already stored, while the row's is always the newest. A write
     * that finds nothing waiting, because an earlier one already carried this
     * change, writes nothing.
     * <p>
     * A failure leaves the mark, and the folder's next sync writes it again
     * ({@link #replayPendingFlags}). A change ends without being stored only on the
     * server's own answer: it refuses the STORE for good, opens the folder
     * read-only, no longer has the message, or has renumbered the folder
     * (UIDVALIDITY). A NO that says the refusal passes is not one
     * ({@link #isFinalRefusal}).
     */
    @Async("userMailExecutor")
    public void writePendingFlagsAsync(Long accountId, String folderName, long uid) {
        try {
            if (pendingFlagWrites.findPendingOfUid(accountId, folderName, uid).isEmpty()) {
                return;
            }
            writePendingFlags(accountId, folderName,
                    () -> pendingFlagWrites.findPendingOfUid(accountId, folderName, uid));
        } catch (Exception e) {
            log.warn("{} Flag write for UID {} in folder {} failed; the folder's next sync writes it again: {}",
                    LogCategory.IMAP, uid, folderName, e.getMessage(), e);
            AuditLog.failure("imap_flag_update", "account=" + accountId,
                    "folder=" + folderName + " uid=" + uid + " " + e.getClass().getSimpleName());
        }
    }

    /**
     * Writes every flag of the folder that the server has not stored yet: changes
     * whose own write failed, or never ran because the app stopped first. The sync
     * cycle calls this before it opens the folder, so the reconciliation after it
     * reads flags the server now holds, and a scheduled pass calls it for the
     * folders it does not cycle
     * ({@code MailSyncService.replayPendingFlagsElsewhere}). Opens nothing when no
     * flag waits, which is every cycle but the one after a failure.
     * <p>
     * Never throws. A failure keeps the marks for the next cycle, and the
     * reconciliation leaves a marked flag alone in the meantime
     * ({@code MessageRepository.updateFlagsIfChanged}).
     */
    public void replayPendingFlags(Long accountId, String folderName) {
        try {
            long waiting = pendingFlagWrites.countPending(accountId, folderName);
            if (waiting == 0) {
                return;
            }
            log.info("{} {} message(s) in folder {} hold flags the server has not stored yet; writing them.",
                    LogCategory.IMAP, waiting, folderName);
            writePendingFlags(accountId, folderName, () -> pendingFlagWrites.findPending(accountId, folderName));
        } catch (Exception e) {
            /*
             * No stack trace: while the server cannot be reached this runs on every pass,
             * for every folder with a mark, and the connection's own failure is logged
             * where it happens (ImapConnectionManager, ImapFolderExecutor).
             */
            log.warn("{} Writing the waiting flags of folder {} failed; the next sync writes them again: {}",
                    LogCategory.IMAP, folderName, e.getMessage());
            AuditLog.failure("imap_flag_replay", "account=" + accountId,
                    "folder=" + folderName + " " + e.getClass().getSimpleName());
        }
    }

    /** The account's folders that hold a flag the server has not stored yet. */
    public List<String> foldersWithPendingFlags(Long accountId) {
        return pendingFlagWrites.findFoldersWithPending(accountId);
    }

    /**
     * Stores the waiting flags {@code waiting} reads and settles their marks, all
     * while it holds the lane ({@link #settle}). {@code waiting} is read inside the
     * lane, so the values stored are the newest.
     */
    private void writePendingFlags(Long accountId, String folderName, Supplier<List<PendingFlagRow>> waiting) {
        FlagWriteResult result;
        try {
            result = folderExecutor.executeReadWrite(accountId, Lane.BACKGROUND, folderName, (folder, uidFolder) -> {
                FlagWriteResult stored = storeFlags(accountId, folder, uidFolder, waiting.get(), folderName);
                settle(accountId, folderName, stored);
                return stored;
            });
        } catch (RuntimeException e) {
            if (Throwables.causalChain(e).stream().noneMatch(ReadOnlyFolderException.class::isInstance)) {
                throw e;
            }
            /*
             * The server opens the folder for reading only, so no flag marked in it can
             * ever be stored. Retrying would open it again on every cycle and fail the same
             * way; the server's flags are the only ones there are, and the folder's next
             * cycle compares them all (SyncStateService.forgetModseqBaseline).
             */
            List<Long> uids = waiting.get().stream().map(PendingFlagRow::uid).toList();
            log.warn("{} Folder {} is read-only on the server; dropping the flag changes of {} message(s).",
                    LogCategory.IMAP, folderName, uids.size());
            AuditLog.failure("imap_flag_update", "account=" + accountId, "folder=" + folderName + " read_only");
            inBatches(uids, batch -> pendingFlagWrites.deleteForUids(accountId, folderName, batch));
            syncStateService.forgetModseqBaseline(accountId, folderName);
            return;
        }
        if (result != null && result.storedSeen()) {
            // The server-side unread count changed — invalidate so the next
            // sidebar refresh does not serve a stale badge for the TTL window.
            folderListCache.invalidate(accountId);
        }
    }

    /**
     * Clears the mark of every flag the STOREs settled, each only while the message
     * still holds the value that was stored, deletes the marks of messages the
     * server no longer has, and then a row left with nothing waiting.
     * <p>
     * Before the lane is released, not after. A sync that waits for the lane would
     * otherwise reconcile while a mark the server has just settled is still set: it
     * would leave the flag alone, skipping whatever another client wrote over it in
     * the meantime, and advance its MODSEQ past that change, which a CONDSTORE or
     * QRESYNC server then never reports again.
     * <p>
     * A refused flag keeps the user's value on the row while the server keeps its
     * own, and the message did not change on the server, so the folder's MODSEQ
     * baseline goes: its next cycle compares every flag and brings the server's.
     */
    private void settle(Long accountId, String folderName, FlagWriteResult result) {
        for (FlagGroup group : result.settled()) {
            switch (group.flag()) {
                case SEEN -> pendingFlagWrites.clearSeen(accountId, folderName, group.uids(), group.value());
                case FLAGGED -> pendingFlagWrites.clearFlagged(accountId, folderName, group.uids(), group.value());
                case ANSWERED -> pendingFlagWrites.clearAnswered(accountId, folderName, group.uids(), group.value());
            }
        }
        inBatches(result.gone(), batch -> pendingFlagWrites.deleteForUids(accountId, folderName, batch));
        if (!result.settled().isEmpty()) {
            pendingFlagWrites.deleteSettled();
        }
        if (result.refused()) {
            syncStateService.forgetModseqBaseline(accountId, folderName);
        }
    }

    /**
     * The STOREs, inside the lane: one per flag, value and batch of messages, so a
     * folder full of waiting changes costs a handful of commands, not one per
     * message. The UIDs are looked up in batches of the same size.
     * <p>
     * A STORE the server refuses for good is settled: the server has decided, and
     * its flags win ({@link #settle}). Every other failure propagates and keeps
     * every mark for the next attempt: a connection that went away, a NO that says
     * the refusal passes, or a message expunged under the STORE, which the next
     * attempt then finds gone. Storing a flag again is harmless, so the groups
     * stored before the failure are simply stored again then.
     */
    private FlagWriteResult storeFlags(Long accountId, Folder folder, UIDFolder uidFolder, List<PendingFlagRow> rows,
            String folderName) throws MessagingException {
        if (rows.isEmpty()) {
            return FlagWriteResult.NOTHING;
        }
        /*
         * A UID fetched under another UIDVALIDITY names another message now, or none
         * (RFC 3501 §2.3.1.1): storing its flag would mark a message the user never
         * touched. The sync's own UIDVALIDITY check drops those rows next.
         */
        long uidValidity = uidFolder.getUIDValidity();
        int batchSize = mailProps.sync().batchSize();
        List<Long> gone = new ArrayList<>();
        rows.stream().filter(row -> row.uidValidity() != uidValidity).map(PendingFlagRow::uid).forEach(gone::add);
        List<Long> current = rows.stream().filter(row -> row.uidValidity() == uidValidity).map(PendingFlagRow::uid)
                .toList();
        Map<Long, Message> onServer = new HashMap<>();
        for (List<Long> batch : current.stream().gather(Gatherers.windowFixed(batchSize)).toList()) {
            long[] uids = batch.stream().mapToLong(Long::longValue).toArray();
            // Same length and order as the UIDs asked for, null where the server has none.
            Message[] found = uidFolder.getMessagesByUID(uids);
            for (int i = 0; i < uids.length; i++) {
                Message message = i < found.length ? found[i] : null;
                if (message == null) {
                    gone.add(uids[i]);
                } else {
                    onServer.put(uids[i], message);
                }
            }
        }

        List<FlagGroup> settled = new ArrayList<>();
        boolean storedSeen = false;
        boolean refused = false;
        for (MessageFlag flag : MessageFlag.values()) {
            for (boolean value : new boolean[]{true, false}) {
                List<Long> group = rows.stream().filter(
                        row -> onServer.containsKey(row.uid()) && row.isPending(flag) && row.value(flag) == value)
                        .map(PendingFlagRow::uid).toList();
                for (List<Long> batch : group.stream().gather(Gatherers.windowFixed(batchSize)).toList()) {
                    Message[] messages = batch.stream().map(onServer::get).toArray(Message[]::new);
                    try {
                        folder.setFlags(messages, new Flags(toJavaMailFlag(flag)), value);
                        storedSeen |= flag == MessageFlag.SEEN;
                        log.debug("{} Flag {}={} stored for {} message(s) in folder {}.", LogCategory.IMAP, flag, value,
                                batch.size(), folderName);
                    } catch (MessagingException e) {
                        if (!isFinalRefusal(e)) {
                            throw e;
                        }
                        log.warn("{} The server refused flag {}={} for {} message(s) in folder {}: {}",
                                LogCategory.IMAP, flag, value, batch.size(), folderName, e.getMessage());
                        AuditLog.failure("imap_flag_update", "account=" + accountId,
                                "folder=" + folderName + " refused " + flag);
                        refused = true;
                    }
                    settled.add(new FlagGroup(flag, value, batch));
                }
            }
        }
        if (!gone.isEmpty()) {
            log.debug("{} {} message(s) with waiting flags are no longer in folder {} on the server.", LogCategory.IMAP,
                    gone.size(), folderName);
        }
        return new FlagWriteResult(settled, gone, storedSeen, refused);
    }

    /**
     * The server's own answer to the command: NO or BAD. A connection that went
     * away arrives as a {@code FolderClosedException} or
     * {@code StoreClosedException} instead, without either in its chain.
     */
    private static boolean isServerAnswer(MessagingException e) {
        return Throwables.causalChain(e).stream()
                .anyMatch(cause -> cause instanceof CommandFailedException || cause instanceof BadCommandException);
    }

    /**
     * A NO or BAD the server will give again: everything {@link #isServerAnswer}
     * accepts except a NO carrying one of {@link #TRANSIENT_NO_CODES}, which keeps
     * the mark like a connection that went away.
     */
    private static boolean isFinalRefusal(MessagingException e) {
        for (Throwable cause : Throwables.causalChain(e)) {
            if (cause instanceof BadCommandException) {
                return true;
            }
            if (cause instanceof CommandFailedException failed) {
                String code = responseCode(failed);
                return code == null || !TRANSIENT_NO_CODES.contains(code);
            }
        }
        return false;
    }

    /**
     * The response code a tagged NO carries, {@code UNAVAILABLE} out of
     * {@code A7 NO [UNAVAILABLE] Temporary failure}, or {@code null} when it has
     * none. Angus keeps the line on the exception; only the code is read, never the
     * text, which is the server's and in its language.
     */
    private static @Nullable String responseCode(ProtocolException e) {
        Response response = e.getResponse();
        String rest = response == null ? null : response.getRest();
        if (rest == null || !rest.startsWith("[")) {
            return null;
        }
        int end = rest.indexOf(']');
        if (end < 0) {
            return null;
        }
        String code = rest.substring(1, end);
        int space = code.indexOf(' ');
        return (space < 0 ? code : code.substring(0, space)).toUpperCase(Locale.ROOT);
    }

    private void inBatches(List<Long> uids, Consumer<List<Long>> action) {
        uids.stream().gather(Gatherers.windowFixed(mailProps.sync().batchSize())).forEach(action);
    }

    /** One flag, set to one value, on a batch of messages: one STORE. */
    private record FlagGroup(MessageFlag flag, boolean value, List<Long> uids) {
    }

    /**
     * What the STOREs settled: groups the server stored or refused, messages it no
     * longer has, whether the unread count moved, and whether any group was
     * refused.
     */
    private record FlagWriteResult(List<FlagGroup> settled, List<Long> gone, boolean storedSeen, boolean refused) {
        private static final FlagWriteResult NOTHING = new FlagWriteResult(List.of(), List.of(), false, false);
    }

    private static Flags.Flag toJavaMailFlag(MessageFlag flag) {
        return switch (flag) {
            case SEEN -> Flags.Flag.SEEN;
            case FLAGGED -> Flags.Flag.FLAGGED;
            case ANSWERED -> Flags.Flag.ANSWERED;
        };
    }
}
