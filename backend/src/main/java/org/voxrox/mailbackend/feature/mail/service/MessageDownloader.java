package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.feature.contact.service.CorrespondentService;
import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;
import org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;
import org.voxrox.mailbackend.feature.mail.mapper.MessageMapper;
import org.voxrox.mailbackend.feature.mail.mapper.MessageStableId;
import org.voxrox.mailbackend.feature.mail.repository.MessageProtectionRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageReplyToRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

/**
 * Responsible for downloading messages from the server and persisting them to
 * the DB.
 */
@Service
public class MessageDownloader {

    private static final Logger log = LoggerFactory.getLogger(MessageDownloader.class);
    private static final long UID_INCREMENT = 1L;
    private static final long UID_INITIAL = 0L;
    /**
     * Ordering over a boxed uid that tolerates a null rather than unboxing it. Both
     * places {@link #disambiguateStableIds} orders uids share it, because both run
     * inside the batch transaction: a comparator that throws there rolls the whole
     * folder back, which is the failure that method exists to prevent. Kept as one
     * constant so the null-tolerance cannot be present at one of them and absent at
     * the other — it already was, and the log line was the one without it.
     */
    private static final Comparator<Long> UID_ORDER = Comparator.nullsFirst(Comparator.naturalOrder());

    private final MessageRepository messageRepository;
    private final MessageFetcher messageFetcher;
    private final SyncStateService syncStateService;
    private final TransactionTemplate transactionTemplate;
    private final MailClientProperties mailProps;
    private final MessageMapper messageMapper;
    private final ThreadingService threadingService;
    private final CorrespondentService correspondentService;
    private final PendingServerMoveRepository pendingMoves;
    private final MessageProtectionRepository protections;
    private final MessageReplyToRepository replyTos;
    private final FolderEmptyingGuard emptyingGuard;
    private final RefusedMoves refusedMoves;
    private final AwaitedAnswers awaitedAnswers;

    public MessageDownloader(MessageRepository messageRepository, MessageFetcher messageFetcher,
            SyncStateService syncStateService, TransactionTemplate transactionTemplate, MailClientProperties mailProps,
            MessageMapper messageMapper, ThreadingService threadingService, CorrespondentService correspondentService,
            PendingServerMoveRepository pendingMoves, MessageProtectionRepository protections,
            MessageReplyToRepository replyTos, FolderEmptyingGuard emptyingGuard, RefusedMoves refusedMoves,
            AwaitedAnswers awaitedAnswers) {
        this.awaitedAnswers = awaitedAnswers;
        this.emptyingGuard = emptyingGuard;
        this.refusedMoves = refusedMoves;
        this.pendingMoves = pendingMoves;
        this.protections = protections;
        this.replyTos = replyTos;
        this.messageRepository = messageRepository;
        this.messageFetcher = messageFetcher;
        this.syncStateService = syncStateService;
        this.transactionTemplate = transactionTemplate;
        this.mailProps = mailProps;
        this.messageMapper = messageMapper;
        this.threadingService = threadingService;
        this.correspondentService = correspondentService;
    }

    /**
     * Downloads new messages and stores them in the DB. Returns the count of
     * downloaded messages.
     *
     * <p>
     * Two paths:
     * <ul>
     * <li><b>Initial sync</b> ({@link #takesInitialWindow}) — the window is
     * selected via message sequence numbers ({@code 1..messageCount}), not via the
     * UID range. The UID space can have holes (historically moved/deleted messages
     * leave a high {@code UIDNEXT} above the actual UIDs in the mailbox), so a
     * window of {@code UIDNEXT - N .. UIDNEXT-1} could miss everything and we would
     * download nothing on the first run — see the Seznam.cz INBOX scenario where
     * {@code UIDNEXT=58871} but real messages have UIDs under 1000.</li>
     * <li><b>Incremental sync</b> (any other state, a folder mirrored empty
     * included) — continues via a UID range above {@code lastKnownUid}. After every
     * cycle (even an empty one) we advance {@code lastKnownUid} to the observed
     * {@code UIDNEXT-1} so empty gaps do not loop forever when messages get moved
     * on the server in the meantime.</li>
     * </ul>
     */
    public int syncNewMessages(FolderSyncContext ctx) throws MessagingException {
        long lastUid = ctx.syncState().getLastKnownUid();
        long maxUid = getLatestUidFromServer(ctx.folder(), ctx.uidFolder());

        if (maxUid <= lastUid) {
            return 0;
        }

        int downloaded;
        if (takesInitialWindow(ctx.syncState())) {
            downloaded = downloadInitialWindowBySequence(ctx);
        } else {
            long startUid = lastUid + UID_INCREMENT;
            log.info("{} Detected new messages in {}: UID {} -> {}", LogCategory.SYNC, ctx.folderName(), startUid,
                    maxUid);
            downloaded = downloadRangeInternal(ctx, startUid, maxUid);
        }

        advanceLastKnownUidIfNeeded(ctx, maxUid);
        return downloaded;
    }

