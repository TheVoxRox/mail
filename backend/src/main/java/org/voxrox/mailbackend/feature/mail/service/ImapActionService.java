package org.voxrox.mailbackend.feature.mail.service;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;

import jakarta.mail.*;
import jakarta.mail.search.HeaderTerm;

import org.eclipse.angus.mail.iap.BadCommandException;
import org.eclipse.angus.mail.iap.CommandFailedException;
import org.eclipse.angus.mail.iap.ProtocolException;
import org.eclipse.angus.mail.iap.Response;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.protocol.Status;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.dto.FolderEmptyPreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagRow;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagWriteRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.Throwables;

@Service
public class ImapActionService {
    private static final Logger log = LoggerFactory.getLogger(ImapActionService.class);

    /** RFC 6851, which brings {@code MOVE}. */
    private static final String CAP_MOVE = "MOVE";

    /** RFC 4315, which brings {@code UID EXPUNGE}. */
    private static final String CAP_UIDPLUS = "UIDPLUS";

    /**
     * RFC 5530 response codes with which a NO says the server could not do it now,
     * not that it will not: a subsystem is down, the server hit a bug of its own,
     * or someone else holds what the command needs. {@code LIMIT} is not among
     * them: the same command meets the same limit next time.
     */
    private static final Set<String> TRANSIENT_NO_CODES = Set.of("UNAVAILABLE", "SERVERBUG", "INUSE");

    /** What the preview of emptying a folder asks the server's STATUS for. */
    private static final String[] EMPTY_PREVIEW_ITEMS = {"MESSAGES", "UIDNEXT", "UIDVALIDITY"};

    /**
     * Messages one selection of a folder being emptied removes at most, whatever
     * the expunge budget would allow ({@link #emptyChunkSize}). The open-folder
     * budget charges each of them twice besides its expunge, for the FETCH that
     * reads its UID and the one the STORE of {@code \Deleted} answers with, an
     * estimated 1.5 KB together ({@code BoundedImapProtocol.keptBytes}). So this
     * keeps a selection near 8 MB, an eighth of the default budget.
     */
    static final int MAX_EMPTY_CHUNK = 5_000;

    private final ImapFolderExecutor folderExecutor;
    private final ImapConnectionManager connectionManager;
    private final MailMetrics metrics;
    private final FolderListCache folderListCache;
    private final PendingFlagWriteRepository pendingFlagWrites;
    private final PendingServerMoveRepository pendingMoves;
    private final SyncStateService syncStateService;
    private final MessageService messageService;
    private final MailClientProperties mailProps;
    private final FolderEmptyingGuard emptyingGuard;
    private final RefusedMoves refusedMoves;

    public ImapActionService(ImapFolderExecutor folderExecutor, ImapConnectionManager connectionManager,
            MailMetrics metrics, FolderListCache folderListCache, PendingFlagWriteRepository pendingFlagWrites,
            PendingServerMoveRepository pendingMoves, SyncStateService syncStateService, MessageService messageService,
            MailClientProperties mailProps, FolderEmptyingGuard emptyingGuard, RefusedMoves refusedMoves) {
        this.folderExecutor = folderExecutor;
        this.connectionManager = connectionManager;
        this.metrics = metrics;
        this.folderListCache = folderListCache;
        this.pendingFlagWrites = pendingFlagWrites;
        this.pendingMoves = pendingMoves;
        this.syncStateService = syncStateService;
        this.messageService = messageService;
        this.mailProps = mailProps;
        this.emptyingGuard = emptyingGuard;
        this.refusedMoves = refusedMoves;
    }

    /**
     * Carries out on the server a move the user made: the dispatch of
     * {@link MailFacade#moveToFolder} and {@link MailFacade#moveToTrash}, which
     * have already deleted the local row and recorded the move as waiting for the
     * server (#1063). Where the message goes, and the flags it takes along, are the
     * record's, read while this holds the account's lane. A move that finds no
     * record waiting, because a replay already carried it out, does nothing.
     * <p>
     * A failure leaves the record, and the folder's next sync moves the message
     * again ({@link #replayPendingMoves}); no download brings it back here
     * meanwhile. A move ends without happening only on the server's own answer; see
     * {@link #carryOut}.
     */
    @Async("userMailExecutor")
    public void moveOnServerAsync(Long accountId, String sourceFolder, long uid) {
        try {
            carryOutOne(accountId, sourceFolder, uid);
        } catch (Exception e) {
            log.warn("{} Move of UID {} out of folder {} failed; the folder's next sync carries it out again: {}",
                    LogCategory.IMAP, uid, sourceFolder, e.getMessage(), e);
            AuditLog.failure("imap_move", "account=" + accountId, "uid=" + uid + " " + e.getClass().getSimpleName());
            metrics.recordMove(MailMetrics.OUTCOME_FAILURE);
        }
    }