    /**
     * Whether the next {@link #syncNewMessages} of this folder downloads the
     * initial window rather than continuing above {@code lastKnownUid}: true until
     * the folder's first cycle has completed, and again after a UIDVALIDITY change
     * returns its state to that of a folder never synced. What that window brings
     * was in the mailbox before the app looked, so it is a mirror of old mail, not
     * mail that has just arrived — which is why the sync asks this before the
     * download moves the uid.
     * <p>
     * A recorded uid says the folder has been mirrored, and so does a completed
     * cycle without one. A folder that has never held a message (UIDNEXT 1) is
     * empty at its first sync and leaves no uid to record; going by the uid alone,
     * the first message delivered into it was taken for the initial window and
     * never announced as arrived.
     */
    public static boolean takesInitialWindow(FolderSyncStateEntity state) {
        Long lastKnownUid = state.getLastKnownUid();
        return lastKnownUid == null || (lastKnownUid <= UID_INITIAL && state.getLastSyncAt() == null);
    }

    /**
     * Downloads the most recent {@code windowSize} messages by their order in the
     * folder (RFC 3501 sequence numbers {@code 1..MESSAGES}). Regardless of where
     * their UIDs sit in the UID space — sequence numbers are, unlike UIDs, always
     * dense and contiguous.
     */
    private int downloadInitialWindowBySequence(FolderSyncContext ctx) throws MessagingException {
        int count = ctx.folder().getMessageCount();
        if (count <= 0) {
            log.info("{} Initial sync of folder {}: folder is empty, nothing to download.", LogCategory.SYNC,
                    ctx.folderName());
            return 0;
        }

        int windowSize = mailProps.sync().windowSize();
        int startSeq = Math.max(1, count - windowSize + 1);
        log.info("{} Initial sync of folder {}: downloading the last {} messages (seq {} -> {}, total in folder {}).",
                LogCategory.SYNC, ctx.folderName(), count - startSeq + 1, startSeq, count, count);

        Message[] messages = ctx.folder().getMessages(startSeq, count);
        if (messages == null || messages.length == 0) {
            return 0;
        }

        List<FetchedMessage> downloaded = messageFetcher.fetchBatch(messages, ctx.uidFolder(), ctx.folderName());
        saveMessagesBatchAtomic(downloaded, ctx, messages);
        return downloaded.size();
    }

    /**
     * Advances {@code lastKnownUid} to {@code observedMaxUid} when the downloaded
     * batch has not already moved it higher.
     *
     * <p>
     * Without this step sync would loop when {@code UIDNEXT - 1 > lastKnownUid}
     * (the server reports new UIDs) but {@code getMessagesByUID(...)} returns an
     * empty array (messages in that range have been deleted/moved in the meantime).
     * Without the advance the same empty range would be retried forever and every
     * sync tick would end with "0 new messages" even though we have evidently seen
     * the UID space move.
     */
    private void advanceLastKnownUidIfNeeded(FolderSyncContext ctx, long observedMaxUid) {
        if (observedMaxUid > ctx.syncState().getLastKnownUid()) {
            ctx.syncState().setLastKnownUid(observedMaxUid);
            syncStateService.updateLastKnownUid(ctx.syncState().getId(), observedMaxUid);
        }
    }

    /**
     * Downloads the messages at the given IMAP sequence positions (1-indexed;
     * sequence 1 = oldest, {@code folder.getMessageCount()} = newest). Two callers,
     * both extending the local mirror downward into older mail: the read path when
     * the user navigates to a page below the cached recency window, and the page-0
     * history backfill. Neither has to mirror the whole mailbox up front.
     * <p>
     * Sequence positions rather than a UID range because the UID space is sparse —
     * see {@code MailSyncService.backfillOlderMessages} for what a UID window costs
     * when it lands in a gap.
     * <p>
     * Saves through the same batched-atomic write as the initial sync, which
     * advances {@code lastKnownUid} only upward — backfilled / lazy-fetched older
     * UIDs never regress the forward sync cursor.
     * <p>
     * The caller logs the outcome: both know why they are fetching, and this method
     * does not.
     */
    public int downloadSequenceRange(FolderSyncContext ctx, int startSeq, int endSeq) throws MessagingException {
        if (endSeq < startSeq) {
            return 0;
        }
        Message[] messages = ctx.folder().getMessages(startSeq, endSeq);
        if (messages == null || messages.length == 0) {
            return 0;
        }
        List<FetchedMessage> downloaded = messageFetcher.fetchBatch(messages, ctx.uidFolder(), ctx.folderName());
        saveMessagesBatchAtomic(downloaded, ctx, messages);
        return downloaded.size();
    }

    /**
     * Re-downloads server messages whose UID sits inside the locally mirrored UID
     * window but has no local row — structural holes detected by the deletion
     * cleanup ({@link FlagSyncService#cleanupDeletedViaUidEnumeration}). Without
     * this such a message stays invisible forever: {@link #syncNewMessages} only
     * fetches UIDs above {@code lastKnownUid}, cleanup only deletes local rows, and
     * page-0 backfill assumes the missing run is the oldest tail — yet the folder's
     * unread badge still counts it (it reads the server STATUS UNSEEN), so a folder
     * can report "1 unread" with nothing to show. Filling the hole makes the local
     * mirror contiguous again.
     * <p>
     * Only the UIDs the caller passes are fetched — a targeted {@code UID FETCH} of
     * exactly those holes, not a range — so the cost stays proportional to the
     * number of holes, which is normally zero. Persisted through the same
     * batched-atomic write as every other download, so
     * {@link #dropAlreadyPersisted} keeps it idempotent and {@code lastKnownUid}
     * only ever advances upward (an interior hole never regresses the forward
     * cursor).
     * <p>
     * Normally zero, but not bounded by anything the server cannot choose: the open
     * folder holds every message it downloads until it closes, and a gap can be as
     * wide as the folder — the cursor of a catch-up that ended mid-way has moved
     * past everything below its first, newest batch, or another client moves a few
     * hundred thousand messages into the middle of the window (IMAP/SMTP audit
     * B1-14). So the holes share the pass's room in the local window with the new
     * messages it has already downloaded ({@code alreadyDownloaded}). With no room
     * left they wait for the next pass; with more holes than room only the newest
     * come down, and the folder's rows below the oldest of them go at once, by UID,
     * as a catch-up cut short leaves the mirror (see
     * {@link #downloadRangeInternal}): the older holes and the rows between them
     * stay on the server, where the lazy page fetch reaches them.
     *
     * @return the number of messages actually re-downloaded
     */
    public int reconcileServerOnlyUids(FolderSyncContext ctx, List<Long> holeUids, int alreadyDownloaded)
            throws MessagingException {
        if (holeUids.isEmpty()) {
            return 0;
        }
        int room = mailProps.sync().localWindowLimit() - alreadyDownloaded;
        if (room <= 0) {
            log.info(
                    "{} {} server-only message(s) missing from the local mirror in {} wait for the next pass: "
                            + "this one has filled the local window.",
                    LogCategory.SYNC, holeUids.size(), ctx.folderName());
            return 0;
        }
        // Ascending by UID (detectServerOnlyHolesInWindow sorts them): the newest are
        // the last.
        boolean cutShort = holeUids.size() > room;
        List<Long> holes = cutShort ? holeUids.subList(holeUids.size() - room, holeUids.size()) : holeUids;
        int batchSize = mailProps.sync().batchSize();
        int total = 0;
        for (List<Long> batch : holes.stream().gather(Gatherers.windowFixed(batchSize)).toList()) {
            long[] uids = batch.stream().mapToLong(Long::longValue).toArray();
            Message[] fetched = ctx.uidFolder().getMessagesByUID(uids);
            if (fetched == null) {
                continue;
            }
            /*
             * getMessagesByUID(long[]) can return null entries for UIDs the server no
             * longer has (a message expunged between the enumeration and this fetch); drop
             * them so the envelope fetch / mapping never dereferences a null.
             */
            Message[] messages = Arrays.stream(fetched).filter(Objects::nonNull).toArray(Message[]::new);
            if (messages.length == 0) {
                continue;
            }
            List<FetchedMessage> downloaded = messageFetcher.fetchBatch(messages, ctx.uidFolder(), ctx.folderName());
            saveMessagesBatchAtomic(downloaded, ctx, messages);
            total += downloaded.size();
        }
        if (total > 0) {
            log.info("{} Reconciled {} server-only message(s) missing from the local mirror in {}.", LogCategory.SYNC,
                    total, ctx.folderName());
        }
        if (cutShort) {
            long threshold = holes.getFirst();
            int dropped = messageRepository.deleteOlderThan(ctx.getAccountId(), ctx.folderName(), threshold);
            log.info(
                    "{} Reconcile in {} stopped at the newest {} of {} server-only message(s) (from UID {}); older "
                            + "ones stay on the server, and {} older local row(s) went with them.",
                    LogCategory.SYNC, ctx.folderName(), holes.size(), holeUids.size(), threshold, dropped);
        }
        return total;
    }