    /**
     * Moves and deletes out of the folder that the server has not carried out yet:
     * ones whose own write failed, or never ran because the app stopped first. The
     * sync cycle calls this before it opens the folder, so a message that waits is
     * gone from the server before the cycle looks for messages missing here. Opens
     * nothing when none waits, which is every cycle but the one after a failure.
     * <p>
     * Never throws. A failure keeps the records for the next cycle, and the
     * download guard keeps their messages out of the mirror in the meantime
     * ({@code MessageDownloader}).
     */
    public void replayPendingMoves(Long accountId, String folderName) {
        try {
            long waiting = pendingMoves.countWaiting(accountId, folderName);
            if (waiting == 0) {
                return;
            }
            log.info("{} {} message(s) moved or deleted out of folder {} wait for the server; carrying it out.",
                    LogCategory.IMAP, waiting, folderName);
            carryOut(accountId, folderName, () -> pendingMoves.findWaiting(accountId, folderName));
        } catch (Exception e) {
            /*
             * No stack trace, as for the flag replay: while the server cannot be reached
             * this runs on every pass, for every folder with a record, and the connection's
             * own failure is logged where it happens (ImapConnectionManager,
             * ImapFolderExecutor).
             */
            log.warn("{} Carrying out the waiting moves of folder {} failed; the next sync tries again: {}",
                    LogCategory.IMAP, folderName, e.getMessage());
            AuditLog.failure("imap_move_replay", "account=" + accountId,
                    "folder=" + folderName + " " + e.getClass().getSimpleName());
        }
    }

    /**
     * {@link #replayPendingMoves} for every folder of the account with a move
     * waiting. The account's pass syncs only the folders with a role, so a move out
     * of one of the user's own folders would otherwise wait until the user opened
     * that folder again (decided 2026-12-01). Never throws.
     */
    public void replayAllPendingMoves(Long accountId) {
        List<String> folders;
        try {
            folders = pendingMoves.findFoldersWithWaiting(accountId);
        } catch (RuntimeException e) {
            log.warn("{} Could not read the waiting moves of account {}; the next pass tries again: {}",
                    LogCategory.IMAP, accountId, e.getMessage());
            return;
        }
        folders.forEach(folderName -> replayPendingMoves(accountId, folderName));
    }

    /**
     * The dispatch of one user action: nothing to do when no record waits for it.
     */
    private void carryOutOne(Long accountId, String folderName, long uid) {
        if (pendingMoves.findWaitingOfUid(accountId, folderName, uid).isEmpty()) {
            return;
        }
        carryOut(accountId, folderName, () -> pendingMoves.findWaitingOfUid(accountId, folderName, uid));
    }

    /**
     * Carries out the waiting moves {@code waiting} reads, on the folder opened
     * read-write. {@code waiting} is read inside the lane, so a record another
     * write already settled is not carried out twice.
     * <p>
     * A record ends only on the server's own answer. It is settled when the server
     * has carried it out or no longer has the UID in the folder, which is what the
     * user asked for whoever did it, and also what a retry finds after a MOVE whose
     * answer was lost. It is dropped unsent when the folder's UIDVALIDITY moved, as
     * the UID then names another message or none (RFC 3501 §2.3.1.1), or when the
     * folder no longer exists. It is refused when the server answers a NO or BAD it
     * will give again ({@link #isFinalRefusal}), the target does not exist, or the
     * folder opens read-only: the move cannot happen, and the folder's next sync
     * downloads the message back. Every other failure propagates and keeps the
     * records it has not reached, a NO that says the refusal passes among them.
     */
    private void carryOut(Long accountId, String folderName, Supplier<List<PendingServerMoveEntity>> waiting) {
        AtomicBoolean opened = new AtomicBoolean();
        boolean countsChanged;
        try {
            countsChanged = Boolean.TRUE.equals(
                    folderExecutor.executeReadWrite(accountId, Lane.BACKGROUND, folderName, (folder, uidFolder) -> {
                        opened.set(true);
                        return carryOutInFolder(accountId, folder, uidFolder, waiting.get(), folderName);
                    }));
        } catch (RuntimeException e) {
            if (opened.get()) {
                throw e;
            }
            if (e instanceof ResourceNotFoundException) {
                // The folder is gone from the server, and every message with it.
                List<PendingServerMoveEntity> gone = waiting.get();
                log.warn("{} Folder {} no longer exists on the server; dropping {} waiting move(s) out of it.",
                        LogCategory.IMAP, folderName, gone.size());
                gone.forEach(move -> pendingMoves.settle(move.getId()));
                return;
            }
            if (Throwables.causalChain(e).stream().anyMatch(ReadOnlyFolderException.class::isInstance)) {
                // Nothing can leave a folder the server opens for reading only.
                List<PendingServerMoveEntity> refused = waiting.get();
                log.warn("{} Folder {} is read-only on the server; {} waiting move(s) out of it cannot happen.",
                        LogCategory.IMAP, folderName, refused.size());
                refused.forEach(move -> refuse(accountId, move, "read_only"));
                return;
            }
            throw e;
        }
        if (countsChanged) {
            // The server-side counts of the folders just changed — drop the cached
            // folder list so the next sidebar refresh re-reads them.
            folderListCache.invalidate(accountId);
        }
    }