    /**
     * Downloads the new messages between {@code startUid} and {@code endUid},
     * newest first, and no more of them than the folder keeps
     * ({@code local-window-limit}). The folder holds every message it downloads
     * until it closes, and the whole range used to come down in one open folder: a
     * catch-up after another client moved a few hundred thousand messages in held
     * them all at once, only for the pruner to delete everything below the newest
     * {@code local-window-limit} afterwards (IMAP/SMTP audit B1-14). Past the limit
     * the older new messages stay on the server, where the lazy page fetch reaches
     * them, as it reaches any message below the window.
     * <p>
     * When the limit cuts the range short, the folder's rows from before the
     * catch-up sit below a gap of skipped messages. The pruner would delete them at
     * the end of the pass, but the pass looks for holes in the mirrored UID window
     * first, and would take that gap for one and download it after all. So every
     * row below the oldest message the catch-up reached goes at once — by UID, not
     * by count, so a message the fetch dropped cannot leave an old row standing
     * below the gap — and the mirror is the newest new messages, as the pruner
     * would leave it.
     */
    private int downloadRangeInternal(FolderSyncContext ctx, long startUid, long endUid) throws MessagingException {
        int windowSize = mailProps.sync().windowSize();
        int limit = mailProps.sync().localWindowLimit();
        int totalDownloaded = 0;
        boolean cutShort = false;
        Message oldestReached = null;

        for (long currentEnd = endUid; currentEnd >= startUid; currentEnd -= windowSize) {
            if (totalDownloaded >= limit) {
                cutShort = true;
                break;
            }
            long currentStart = Math.max(currentEnd - windowSize + UID_INCREMENT, startUid);
            Message[] messages = ctx.uidFolder().getMessagesByUID(currentStart, currentEnd);

            if (messages != null && messages.length > 0) {
                int room = limit - totalDownloaded;
                if (messages.length > room) {
                    // Ascending by sequence number, hence by UID: the newest are the last.
                    messages = Arrays.copyOfRange(messages, messages.length - room, messages.length);
                    cutShort = true;
                }
                oldestReached = messages[0];
                List<FetchedMessage> downloaded = messageFetcher.fetchBatch(messages, ctx.uidFolder(),
                        ctx.folderName());
                saveMessagesBatchAtomic(downloaded, ctx, messages);
                totalDownloaded += downloaded.size();
            }
        }

        if (cutShort && oldestReached != null) {
            long threshold = ctx.uidFolder().getUID(oldestReached);
            int dropped = messageRepository.deleteOlderThan(ctx.getAccountId(), ctx.folderName(), threshold);
            log.info(
                    "{} Catch-up in {} stopped at the newest {} new messages (from UID {}); older ones stay on the "
                            + "server, and {} older local row(s) went with them.",
                    LogCategory.SYNC, ctx.folderName(), totalDownloaded, threshold, dropped);
        }
        return totalDownloaded;
    }

    private void saveMessagesBatchAtomic(List<FetchedMessage> downloaded, FolderSyncContext ctx, Message[] messages) {
        /*
         * FlagSyncService.handleUidValidity runs before any download and resolves the
         * folder's UIDVALIDITY (persisting the server value on the first pass), so it
         * is non-null by the time we map messages. The column messages.uid_validity is
         * NOT NULL and the value feeds MessageStableId — fail loudly here rather than
         * write a broken identity if that call order is ever changed.
         */
        Long uidValidity = Objects.requireNonNull(ctx.syncState().getUidValidity(),
                "UIDValidity must be resolved before messages are downloaded");
        // Before the transaction, which holds the write lock from its beginning: a
        // UID the batch FETCH did not bring is asked of the server.
        long highestUid = getHighestUid(messages, ctx.uidFolder());
        transactionTemplate.executeWithoutResult(_ -> {
            List<MessageEntity> entities = downloaded.stream()
                    .map(message -> messageMapper.toEntity(message, ctx.account(), ctx.folderName(), uidValidity))
                    .toList();
            List<MessageEntity> toInsert = disambiguateStableIds(
                    dropWaitingMoves(dropAlreadyPersisted(entities, ctx), ctx, uidValidity), ctx);
            if (!toInsert.isEmpty()) {
                List<MessageEntity> saved = messageRepository.saveAll(toInsert);
                /*
                 * Threading is assigned AFTER persistence so each entity has a DB-generated id
                 * and the JPA persistence context can see this message via
                 * findByAccountIdAndMessageId for any sibling that arrives later in the same
                 * batch. The batch order is by IMAP UID (descending in the fetch loop,
                 * ascending within a single getMessagesByUID call) — neither order is
                 * guaranteed to match receivedAt, so a later message of the thread can
                 * occasionally land before its parent in the same batch. That is exactly what
                 * ThreadingService.reconcileLateArrivingParent handles: when the parent finally
                 * lands it merges the orphan chain.
                 *
                 * Per design (THREADING_DESIGN.md) the call has zero effect on lastKnownUid
                 * updates — it operates purely on the threading columns.
                 */
                for (MessageEntity entity : saved) {
                    threadingService.assignThread(entity, ctx.account());
                }
                saveProtections(downloaded, saved);
                saveReplyTos(downloaded, saved);
                awaitedAnswers.settle(saved);
                /*
                 * Correspondent harvesting rides the same batch, and deliberately only over
                 * `saved` — dropAlreadyPersisted has already removed the rows this folder
                 * knows, so a re-sync of an overlapping UID window cannot count the same
                 * message's addresses twice and inflate the ranking.
                 *
                 * Direction is read off the folder role rather than compared against the
                 * account address: a Sent copy is what proves the user wrote TO someone, and
                 * that is the signal the typeahead ranks on.
                 *
                 * Inside the batch transaction on purpose. The table is a droppable cache, so
                 * the tempting move is to isolate it — but then a rolled-back batch would leave
                 * counts for messages that were never persisted, and there would be nothing to
                 * reconcile them against. Rolling back together keeps the cache a function of
                 * what is actually stored, which is what lets the backfill rebuild it.
                 */
                for (MessageEntity entity : saved) {
                    correspondentService.harvestFromMessage(entity, ctx.account(), ctx.syncState().getRole());
                }
            }

            if (highestUid > ctx.syncState().getLastKnownUid()) {
                ctx.syncState().setLastKnownUid(highestUid);
                /*
                 * Targeted UPDATE instead of save() on a detached entity — sync persists state
                 * across several independent transactions in a row, merge would end with
                 * StaleObjectStateException (the DB version advances while the detached entity
                 * holds the old one).
                 */
                syncStateService.updateLastKnownUid(ctx.syncState().getId(), highestUid);
            }
        });
    }

    /**
     * Records how each newly stored message is signed or encrypted, in the batch's
     * transaction so a rolled-back batch leaves no row for a message it did not
     * store. Matched by UID, which is unique within the folder's batch and which
     * neither filter nor {@link #disambiguateStableIds} changes. Most batches have
     * nothing to record: a row exists only for a message that is signed or
     * encrypted.
     */
    private void saveProtections(List<FetchedMessage> downloaded, List<MessageEntity> saved) {
        Map<Long, MessageProtection> byUid = new HashMap<>();
        for (FetchedMessage message : downloaded) {
            if (message.protection() != MessageProtection.NONE) {
                byUid.put(message.uid(), message.protection());
            }
        }
        if (byUid.isEmpty()) {
            return;
        }
        for (MessageEntity entity : saved) {
            MessageProtection protection = byUid.get(entity.getUid());
            if (protection != null) {
                protections.upsert(entity.getId(), protection.name());
            }
        }
    }