    /** The commands, inside the lane, one message at a time. */
    private boolean carryOutInFolder(Long accountId, Folder src, UIDFolder uidSrc, List<PendingServerMoveEntity> moves,
            String folderName) throws MessagingException {
        if (moves.isEmpty()) {
            return false;
        }
        long uidValidity = uidSrc.getUIDValidity();
        boolean countsChanged = false;
        for (PendingServerMoveEntity move : moves) {
            long uid = move.getUid();
            if (move.getUidValidity() != uidValidity) {
                log.warn("{} Folder {} has a new UIDVALIDITY; the waiting move of UID {} names another message now "
                        + "and is not carried out.", LogCategory.IMAP, folderName, uid);
                AuditLog.failure(auditAction(move), "account=" + accountId,
                        "folder=" + folderName + " uid=" + uid + " uid_validity");
                recordOutcome(move, MailMetrics.OUTCOME_FAILURE);
                pendingMoves.settle(move.getId());
                continue;
            }
            Message msg = uidSrc.getMessageByUID(uid);
            if (msg == null) {
                log.debug("{} UID {} is no longer in folder {}; its move is done.", LogCategory.IMAP, uid, folderName);
                pendingMoves.settle(move.getId());
                continue;
            }
            try {
                String target = move.getTargetFolder();
                if (target == null) {
                    purge(src, msg, folderName, uid);
                } else {
                    storeWaitingFlags(accountId, msg, move);
                    moveTo(src, msg, move, target);
                }
            } catch (MessagingException e) {
                if (!isFinalRefusal(e) && !isMissingOrReadOnlyFolder(e)) {
                    throw e;
                }
                log.warn("{} The server refused the move of UID {} out of folder {}: {}", LogCategory.IMAP, uid,
                        folderName, e.getMessage());
                refuse(accountId, move, e.getClass().getSimpleName());
                continue;
            }
            pendingMoves.settle(move.getId());
            recordOutcome(move, MailMetrics.OUTCOME_SUCCESS);
            countsChanged = true;
        }
        return countsChanged;
    }

    /**
     * The flags the user changed on a message the server had not stored when the
     * user moved it, stored before the move so that they travel with it. The move's
     * record holds them ({@link PendingServerMoveEntity#waitingFlag}): the mark
     * went with the local row, so this is the only write they get. Every attempt at
     * the move stores them again, which is harmless. The caller has checked the
     * record's UIDVALIDITY.
     * <p>
     * A refusal the server will give again does not stop the move: the flags are
     * worth less than the move, and with the row gone there is nothing to keep a
     * mark on. A NO that says the refusal passes, or a connection that goes away,
     * fails this attempt and keeps the record, and the next attempt stores them
     * again ({@link #isFinalRefusal}).
     */
    private static void storeWaitingFlags(Long accountId, Message msg, PendingServerMoveEntity move)
            throws MessagingException {
        for (MessageFlag flag : MessageFlag.values()) {
            Boolean value = move.waitingFlag(flag);
            if (value == null) {
                continue;
            }
            try {
                msg.setFlag(toJavaMailFlag(flag), value);
                log.debug("{} Flag {}={} stored for UID {} in folder {} before its move.", LogCategory.IMAP, flag,
                        value, move.getUid(), move.getFolderName());
            } catch (MessagingException e) {
                if (!isFinalRefusal(e)) {
                    throw e;
                }
                log.warn("{} The server refused flag {} for UID {} in folder {} before its move: {}", LogCategory.IMAP,
                        flag, move.getUid(), move.getFolderName(), e.getMessage());
                AuditLog.failure("imap_flag_update", "account=" + accountId,
                        "folder=" + move.getFolderName() + " refused " + flag);
            }
        }
    }

    /**
     * The server said no: kept as refused, so the folder's next sync downloads the
     * message back (decided 2026-12-01) and an emptying leaves the message alone
     * once ({@link RefusedMoves}). Deleting the record here would leave a message
     * the server still has missing here for good when it was the newest of the
     * folder, which the hole scan never reaches.
     */
    private void refuse(Long accountId, PendingServerMoveEntity move, String reason) {
        AuditLog.failure(auditAction(move), "account=" + accountId,
                "folder=" + move.getFolderName() + " uid=" + move.getUid() + " refused " + reason);
        recordOutcome(move, MailMetrics.OUTCOME_FAILURE);
        refusedMoves.refuse(move.getId());
    }