    /**
     * Records where each newly stored message asks its replies to go, the way and
     * for the reasons {@link #saveProtections} gives. A row exists only for a
     * message whose {@code Reply-To} is not simply its sender.
     */
    private void saveReplyTos(List<FetchedMessage> downloaded, List<MessageEntity> saved) {
        Map<Long, String> byUid = new HashMap<>();
        for (FetchedMessage message : downloaded) {
            if (message.replyTo() != null) {
                byUid.put(message.uid(), message.replyTo());
            }
        }
        if (byUid.isEmpty()) {
            return;
        }
        for (MessageEntity entity : saved) {
            String addresses = byUid.get(entity.getUid());
            if (addresses != null) {
                replyTos.upsert(entity.getId(), addresses);
            }
        }
    }

    /**
     * Drops messages a concurrent sync already persisted, keeping the batch insert
     * idempotent. Two overlapping syncs (the scheduled cycle and a send-triggered
     * refresh) each derive their "new" uids from a {@code lastKnownUid} snapshot
     * taken before the per-account lock, so the one that runs second can re-fetch a
     * uid the first already inserted. This runs inside the per-account lock and the
     * same transaction as the insert, so the first sync's committed rows are
     * visible here and the {@code (account, folder, uid)} unique constraint is
     * never tripped.
     */
    private List<MessageEntity> dropAlreadyPersisted(List<MessageEntity> entities, FolderSyncContext ctx) {
        if (entities.isEmpty()) {
            return entities;
        }
        List<Long> candidateUids = entities.stream().map(MessageEntity::getUid).toList();
        Set<Long> existing = Set
                .copyOf(messageRepository.findExistingUids(ctx.getAccountId(), ctx.folderName(), candidateUids));
        if (existing.isEmpty()) {
            return entities;
        }
        List<MessageEntity> kept = entities.stream().filter(e -> !existing.contains(e.getUid())).toList();
        log.debug("{} Folder {}: skipped {} message(s) a concurrent sync already persisted.", LogCategory.SYNC,
                ctx.folderName(), entities.size() - kept.size());
        return kept;
    }

    /**
     * Drops messages the user moved or deleted whose move the server has not
     * carried out yet (#1063). The server still has them in this folder, and every
     * download would bring them back: the hole scan for one inside the window, the
     * backfill and the lazy page fetch for the oldest, and a cycle that enumerated
     * the server before the user's action committed for any of them. Each would
     * undo the user's action without a word. Here, in the batch transaction every
     * download goes through, is the one place all of them meet.
     * <p>
     * Matched by UIDVALIDITY as well as UID, so a record from before the folder was
     * renumbered never hides a new message that reuses the UID. A refused move does
     * not count: its message is meant to come back ({@link #restoreRefusedMoves}).
     * The record is written in the transaction that deleted the row, so a batch
     * that no longer finds the row finds the record.
     */
    private List<MessageEntity> dropWaitingMoves(List<MessageEntity> entities, FolderSyncContext ctx,
            long uidValidity) {
        if (entities.isEmpty()) {
            return entities;
        }
        List<Long> candidateUids = entities.stream().map(MessageEntity::getUid).toList();
        Set<Long> waiting = Set
                .copyOf(pendingMoves.findWaitingUids(ctx.getAccountId(), ctx.folderName(), uidValidity, candidateUids));
        if (waiting.isEmpty()) {
            return entities;
        }
        log.debug("{} Folder {}: skipped {} message(s) whose move waits for the server.", LogCategory.SYNC,
                ctx.folderName(), waiting.size());
        return entities.stream().filter(e -> !waiting.contains(e.getUid())).toList();
    }

    /**
     * Downloads back the messages whose move or delete the server refused (#1063):
     * the target is gone, the folder is read-only, the command was answered NO. The
     * message is still in this folder on the server, so it comes back where it
     * actually is (decided 2026-12-01). Without this, a refused move of the newest
     * message stayed missing here for good, since the hole scan reaches only the
     * inside of the window.
     * <p>
     * Shares the pass's room in the local window, as the holes do. With no room
     * left, the records wait for the next pass. A refused message below the oldest
     * row is not downloaded: that is the older tail, where the backfill and the
     * lazy page fetch reach it, and a row below a gap would make the next hole scan
     * download the whole gap.
     * <p>
     * A record outlives the return of its message: an emptying of the folder has to
     * know that the user has not been told of the refusal (audit B1-31). It goes
     * when the message is no longer on the server, or once the user has been told
     * and the message was already back when this pass began ({@link RefusedMoves}).
     * Not in the pass that brings it back, whose end may prune it from a full
     * window again. While the folder is being emptied no record goes.
     *
     * @return the number of messages downloaded back
     */
    public int restoreRefusedMoves(FolderSyncContext ctx, int alreadyDownloaded) throws MessagingException {
        Long uidValidity = ctx.syncState().getUidValidity();
        if (uidValidity == null) {
            return 0;
        }
        // Records from before the folder was renumbered name other messages now, or
        // none: nothing can be carried out or brought back for them.
        pendingMoves.deleteOfOtherUidValidity(ctx.getAccountId(), ctx.folderName(), uidValidity);
        List<PendingServerMoveEntity> refused = pendingMoves.findRefused(ctx.getAccountId(), ctx.folderName());
        if (refused.isEmpty() || emptyingGuard.isBeingEmptied(ctx.getAccountId(), ctx.folderName())) {
            return 0;
        }
        if (mailProps.sync().localWindowLimit() - alreadyDownloaded <= 0) {
            log.info("{} {} refused move(s) out of {} wait for the next pass: this one has filled the local window.",
                    LogCategory.SYNC, refused.size(), ctx.folderName());
            return 0;
        }
        Set<Long> back = restoredMoves(ctx);
        Set<Long> gone = refusedNoLongerOnServer(ctx, refused.stream().map(PendingServerMoveEntity::getUid).toList());
        Long oldestRow = messageRepository.findMinUid(ctx.getAccountId(), ctx.folderName());
        List<Long> toRestore = refused.stream().map(PendingServerMoveEntity::getUid)
                .filter(uid -> !gone.contains(uid) && !back.contains(uid))
                .filter(uid -> oldestRow == null || uid >= oldestRow).toList();
        int restored = reconcileServerOnlyUids(ctx, toRestore, alreadyDownloaded);
        int settled = emptyingGuard.settleUnlessEmptying(ctx.getAccountId(), ctx.folderName(), () -> {
            List<PendingServerMoveEntity> done = refused.stream().filter(move -> gone.contains(move.getUid())
                    || (back.contains(move.getUid()) && refusedMoves.isSettledByItsRow(move))).toList();
            done.stream().map(PendingServerMoveEntity::getUid)
                    .gather(Gatherers.windowFixed(mailProps.sync().batchSize()))
                    .forEach(batch -> pendingMoves.deleteRefused(ctx.getAccountId(), ctx.folderName(), batch));
            refusedMoves.forget(done);
            return done.size();
        });
        if (restored > 0 || settled > 0) {
            log.info("{} The server refused {} move(s) out of {}; {} message(s) are back here, {} record(s) settled.",
                    LogCategory.SYNC, refused.size(), ctx.folderName(), restored, settled);
        }
        return restored;
    }

    /** Which of the refused messages the open folder no longer holds. */
    private Set<Long> refusedNoLongerOnServer(FolderSyncContext ctx, List<Long> refused) throws MessagingException {
        Set<Long> gone = new LinkedHashSet<>();
        for (List<Long> batch : refused.stream().gather(Gatherers.windowFixed(mailProps.sync().batchSize())).toList()) {
            Message[] found = ctx.uidFolder().getMessagesByUID(batch.stream().mapToLong(Long::longValue).toArray());
            if (found == null) {
                continue;
            }
            Set<Long> present = new HashSet<>();
            for (Message message : found) {
                if (message != null) {
                    present.add(ctx.uidFolder().getUID(message));
                }
            }
            batch.stream().filter(uid -> !present.contains(uid)).forEach(gone::add);
        }
        return gone;
    }

    /**
     * The UIDs of the refused moves whose messages are back in the mirror. A
     * download below its edge brings some back too; {@link #restoreRefusedMoves}
     * leaves those to it.
     */
    public Set<Long> restoredMoves(FolderSyncContext ctx) {
        return pendingMoves.findRefusedWithRow(ctx.getAccountId(), ctx.folderName()).stream()
                .map(PendingServerMoveEntity::getUid).collect(Collectors.toSet());
    }