    /**
     * Moves one message, by the server's own command where it has one.
     * <ol>
     * <li><b>RFC 6851 IMAP MOVE</b> where the server advertises {@code MOVE}. Safe
     * to send again: each message "SHOULD either be moved or unaffected" and
     * "SHOULD NOT" be left in both mailboxes, even after a NO, so a retry after a
     * lost answer finds the UID gone ({@link #carryOutInFolder}) or the MOVE not
     * done. The command names the target and does not select it, so the target is
     * not opened: opening it took a second connection, as the source holds the one
     * Angus keeps pooled, so every message moved cost a sign-in, about 39 of them
     * on Gmail in four minutes for one bulk delete
     * ({@code ImapConnectionReuseGreenMailIT}). A target that does not exist comes
     * back as the server's {@code [TRYCREATE]}, which Angus raises as a
     * {@link FolderNotFoundException}, and a read-only one as the server's NO; both
     * refuse the move, as a failed open of the target used to.</li>
     * <li><b>COPY + STORE \Deleted + {@link #expungeOnly}</b> otherwise; see
     * {@link #copyAndExpunge}.</li>
     * </ol>
     * The choice follows the capability, not the exception: Angus refuses a MOVE
     * the server does not advertise client-side, as a {@link BadCommandException},
     * which reads exactly like the server's own BAD.
     */
    private void moveTo(Folder src, Message msg, PendingServerMoveEntity move, String targetFolder)
            throws MessagingException {
        log.info("{} Moving UID {} from {} to {}", LogCategory.IMAP, move.getUid(), move.getFolderName(), targetFolder);
        if (src instanceof IMAPFolder imapSrc && hasCapability(imapSrc, CAP_MOVE)) {
            /*
             * src.getStore() rather than a lookup by account: Angus sends the MOVE on the
             * source's connection, the one whose lock this action holds, only for a target
             * of the same Store. An account has one Store per lane, so anything that
             * resolves a Store by id could hand back the other lane's. getFolder sends
             * nothing.
             */
            imapSrc.moveMessages(new Message[]{msg}, src.getStore().getFolder(targetFolder));
            log.info("{} Move of UID {} from {} to {} completed via IMAP MOVE.", LogCategory.IMAP, move.getUid(),
                    move.getFolderName(), targetFolder);
            return;
        }
        Folder dest = null;
        try {
            // The same Store, for the same reason as above. The COPY path has to open the
            // target: copyAlreadyLanded searches it and recordCopyTarget reads its UIDNEXT.
            dest = connectionManager.openFolder(src.getStore(), targetFolder, Folder.READ_WRITE);
            copyAndExpunge(src, dest, msg, move, targetFolder);
        } finally {
            if (dest != null && dest.isOpen()) {
                try {
                    // close(false), not the AutoCloseable close() — that one is
                    // close(true) and would expunge. See ImapFolderExecutor.
                    dest.close(false);
                } catch (MessagingException e) {
                    log.debug("{} Closing the move destination folder failed: {}", LogCategory.IMAP, e.getMessage());
                }
            }
        }
    }

    /**
     * The move of a server without {@code MOVE}: COPY + STORE \Deleted +
     * {@link #expungeOnly}, which removes only this message where the server
     * advertises UIDPLUS and every message marked {@code \Deleted} in the folder
     * where it does not. The one ambiguous point is a COPY whose answer was lost:
     * COPY is all or nothing (RFC 3501 §6.4.7), but the client cannot tell which.
     * So the first COPY records the target's UIDNEXT beforehand, and a retry looks
     * for the copy above it before copying again; see {@link #copyAlreadyLanded}.
     */
    private void copyAndExpunge(Folder src, Folder dest, Message msg, PendingServerMoveEntity move, String targetFolder)
            throws MessagingException {
        Message[] msgs = new Message[]{msg};
        String sourceFolder = move.getFolderName();
        long uid = move.getUid();

        if (copyAlreadyLanded(dest, msg, move)) {
            log.info("{} The copy of UID {} from {} is already in {}; not copying it again.", LogCategory.IMAP, uid,
                    sourceFolder, targetFolder);
        } else {
            recordCopyTarget(dest, move);
            src.copyMessages(msgs, dest);
        }
        msg.setFlag(Flags.Flag.DELETED, true);
        Expunge expunge = expungeOnly(src, List.of(msg));
        log.info("{} Move of UID {} from {} to {} completed (COPY + {}).", LogCategory.IMAP, uid, sourceFolder,
                targetFolder, expunge);
    }

    /**
     * Read off the folder's own connection, through {@link IMAPFolder#doCommand},
     * which sends nothing: Angus keeps the capabilities a connection was given.
     * Asking the {@link Store} instead could take a second connection from the pool
     * while this folder holds the first.
     */
    private static boolean hasCapability(IMAPFolder folder, String capability) throws MessagingException {
        return Boolean.TRUE.equals(folder.doCommand(protocol -> protocol.hasCapability(capability)));
    }

    /**
     * Whether an earlier COPY of this message reached the target although its
     * answer did not reach us. Any copy that COPY made has a UID at or above the
     * UIDNEXT recorded before it, so a message that was in the target before cannot
     * match. Within that range the copy is told by its Message-ID, read from the
     * source message, which is still there.
     * <p>
     * A message without a Message-ID cannot be told, and is copied again: a
     * possible duplicate in the target rather than a possible loss (decided
     * 2026-12-01). Nor can a target whose UIDVALIDITY moved since, as the recorded
     * UIDNEXT then means nothing.
     */
    private static boolean copyAlreadyLanded(Folder dest, Message msg, PendingServerMoveEntity move)
            throws MessagingException {
        Long uidNext = move.getCopyUidNext();
        Long uidValidity = move.getCopyUidValidity();
        if (uidNext == null || uidValidity == null || !(dest instanceof UIDFolder uidDest)
                || uidDest.getUIDValidity() != uidValidity) {
            return false;
        }
        String[] messageIds = msg.getHeader("Message-ID");
        if (messageIds == null || messageIds.length == 0 || messageIds[0].isBlank()) {
            return false;
        }
        // n:* names the folder's last message even when every UID is below n
        // (RFC 3501 §6.4.8), so the range is checked again here.
        List<Message> since = new ArrayList<>();
        for (Message candidate : uidDest.getMessagesByUID(uidNext, UIDFolder.MAXUID)) {
            if (candidate != null && uidDest.getUID(candidate) >= uidNext) {
                since.add(candidate);
            }
        }
        if (since.isEmpty()) {
            return false;
        }
        return dest.search(new HeaderTerm("Message-ID", messageIds[0].trim()),
                since.toArray(Message[]::new)).length > 0;
    }