    /**
     * Moves a message whose derived {@code stableId} is already taken onto the
     * uid-scoped derivation, so a batch can never trip the {@code stable_id} unique
     * constraint.
     *
     * <p>
     * {@link #dropAlreadyPersisted} is the same guard for the table's other unique
     * constraint, and on its own it is not enough: it compares uids, while
     * {@code stableId} is derived from the Message-ID — which identifies the
     * content, not the copy. A trash folder collects deletions from every other
     * folder, so two distinct messages with different uids and one Message-ID are
     * ordinary there, and the pair reached {@code saveAll} with the same id. That
     * aborted the whole 100-message batch, and because the rollback left
     * {@code lastKnownUid} at 0 the next sync re-downloaded the same window and
     * failed identically — the folder stayed empty permanently rather than
     * degrading. See
     * {@link org.voxrox.mailbackend.feature.mail.mapper.MessageStableId} for why
     * the tie-break reuses the uid derivation instead of inventing a third.
     *
     * <p>
     * Assignment walks the batch by ascending uid so the winner does not depend on
     * the order the fetch loop happened to produce — the windows descend while a
     * single {@code getMessagesByUID} ascends, and a backfill would otherwise hand
     * the same two messages the opposite ids. The already-taken set starts from the
     * committed rows, so an incremental sync agrees with the initial one.
     *
     * <p>
     * A message is dropped only when even its uid derivation is taken, which means
     * the batch carried the same (folder, uid) twice — nothing a correct server
     * produces, and {@link #dropAlreadyPersisted} has already removed the
     * already-committed ones. It is kept as a guard rather than an assertion for
     * the same reason this method exists at all: one malformed message must not
     * cost the folder its whole sync.
     */
    private List<MessageEntity> disambiguateStableIds(List<MessageEntity> entities, FolderSyncContext ctx) {
        if (entities.isEmpty()) {
            return entities;
        }
        List<String> candidateIds = entities.stream().map(MessageEntity::getStableId).toList();
        Set<String> taken = new HashSet<>(messageRepository.findExistingStableIds(candidateIds));

        /*
         * Identity, not equality: MessageEntity.equals is id-based and every entity
         * here is still transient, so its id is null and the entity does not even equal
         * itself — a HashSet would never match one back.
         */
        Set<MessageEntity> dropped = Collections.newSetFromMap(new IdentityHashMap<>());
        int rederived = 0;
        /*
         * UID_ORDER rather than comparingLong: getUid() is a boxed Long, and unboxing a
         * null here would throw inside the batch transaction — rolling back the whole
         * folder, which is the failure this method exists to prevent. The fetch path
         * reads uid as a primitive so null is not reachable today; the guard costs a
         * comparator and removes the way this method could turn one bad message into
         * the same permanent-empty-folder state as the collision did.
         */
        Comparator<MessageEntity> byAscendingUid = Comparator.comparing(MessageEntity::getUid, UID_ORDER);
        for (MessageEntity entity : entities.stream().sorted(byAscendingUid).toList()) {
            if (taken.add(entity.getStableId())) {
                continue;
            }
            String uidIdentity = MessageStableId.computeFromUid(ctx.getAccountId(), ctx.folderName(), entity.getUid(),
                    entity.getUidValidity());
            if (taken.add(uidIdentity)) {
                entity.setStableId(uidIdentity);
                rederived++;
            } else {
                dropped.add(entity);
            }
        }

        if (rederived > 0) {
            log.debug("{} Folder {}: {} message(s) share a Message-ID with another copy; moved onto the uid identity.",
                    LogCategory.SYNC, ctx.folderName(), rederived);
        }
        if (dropped.isEmpty()) {
            return entities;
        }
        log.warn("{} Folder {}: dropped {} message(s) whose uid identity is already taken (uids {}).", LogCategory.SYNC,
                ctx.folderName(), dropped.size(),
                dropped.stream().map(MessageEntity::getUid).sorted(UID_ORDER).toList());
        return entities.stream().filter(e -> !dropped.contains(e)).toList();
    }

    /**
     * Highest UID the server currently holds, from UIDNEXT where the server offers
     * a plausible one and from the last message otherwise. Private: the only caller
     * is {@link #syncNewMessages} and the value is only meaningful next to that
     * method's lastUid comparison.
     */
    private long getLatestUidFromServer(Folder folder, UIDFolder uidFolder) throws MessagingException {
        long nextUid = uidFolder.getUIDNext();
        if (nextUid > UID_INCREMENT)
            return nextUid - UID_INCREMENT;
        int count = folder.getMessageCount();
        return (count > 0) ? uidFolder.getUID(folder.getMessage(count)) : UID_INITIAL;
    }

    private long getHighestUid(Message[] messages, UIDFolder uidFolder) {
        if (messages == null || messages.length == 0) {
            return UID_INITIAL;
        }
        try {
            return uidFolder.getUID(messages[messages.length - 1]);
        } catch (Exception e) {
            log.warn("{} Failed to read the highest UID from the message batch: {}", LogCategory.SYNC, e.getMessage());
            return UID_INITIAL;
        }
    }
}