    /**
     * Records the target's UIDVALIDITY and UIDNEXT before the COPY goes out, once:
     * a later attempt keeps the oldest UIDNEXT, which still bounds every copy made
     * since. A server that reports no UIDNEXT leaves nothing to search by.
     */
    private void recordCopyTarget(Folder dest, PendingServerMoveEntity move) throws MessagingException {
        if (!(dest instanceof UIDFolder uidDest)) {
            return;
        }
        long uidValidity = uidDest.getUIDValidity();
        Long recorded = move.getCopyUidValidity();
        if (move.getCopyUidNext() != null && recorded != null && recorded == uidValidity) {
            return;
        }
        long uidNext = uidDest.getUIDNext();
        if (uidNext > 0) {
            pendingMoves.recordCopyTarget(move.getId(), uidValidity, uidNext);
        }
    }

    /**
     * A delete inside the trash: {@code \Deleted} and an expunge of this message,
     * as {@link #hardDelete} does.
     */
    private static void purge(Folder folder, Message msg, String folderName, long uid) throws MessagingException {
        msg.setFlag(Flags.Flag.DELETED, true);
        Expunge expunge = expungeOnly(folder, List.of(msg));
        log.info("{} Hard delete of UID {} from folder {} completed ({}).", LogCategory.IMAP, uid, folderName, expunge);
    }

    /**
     * Expunges {@code msgs}, which the caller has just marked {@code \Deleted}, and
     * where the server allows it nothing else.
     *
     * <p>
     * The folder may hold other messages marked {@code \Deleted}: another client in
     * "mark as deleted" mode leaves them there for its user to purge or restore,
     * and RFC 3501 gives the expunge to whoever asks for it. A plain
     * {@code EXPUNGE} would remove them all (#1067). RFC 4315 {@code UID EXPUNGE}
     * names the messages, so it is used wherever the folder's connection advertises
     * UIDPLUS. A server without UIDPLUS offers no way to remove only some messages,
     * and the plain {@code EXPUNGE} sent there removes the others with them. That
     * is what this client cannot avoid there, not what it chose.
     *
     * <p>
     * The capability is read off the folder's own connection
     * ({@link #hasCapability}). Angus would also refuse {@code UID EXPUNGE} by
     * itself without UIDPLUS, but only as a message string to match ("UID EXPUNGE
     * not supported").
     *
     * <p>
     * A server may expunge a message on the STORE that marks it and report the
     * {@code EXPUNGE} in that STORE's answer. seznam.cz does (#1075). Angus then
     * knows the message as expunged, and asked for {@code UID EXPUNGE} of it,
     * leaves it out of the UID set; with nothing left in the set it sends
     * {@code UID EXPUNGE null}, which the server answers BAD. Those messages are
     * gone, which is what the caller wants, so they are left out here, and when
     * none is left nothing more is sent. A BAD to a {@code UID EXPUNGE} that did go
     * out stays the server's refusal.
     *
     * @return how the messages left the folder
     */
    private static Expunge expungeOnly(Folder folder, List<Message> msgs) throws MessagingException {
        Message[] rest = msgs.stream().filter(msg -> !msg.isExpunged()).toArray(Message[]::new);
        if (rest.length == 0) {
            return Expunge.ON_STORE;
        }
        if (folder instanceof IMAPFolder imapFolder && hasCapability(imapFolder, CAP_UIDPLUS)) {
            imapFolder.expunge(rest);
            return Expunge.UID_EXPUNGE;
        }
        folder.expunge();
        return Expunge.EXPUNGE;
    }

    /**
     * How {@link #expungeOnly} took messages out of their folder, as the log line
     * names it.
     */
    private enum Expunge {
        /**
         * The server expunged them on the STORE of {@code \Deleted}, and nothing more
         * was sent.
         */
        ON_STORE("the server's own expunge on STORE"),
        /** RFC 4315 {@code UID EXPUNGE} of these messages alone. */
        UID_EXPUNGE("UID EXPUNGE"),
        /** {@code EXPUNGE} of every message in the folder marked {@code \Deleted}. */
        EXPUNGE("EXPUNGE");

        private final String label;

        Expunge(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * NO from the server to opening the target, or a target that does not exist:
     * Angus reports a COPY or MOVE answered {@code [TRYCREATE]} as a
     * {@link FolderNotFoundException}, without the server's answer in its chain.
     */
    private static boolean isMissingOrReadOnlyFolder(MessagingException e) {
        return Throwables.causalChain(e).stream().anyMatch(
                cause -> cause instanceof FolderNotFoundException || cause instanceof ReadOnlyFolderException);
    }

    private void recordOutcome(PendingServerMoveEntity move, String outcome) {
        if (move.getTargetFolder() == null) {
            metrics.recordPurge(outcome);
        } else {
            metrics.recordMove(outcome);
        }
    }

    private static String auditAction(PendingServerMoveEntity move) {
        return move.getTargetFolder() == null ? "imap_purge" : "imap_move";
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
                        Expunge expunge = expungeOnly(folder, List.of(msg));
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
     * instead. {@link MailFacade#moveToTrash} has already deleted the local row and
     * recorded the delete as waiting for the server (#1063), so this keeps it the
     * way {@link #moveOnServerAsync} keeps a move: until the server has expunged
     * the message, refused to, or no longer has it.
     */
    @Async("userMailExecutor")
    public void hardDeleteAsync(Long accountId, String folderName, long uid) {
        try {
            carryOutOne(accountId, folderName, uid);
        } catch (Exception e) {
            log.warn("{} Hard delete of UID {} from folder {} failed; the folder's next sync carries it out again: {}",
                    LogCategory.IMAP, uid, folderName, e.getMessage(), e);
            AuditLog.failure("imap_purge", "account=" + accountId,
                    "folder=" + folderName + " uid=" + uid + " " + e.getClass().getSimpleName());
            metrics.recordPurge(MailMetrics.OUTCOME_FAILURE);
        }
    }

    /**
     * What emptying a folder removes, as the server reports it before the user
     * confirms (#1078): one {@code STATUS (MESSAGES UIDNEXT UIDVALIDITY)}, which
     * reads the three together and does not select the folder. On the interactive
     * lane, since the user waits on it for the confirmation to open.
     */
    public FolderEmptyPreviewResponse previewEmptyFolder(Long accountId, String folderName) {
        return Objects.requireNonNull(connectionManager.executeWithLock(accountId, Lane.INTERACTIVE, store -> {
            Folder folder = store.getFolder(folderName);
            if (!folder.exists()) {
                throw new ResourceNotFoundException("Folder '" + folderName + "' was not found on the server.",
                        "error.folder.notFoundOnServer");
            }
            if (!(folder instanceof IMAPFolder imapFolder)) {
                throw new MailOperationException(ErrorCode.INTERNAL_ERROR,
                        "Folder " + folderName + " is not an IMAP folder.");
            }
            Status status;
            try {
                status = (Status) imapFolder
                        .doCommand(protocol -> protocol.status(imapFolder.getFullName(), EMPTY_PREVIEW_ITEMS));
            } catch (MessagingException e) {
                throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR,
                        "STATUS of folder " + folderName + " failed", e);
            }
            // Angus leaves an item the server did not report at -1.
            if (status == null || status.total < 0 || status.uidnext <= 0 || status.uidvalidity <= 0) {
                throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR,
                        "The server did not report the message count, UIDNEXT and UIDVALIDITY of folder " + folderName
                                + ".");
            }
            return new FolderEmptyPreviewResponse(status.total, status.uidvalidity, status.uidnext);
        }));
    }

    /**
     * Empties the folder of the messages it held when the user's preview was taken
     * (#1078): those with a UID below {@code uidNext}, under {@code uidValidity}.
     * Mail that arrived since has a UID at or above it and stays. The caller has
     * checked that the folder is the trash or the junk folder.
     * <p>
     * First the moves and deletes out of the folder that still wait for the server
     * are carried out ({@link #replayPendingMoves}), so that emptying does not
     * destroy a message the user moved out of it. A move that still waits after
     * that keeps its message, which is left out of the emptying, and so does one
     * the server refused, whether or not a sync has brought its message back: the
     * user saw the message go, and nothing has said that it is still here. Left in
     * the emptied folder it does, and the next emptying takes it
     * ({@link RefusedMoves}). A move out of the folder that the user makes while it
     * is being emptied is refused ({@link FolderEmptyingGuard}), so no move appears
     * that a share has not seen, and so is a second emptying of the same folder.
     * <p>
     * Then, one selection of the folder at a time, as many messages as one
     * selection can expunge ({@link #emptyChunkSize}): {@code \Deleted} on them,
     * and an expunge of them alone where the server allows it
     * ({@link #expungeOnly}). This is the one action where removing everything is
     * what the user asked for, so on a server without UIDPLUS the plain
     * {@code EXPUNGE}, which also removes what another client only marked deleted,
     * does what was asked (#1067). Each selection's local rows go in the same step,
     * still under the account's lane, once the server has removed their messages
     * ({@link MessageService#deleteEmptied}). A failure part way therefore leaves
     * exactly the rows of what the server still has.
     * <p>
     * A folder whose UIDVALIDITY is no longer the preview's is refused with a 409
     * before anything is sent to it: its UIDs name other messages now.
     * <p>
     * The last selection also counts the folder's unread messages, which is what
     * mail arriving in between leaves. It asks the folder it has open, on the
     * connection that emptied it, rather than leaving the count to the folder
     * list's {@code STATUS} on another connection: Gmail answered that one with the
     * count from before the emptying, seven unread in a Spam folder just emptied
     * (seen 2026-12-07).
     *
     * @return how many messages were removed, how, how many unread are left, and
     *         how many messages stayed because the server had refused to move them
     */
    public EmptiedFolder emptyFolder(Long accountId, String folderName, long uidValidity, long uidNext) {
        // Before the replay, so that every move out of the folder the user made is
        // either among the waiting ones the shares read, or refused.
        emptyingGuard.begin(accountId, folderName);
        try {
            Set<Long> seen = refusedMoves.seen(accountId, folderName);
            replayPendingMoves(accountId, folderName);
            return emptyShares(accountId, folderName, uidValidity, uidNext, seen);
        } finally {
            emptyingGuard.end(accountId, folderName);
        }
    }

    private EmptiedFolder emptyShares(Long accountId, String folderName, long uidValidity, long uidNext,
            Set<Long> seen) {
        EmptyingProgress progress = new EmptyingProgress(seen);
        Set<Expunge> how = EnumSet.noneOf(Expunge.class);
        int unreadLeft = 0;
        try {
            while (true) {
                EmptyChunk chunk = Objects.requireNonNull(folderExecutor.executeReadWrite(accountId, Lane.BACKGROUND,
                        folderName, (folder, uidFolder) -> emptyChunk(accountId, folder, uidFolder, folderName,
                                uidValidity, uidNext, progress)));
                if (chunk.expunge() != null) {
                    how.add(chunk.expunge());
                }
                if (chunk.last()) {
                    unreadLeft = chunk.unreadLeft();
                    break;
                }
            }
        } finally {
            if (progress.removed > 0) {
                // The folder's server-side count changed; see carryOut.
                folderListCache.invalidate(accountId);
            }
        }
        int refusedLeft = refusedMoves.tellOfLeft(accountId, folderName, uidValidity, progress.met);
        return new EmptiedFolder(progress.removed,
                how.isEmpty() ? "nothing sent" : how.stream().map(Expunge::toString).collect(Collectors.joining(", ")),
                unreadLeft, refusedLeft);
    }

    /**
     * What the shares of one emptying have done so far, which bounds what the next
     * may do (found by the audit pass of 2026-12-07): a server that removed nothing
     * and answered each share with UIDs the share before had not seen kept the
     * emptying going without end.
     * <ul>
     * <li>The UIDs a share removes are each above every UID removed before, since
     * every message below those is gone, but for the ones spared for a move out of
     * the folder. Those stay at the front of it, and no later share removes them,
     * whatever becomes of the move meanwhile.</li>
     * <li>No more messages are removed in all than the folder held at the first
     * selection. A message with a UID below the bound was in the folder then, as
     * every message that arrives or is moved in later takes a UID at or above
     * it.</li>
     * </ul>
     * Together they end every emptying: a share that does not reach the end of the
     * folder removes at least {@link #emptyChunkSize} messages, so the shares are
     * at most what the ceiling allows of them.
     */
    private static final class EmptyingProgress {
        /** The folder's message count at the first selection, or -1 before it. */
        private int ceiling = -1;
        private int removed;
        private long highestRemoved;
        /** UIDs left for a move out of the folder. It only grows. */
        private final Set<Long> spared = new HashSet<>();
        /** The spared UIDs that are in the folder. */
        private final Set<Long> met = new HashSet<>();
        /**
         * Records of refused moves whose messages go too ({@link RefusedMoves#seen}).
         */
        private final Set<Long> seen;

        private EmptyingProgress(Set<Long> seen) {
            this.seen = seen;
        }
    }

    /**
     * One selection's share of {@link #emptyFolder}, inside the lane: the oldest
     * messages of the folder, as many as {@link #emptyChunkSize} allows plus the
     * ones a move out of it keeps, which stay at the front of the folder from one
     * selection to the next. UIDs ascend with sequence numbers (RFC 3501 §2.3.1.1),
     * so the first message at or above {@code uidNext} ends the emptying:
     * everything after it arrived after the preview too.
     * <p>
     * A server that lists what an earlier share removed, or more messages than the
     * folder held when the emptying began, fails the action before this share sends
     * anything: going round again would not end ({@link EmptyingProgress}).
     */
    private EmptyChunk emptyChunk(Long accountId, Folder folder, UIDFolder uidFolder, String folderName,
            long uidValidity, long uidNext, EmptyingProgress progress) throws MessagingException {
        if (uidFolder.getUIDValidity() != uidValidity) {
            throw new MailOperationException(ErrorCode.FOLDER_CHANGED,
                    "Folder " + folderName + " has a new UIDVALIDITY since the preview; nothing was removed from it.",
                    HttpStatus.CONFLICT, "error.folder.changedSinceConfirm");
        }
        int count = folder.getMessageCount();
        if (progress.ceiling < 0) {
            progress.ceiling = Math.max(0, count);
        }
        if (count <= 0) {
            return nothingLeft(accountId, folder, folderName, uidValidity, uidNext);
        }
        progress.spared.addAll(refusedMoves.uidsToSpare(accountId, folderName, uidValidity, progress.seen));
        int end = (int) Math.min(count, (long) emptyChunkSize(count) + progress.spared.size());
        Message[] candidates = folder.getMessages(1, end);
        FetchProfile uids = new FetchProfile();
        uids.add(UIDFolder.FetchProfileItem.UID);
        folder.fetch(candidates, uids);

        boolean last = end == count;
        List<Message> doomed = new ArrayList<>();
        long highest = progress.highestRemoved;
        for (Message candidate : candidates) {
            long uid = uidFolder.getUID(candidate);
            if (uid >= uidNext) {
                last = true;
                break;
            }
            if (progress.spared.contains(uid)) {
                progress.met.add(uid);
                continue;
            }
            if (uid <= progress.highestRemoved) {
                throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR,
                        "The server lists UID " + uid + " of folder " + folderName + ", at or below UID "
                                + progress.highestRemoved
                                + " which this emptying already expunged; not emptying the folder further.");
            }
            doomed.add(candidate);
            highest = Math.max(highest, uid);
        }
        if ((long) progress.removed + doomed.size() > progress.ceiling) {
            throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR,
                    "The server lists more messages of folder " + folderName + " below UID " + uidNext + " than the "
                            + progress.ceiling + " it held when the emptying began; not emptying the folder further.");
        }
        if (doomed.isEmpty()) {
            // At least emptyChunkSize candidates are not kept for a move unless the
            // folder ended first, so there is nothing more to empty.
            return nothingLeft(accountId, folder, folderName, uidValidity, uidNext);
        }

        for (List<Message> batch : doomed.stream().gather(Gatherers.windowFixed(mailProps.sync().batchSize()))
                .toList()) {
            folder.setFlags(batch.toArray(Message[]::new), new Flags(Flags.Flag.DELETED), true);
        }
        Expunge expunge = expungeOnly(folder, doomed);
        /*
         * Every message of the server below this bound was a candidate, and has gone or
         * is kept for a move whose record already deleted its row, so every row below
         * it is of a message the server no longer has. But for the row of a kept one a
         * sync had just brought back: it goes too, and since its record outlives the
         * emptying (FolderEmptyingGuard), a later sync brings it back again. The last
         * selection takes the preview's bound, which also covers rows of messages
         * another client removed.
         */
        messageService.deleteEmptied(accountId, folderName, uidValidity, last ? uidNext : highest + 1);
        progress.removed += doomed.size();
        progress.highestRemoved = highest;
        log.info("{} Emptying folder {}: {} message(s) removed ({}){}.", LogCategory.IMAP, folderName, doomed.size(),
                expunge, last ? "" : ", more to come");
        return new EmptyChunk(expunge, last, last ? folder.getUnreadMessageCount() : 0);
    }

    /**
     * The end of an emptying that finds nothing more to remove: the server holds no
     * message below {@code uidNext} but the ones a waiting move keeps, whose rows
     * that move already deleted. So a row still below the bound is of a message the
     * server no longer has, removed by another client or by an earlier selection of
     * this emptying, and goes now rather than at the folder's next sync.
     */
    private EmptyChunk nothingLeft(Long accountId, Folder folder, String folderName, long uidValidity, long uidNext)
            throws MessagingException {
        messageService.deleteEmptied(accountId, folderName, uidValidity, uidNext);
        return new EmptyChunk(null, true, folder.getMessageCount() > 0 ? folder.getUnreadMessageCount() : 0);
    }

    /**
     * How many messages one selection of a folder of {@code messageCount} expunges
     * when it is emptied: as many as fit within half of
     * {@link BoundedImapProtocol#MAX_SELECTION_EXPUNGE_STEPS}, and at most
     * {@link #MAX_EMPTY_CHUNK}. The budget counts k expunges in a folder of n as
     * {@code k·n + k(k-1)/2} steps of Angus's message cache, so a whole folder fits
     * in one selection only up to some 36,000 messages, and past the budget the
     * connection is closed. Half, because the emptying's own expunges are not the
     * only ones the budget sees while the folder is selected: another client's
     * count too, and mail arriving meanwhile lengthens every pass. At least one, so
     * the emptying always moves.
     */
    static int emptyChunkSize(long messageCount) {
        long budget = BoundedImapProtocol.MAX_SELECTION_EXPUNGE_STEPS / 2;
        long n = Math.max(1, messageCount);
        // The positive root of k² + (2n - 1)k - 2·budget = 0, corrected for rounding.
        double b = 2.0 * n - 1;
        long k = (long) ((Math.sqrt(b * b + 8.0 * budget) - b) / 2);
        while (k > 1 && k * n + k * (k - 1) / 2 > budget) {
            k--;
        }
        return Math.clamp(k, 1, MAX_EMPTY_CHUNK);
    }

    /**
     * What {@link #emptyFolder} removed, how the server expunged it, and how many
     * unread messages the folder holds after it, as the connection that emptied it
     * counts them. {@code refusedLeft} counts the messages left in it because the
     * server refused a move out of the folder; a sync has to bring them to the
     * list.
     */
    public record EmptiedFolder(int removed, String expunge, int unreadLeft, int refusedLeft) {
    }

    /**
     * How one selection of {@link #emptyFolder} expunged what it removed, which
     * {@link EmptyingProgress} counts, whether it reached the end of what the
     * preview counted, and, when it did, the unread messages left in the folder.
     */
    private record EmptyChunk(@Nullable Expunge expunge, boolean last, int unreadLeft) {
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
     * The server's own answer to the command, NO or BAD, that it will give again. A
     * connection that went away arrives as a {@code FolderClosedException} or
     * {@code StoreClosedException} instead, without either in its chain, and a NO
     * carrying one of {@link #TRANSIENT_NO_CODES} says the refusal passes: both
     * keep what waits for the next attempt.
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
