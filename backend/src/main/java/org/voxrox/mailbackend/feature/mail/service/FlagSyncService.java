package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.*;
import jakarta.mail.event.MailEvent;
import jakarta.mail.event.MessageChangedEvent;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.MessageVanishedEvent;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapCondstoreCommands.FlagChange;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

@Service
public class FlagSyncService {

    private static final Logger log = LoggerFactory.getLogger(FlagSyncService.class);

    private final MessageRepository messageRepository;
    private final SyncStateService syncStateService;
    private final MailboxMaintenanceService maintenanceService;
    private final TransactionTemplate transactionTemplate;
    private final MailClientProperties mailProps;
    private final UidEnumerationSchedule enumerationSchedule;

    public FlagSyncService(MessageRepository messageRepository, SyncStateService syncStateService,
            MailboxMaintenanceService maintenanceService, TransactionTemplate transactionTemplate,
            MailClientProperties mailProps, UidEnumerationSchedule enumerationSchedule) {
        this.enumerationSchedule = enumerationSchedule;
        this.messageRepository = messageRepository;
        this.syncStateService = syncStateService;
        this.maintenanceService = maintenanceService;
        this.transactionTemplate = transactionTemplate;
        this.mailProps = mailProps;
    }

    /**
     * Verifies the server UIDValidity against the local value. If they differ,
     * resets the local cache (the whole folder is invalidated). Returns false when
     * a reset was performed — the sync should be aborted.
     * <p>
     * Persists via targeted UPDATE queries instead of {@code save(detached)} — the
     * detached entity is written several times within a single cycle in independent
     * transactions and a merge would raise {@code StaleObjectStateException}.
     */
    public boolean handleUidValidity(FolderSyncContext ctx) throws MessagingException {
        long serverUidValidity = ctx.uidFolder().getUIDValidity();
        Long localValidity = ctx.syncState().getUidValidity();
        Long syncStateId = ctx.syncState().getId();

        if (localValidity != null && localValidity != serverUidValidity) {
            log.warn("{} UIDValidity changed for folder {}. Resetting local cache.", LogCategory.SYNC,
                    ctx.folderName());
            transactionTemplate.executeWithoutResult(_ -> {
                maintenanceService.clearLocalCache(ctx.getAccountId(), ctx.folderName());
                syncStateService.resetForUidValidityChange(syncStateId, serverUidValidity);
            });
            ctx.syncState().setLastKnownUid(0L);
            ctx.syncState().setUidValidity(serverUidValidity);
            ctx.syncState().setLastKnownModseq(null);
            ctx.syncState().setLastSyncAt(null);
            return false;
        }

        if (localValidity != null && localValidity == serverUidValidity) {
            // No change — avoid an unnecessary DB write and version bump.
            return true;
        }

        // localValidity == null → first time we persist the server value.
        transactionTemplate
                .executeWithoutResult(_ -> syncStateService.updateUidValidity(syncStateId, serverUidValidity));
        ctx.syncState().setUidValidity(serverUidValidity);
        return true;
    }

    /**
     * CONDSTORE-aware flag sync. Instead of enumerating every local UID and
     * comparing it with the server, fetch only messages whose MODSEQ advanced
     * beyond {@code ctx.syncState().getModseqBaseline()} — see RFC 7162 §3.1.5.
     * Through the baseline and not the column: the column may hold the -1 a server
     * that reported no HIGHESTMODSEQ left there, and resuming from that is what
     * stranded a folder. After completion, store the new HIGHESTMODSEQ of the
     * folder.
     * <p>
     * The caller (MailSyncService) must check the capability — this method assumes
     * the server supports CONDSTORE. It does not assume the SELECT reported
     * HIGHESTMODSEQ: {@link IMAPFolder#getHighestModSeq()} is -1 when it did not,
     * which happens when the folder could not be opened with CONDSTORE enabled (see
     * {@code ImapFolderExecutor.openForSync}), and -1 is never stored.
     */
    public void syncMessageFlagsCondstore(FolderSyncContext ctx) throws MessagingException {
        if (!(ctx.folder() instanceof IMAPFolder imapFolder)) {
            log.warn("{} CONDSTORE sync requires IMAPFolder, falling back to full sweep ({}).", LogCategory.SYNC,
                    ctx.folderName());
            syncMessageFlagsBatched(ctx);
            return;
        }

        Long since = ctx.syncState().getModseqBaseline();
        long serverHighestModseq = imapFolder.getHighestModSeq();

        if (since != null && since == serverHighestModseq) {
            log.debug("{} No flag changes in folder {} (modseq unchanged: {}).", LogCategory.SYNC, ctx.folderName(),
                    serverHighestModseq);
            return;
        }

        if (since == null) {
            /*
             * First CONDSTORE cycle for this folder — no MODSEQ baseline yet. CHANGEDSINCE
             * 0 would make the server stream the flags of EVERY message in the folder,
             * while we mirror only a recency window of it (on a 50k mailbox that is
             * megabytes of FETCH responses plus a no-op UPDATE storm, all under the
             * per-account connection lock). Run one sweep bounded to the local UIDs instead
             * and start the incremental protocol from the HIGHESTMODSEQ observed BEFORE the
             * sweep — a change racing the sweep is simply re-fetched (idempotently) in the
             * next cycle.
             */
            syncMessageFlagsBatched(ctx);
            storeModseqBaseline(ctx, serverHighestModseq);
            return;
        }

        long sinceForFetch = since;
        log.debug("{} CONDSTORE flag sync in folder {}: CHANGEDSINCE {} -> HIGHESTMODSEQ {}", LogCategory.SYNC,
                ctx.folderName(), sinceForFetch, serverHighestModseq);

        List<ImapCondstoreCommands.FlagChange> changes = ImapCondstoreCommands.fetchFlagChangesSince(imapFolder,
                sinceForFetch);

        if (!changes.isEmpty()) {
            log.debug("{} {} flags changed since MODSEQ {} in folder {}.", LogCategory.SYNC, changes.size(),
                    sinceForFetch, ctx.folderName());
            transactionTemplate.executeWithoutResult(_ -> applyFlagChanges(ctx, changes));
        }

        storeModseqBaseline(ctx, serverHighestModseq);
    }

    /**
     * Applies what the QRESYNC SELECT already reported (RFC 7162 §3.2.5): the
     * {@code VANISHED (EARLIER)} UIDs as deletions, the FETCH half as flag updates.
     * Ends by storing the folder's new HIGHESTMODSEQ, which is where the next
     * SELECT resumes from.
     * <p>
     * This replaces <b>both</b> per-cycle commands the CONDSTORE path needs — the
     * {@code CHANGEDSINCE} flag fetch and the {@code UID FETCH 1:* (UID)}
     * enumeration — because the server answered both questions while selecting the
     * mailbox. What it does not replace is the hole scan; see
     * {@link #cleanupDeletedViaUidEnumerationIfDue}.
     * <p>
     * MODSEQ is persisted <em>after</em> the events are applied, never before: a
     * crash in between must re-report them on the next cycle rather than skip them.
     * Both halves are idempotent, so re-reporting costs nothing.
     */
    public void applyResyncEvents(FolderSyncContext ctx, List<MailEvent> events) {
        List<long[]> vanished = new ArrayList<>();
        List<FlagChange> changes = new ArrayList<>();

        for (MailEvent event : events) {
            switch (event) {
                case MessageVanishedEvent vanishedEvent -> vanished.add(vanishedEvent.getUIDs());
                case MessageChangedEvent changedEvent -> {
                    FlagChange change = toFlagChange(ctx, changedEvent);
                    if (change != null) {
                        changes.add(change);
                    }
                }
                default -> log.debug("{} Ignoring {} from the QRESYNC SELECT of folder {}.", LogCategory.SYNC,
                        event.getClass().getSimpleName(), ctx.folderName());
            }
        }

        deleteVanished(ctx, vanished);

        if (!changes.isEmpty()) {
            log.debug("{} {} flag change(s) reported by the QRESYNC SELECT of folder {}.", LogCategory.SYNC,
                    changes.size(), ctx.folderName());
            transactionTemplate.executeWithoutResult(_ -> applyFlagChanges(ctx, changes));
        }

        persistHighestModseq(ctx);
    }

    /**
     * The full UID enumeration, but only when it is due again — the QRESYNC
     * companion of {@link #cleanupDeletedViaUidEnumeration}, whose deletion half a
     * QRESYNC server reports by itself.
     *
     * @return server-only UIDs to re-download when the scan ran, empty when it was
     *         skipped as not due. The two are indistinguishable to the caller on
     *         purpose: "no holes" and "did not look" both mean nothing to
     *         re-download in this cycle.
     */
    public List<Long> cleanupDeletedViaUidEnumerationIfDue(FolderSyncContext ctx) throws MessagingException {
        if (!enumerationSchedule.isDue(ctx.getAccountId(), ctx.folderName())) {
            return List.of();
        }
        return cleanupDeletedViaUidEnumeration(ctx);
    }

    /**
     * Reads UID and flags out of one FETCH response that the QRESYNC SELECT
     * produced. The UID comes from the folder rather than the message because
     * {@code IMAPMessage.getUID()} is protected; the value is already in the
     * message (a QRESYNC FETCH always carries UID), so this is a lookup, not a
     * round trip.
     */
    private static @Nullable FlagChange toFlagChange(FolderSyncContext ctx, MessageChangedEvent event) {
        if (event.getMessageChangeType() != MessageChangedEvent.FLAGS_CHANGED) {
            return null;
        }
        Message message = event.getMessage();
        try {
            long uid = ctx.uidFolder().getUID(message);
            return new FlagChange(uid, message.isSet(Flags.Flag.SEEN), message.isSet(Flags.Flag.FLAGGED),
                    message.isSet(Flags.Flag.ANSWERED));
        } catch (MessagingException e) {
            /*
             * Benign, and the same trade as the batched path above: a change we could not
             * read is a flag update skipped for one message. MODSEQ advances anyway, so
             * this one is not retried — the next real change to that message brings its
             * flags along.
             */
            log.warn("{} Unable to read a QRESYNC flag change in folder {}, update skipped.", LogCategory.SYNC,
                    ctx.folderName(), e);
            return null;
        }
    }

    /**
     * Deletes the local rows among the vanished UIDs, one batch at a time.
     * <p>
     * What the server names is bounded only by {@link BoundedImapProtocol}, at a
     * million UIDs — more than the folder holds even on an honest server: a
     * VANISHED set covers the UID <em>range</em> the client asked about, not the
     * rows it holds inside it, so a mailbox whose older mail was purged server-side
     * names far more UIDs than the client ever had. So neither side is materialized
     * (IMAP/SMTP audit B1-3). The server's UIDs stream into batches of the
     * configured sync size, each deleted as it fills, and the folder's own UIDs are
     * never read: a batch that names rows the folder does not hold simply deletes
     * nothing. What is read is the two ends of the local range, which the index
     * answers. A UID outside them cannot be a local row, so dropping those costs a
     * comparison instead of a statement — which is what a server that ignores the
     * known-UID range (RFC 7162 says only "should") would otherwise buy itself.
     */
    private void deleteVanished(FolderSyncContext ctx, List<long[]> reported) {
        if (reported.isEmpty()) {
            return;
        }
        Long localMin = messageRepository.findMinUid(ctx.getAccountId(), ctx.folderName());
        Long localMax = messageRepository.findMaxUid(ctx.getAccountId(), ctx.folderName());
        if (localMin == null || localMax == null) {
            return;
        }
        long min = localMin;
        long max = localMax;
        log.debug("{} {} UID(s) reported as vanished in folder {} (QRESYNC); deleting those within {}-{}.",
                LogCategory.SYNC, reported.stream().mapToLong(uids -> uids.length).sum(), ctx.folderName(), min, max);
        reported.stream().flatMapToLong(Arrays::stream).filter(uid -> uid >= min && uid <= max).boxed()
                .gather(Gatherers.windowFixed(mailProps.sync().batchSize()))
                .forEach(batch -> transactionTemplate.executeWithoutResult(_ -> ctx.changedMessages()
                        .addAndGet(messageRepository.deleteAllByAccountIdAndFolderNameAndUidIn(ctx.getAccountId(),
                                ctx.folderName(), batch))));
    }

    /**
     * Stores the HIGHESTMODSEQ the SELECT reported, so the next cycle resumes from
     * it.
     */
    private void persistHighestModseq(FolderSyncContext ctx) {
        if (!(ctx.folder() instanceof IMAPFolder imapFolder)) {
            return;
        }
        long highestModseq;
        try {
            highestModseq = imapFolder.getHighestModSeq();
        } catch (MessagingException e) {
            log.warn(
                    "{} Could not read HIGHESTMODSEQ of folder {} after a QRESYNC SELECT; "
                            + "the next cycle will resync from the stored value.",
                    LogCategory.SYNC, ctx.folderName(), e);
            return;
        }
        storeModseqBaseline(ctx, highestModseq);
    }

    /**
     * Makes {@code highestModseq} the MODSEQ the folder's next cycle resumes from —
     * when it is one. A server that reported none gives -1 here, and that leaves
     * the stored value alone: the next cycle then asks from the older MODSEQ, which
     * is redundant rather than wrong, or sweeps again when there was none. Storing
     * the -1 is what used to strand a folder; see
     * {@link org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity#getModseqBaseline()}.
     */
    private void storeModseqBaseline(FolderSyncContext ctx, long highestModseq) {
        if (highestModseq <= 0) {
            log.debug("{} Folder {} reported no HIGHESTMODSEQ; keeping MODSEQ baseline {}.", LogCategory.SYNC,
                    ctx.folderName(), ctx.syncState().getModseqBaseline());
            return;
        }
        Long syncStateId = ctx.syncState().getId();
        transactionTemplate
                .executeWithoutResult(_ -> syncStateService.updateLastKnownModseq(syncStateId, highestModseq));
        ctx.syncState().setLastKnownModseq(highestModseq);
    }

    /**
     * Fallback path for servers without CONDSTORE — enumerate local UIDs and fetch
     * flags in batched ranges. O(folder size) every cycle, but works on any IMAP
     * server.
     * <p>
     * The server's flags win, except one the user changed that the server has not
     * stored yet: {@code MessageRepository.updateFlagsIfChanged} leaves that one
     * alone (#1063). This path reports every flag on every cycle, so without that a
     * write that failed was undone by the next cycle.
     */
    public void syncMessageFlagsBatched(FolderSyncContext ctx) throws MessagingException {
        int batchSize = mailProps.sync().batchSize();
        List<Long> localUids = messageRepository.findUidsByAccountAndFolder(ctx.getAccountId(), ctx.folderName());
        if (localUids.isEmpty())
            return;

        List<List<Long>> batches = localUids.stream().gather(Gatherers.windowFixed(batchSize)).toList();

        for (List<Long> batch : batches) {
            FetchProfile fp = new FetchProfile();
            fp.add(FetchProfile.Item.FLAGS);

            Message[] serverMessages = ctx.uidFolder().getMessagesByUID(batch.getFirst(), batch.getLast());
            ctx.folder().fetch(serverMessages, fp);

            Map<Long, Message> serverMap = new HashMap<>();
            for (Message m : serverMessages) {
                try {
                    serverMap.put(ctx.uidFolder().getUID(m), m);
                } catch (MessagingException e) {
                    /*
                     * Benign: a missing UID in the map = skipped flag update for this message. The
                     * next sync cycle will pick it up, no data loss.
                     */
                    log.warn("{} Unable to obtain UID of a server message in folder {}, flag update skipped.",
                            LogCategory.SYNC, ctx.folderName(), e);
                }
            }
            List<FlagChange> flags = readFlags(batch, serverMap);
            if (!flags.isEmpty()) {
                transactionTemplate.executeWithoutResult(_ -> applyFlagChanges(ctx, flags));
            }
        }
    }

    private void applyFlagChanges(FolderSyncContext ctx, List<ImapCondstoreCommands.FlagChange> changes) {
        for (ImapCondstoreCommands.FlagChange c : changes) {
            ctx.changedMessages().addAndGet(messageRepository.updateFlagsIfChanged(ctx.getAccountId(), ctx.folderName(),
                    c.uid(), c.seen(), c.flagged(), c.answered()));
        }
    }

    /**
     * The flags the server reported for the batch, read out of the messages before
     * the transaction that stores them. For a message the batch FETCH brought no
     * flags for, {@code isSet} asks the server, and a transaction holds the
     * database's write lock from its beginning (docs/CONCURRENCY.md, rule 3).
     */
    private static List<FlagChange> readFlags(List<Long> uids, Map<Long, Message> serverMap) {
        List<FlagChange> flags = new ArrayList<>();
        for (Long uid : uids) {
            Message serverMsg = serverMap.get(uid);
            if (serverMsg != null) {
                try {
                    flags.add(new FlagChange(uid, serverMsg.isSet(Flags.Flag.SEEN), serverMsg.isSet(Flags.Flag.FLAGGED),
                            serverMsg.isSet(Flags.Flag.ANSWERED)));
                } catch (MessagingException e) {
                    log.warn("{} Error reading flags for UID {}: {}", LogCategory.SYNC, uid, e.getMessage());
                }
            }
        }
        return flags;
    }

    /**
     * Detects deleted messages with a lightweight {@code UID FETCH 1:* (UID)}. The
     * server returns only UIDs (no metadata); the client compares them against the
     * local DB and removes anything that is missing on the server.
     * <p>
     * The deletion half of this is what a QRESYNC server reports by itself — see
     * {@link #applyResyncEvents} — so on those servers this runs on the slow
     * cadence of {@link UidEnumerationSchedule} rather than every cycle. It stays
     * the every-cycle path for CONDSTORE-only servers, which have no VANISHED to
     * offer.
     * <p>
     * The same UID set that detects server-side deletions also reveals the reverse:
     * server-only UIDs sitting in a hole of the mirrored window. Those are returned
     * (never fetched here) so the caller can re-download them — see
     * {@link #detectServerOnlyHolesInWindow} and
     * {@code MessageDownloader.reconcileServerOnlyUids}.
     *
     * @return server-only UIDs inside the mirrored window that the caller should
     *         re-download; empty when the mirror is contiguous
     */
    public List<Long> cleanupDeletedViaUidEnumeration(FolderSyncContext ctx) throws MessagingException {
        if (!(ctx.folder() instanceof IMAPFolder imapFolder)) {
            log.warn("{} Cleanup requires IMAPFolder, falling back to legacy path ({}).", LogCategory.SYNC,
                    ctx.folderName());
            return cleanupDeletedInWindow(ctx);
        }

        List<Long> localUids = messageRepository.findUidsByAccountAndFolder(ctx.getAccountId(), ctx.folderName());
        if (localUids.isEmpty()) {
            enumerationSchedule.markRan(ctx.getAccountId(), ctx.folderName());
            return List.of();
        }

        Set<Long> serverUids = ImapCondstoreCommands.fetchAllServerUids(imapFolder);

        List<Long> toDelete = localUids.stream().filter(uid -> !serverUids.contains(uid)).toList();
        if (!toDelete.isEmpty()) {
            log.debug("{} Deleting {} messages no longer on the server in folder {} (UID enumeration).",
                    LogCategory.SYNC, toDelete.size(), ctx.folderName());
            transactionTemplate.executeWithoutResult(_ -> ctx.changedMessages().addAndGet(messageRepository
                    .deleteAllByAccountIdAndFolderNameAndUidIn(ctx.getAccountId(), ctx.folderName(), toDelete)));
        }

        /*
         * Marked here rather than on entry: a scan that died on the IMAP fetch has not
         * happened, and letting it count would leave the folder's holes unlooked-for
         * for a whole interval on the strength of a failed attempt — including on the
         * cycle's own retry, which reconnects and runs this again.
         */
        enumerationSchedule.markRan(ctx.getAccountId(), ctx.folderName());
        return detectServerOnlyHolesInWindow(localUids, serverUids, ctx.syncState().getLastKnownUid());
    }

    /**
     * Legacy fallback for servers where UID enumeration via raw command is not
     * available either (e.g. non-Angus IMAPFolder implementations). Compares local
     * UIDs with the server range-fetched metadata.
     * <p>
     * Here the server UID set is fetched from the oldest local row up to the
     * forward cursor, so every server-only UID it reveals belongs to the mirrored
     * window — same reconciliation contract as
     * {@link #cleanupDeletedViaUidEnumeration}.
     *
     * @return server-only UIDs inside the mirrored window that the caller should
     *         re-download; empty when the mirror is contiguous (or when the
     *         fail-safe aborts this cycle)
     */
    public List<Long> cleanupDeletedInWindow(FolderSyncContext ctx) throws MessagingException {
        List<Long> localUids = messageRepository.findUidsByAccountAndFolder(ctx.getAccountId(), ctx.folderName());
        if (localUids.isEmpty())
            return List.of();

        Message[] serverMessages = ctx.uidFolder().getMessagesByUID(localUids.getFirst(),
                Math.max(localUids.getLast(), ctx.syncState().getLastKnownUid()));

        Set<Long> serverUids = new HashSet<>();
        for (Message m : serverMessages) {
            try {
                serverUids.add(ctx.uidFolder().getUID(m));
            } catch (MessagingException e) {
                /*
                 * Fail-safe: if we cannot obtain the UID of even a single server message we
                 * cannot safely determine what is missing on the server — a UID absent from
                 * serverUids would incorrectly mark the local message as deleted and the
                 * cleanup would drop it even though it still exists on the server. The same
                 * unreliable set would also fabricate phantom "holes" and trigger needless
                 * re-downloads. Skip the whole window in this cycle; the next cycle will retry.
                 */
                log.warn(
                        "{} Unable to obtain UID of a server message in folder {} — "
                                + "skipping cleanup deletion in this cycle (fail-safe).",
                        LogCategory.SYNC, ctx.folderName(), e);
                return List.of();
            }
        }

        List<Long> toDelete = localUids.stream().filter(uid -> !serverUids.contains(uid)).toList();

        if (!toDelete.isEmpty()) {
            log.debug("{} Deleting {} messages no longer on the server in folder {}", LogCategory.SYNC, toDelete.size(),
                    ctx.folderName());
            transactionTemplate.executeWithoutResult(_ -> ctx.changedMessages().addAndGet(messageRepository
                    .deleteAllByAccountIdAndFolderNameAndUidIn(ctx.getAccountId(), ctx.folderName(), toDelete)));
        }

        return detectServerOnlyHolesInWindow(localUids, serverUids, ctx.syncState().getLastKnownUid());
    }

    /**
     * Server-only UIDs above the oldest local row and not above {@code cursor}, the
     * highest UID the forward sync has passed, that have no local row — structural
     * holes the caller re-downloads (see
     * {@code MessageDownloader.reconcileServerOnlyUids}). A message stuck in such a
     * hole is otherwise invisible forever: forward sync only fetches UIDs above
     * {@code lastKnownUid}, this cleanup only deletes, and page-0 backfill assumes
     * the missing run is the oldest tail — but the folder unread badge still counts
     * it (it reads the server STATUS UNSEEN), so the folder can read "1 unread"
     * with nothing to show.
     * <p>
     * Bounded on both sides on purpose. Server UIDs BELOW the window are the
     * not-yet-backfilled older tail, served on demand by lazy page fetch — treating
     * them as holes would re-download the whole mailbox every sync cycle. UIDs
     * above the cursor are new mail, which only the forward sync may bring, as it
     * alone announces it. Between the newest local row and the cursor a message was
     * passed and never stored: up to v0.2.3 one with an address the mail library
     * refuses, and as the newest of its folder it stayed missing until a newer one
     * came.
     * <p>
     * {@code localUids} is ascending ({@code findUidsByAccountAndFolder} orders by
     * uid), so first = min and last = max.
     */
    private static List<Long> detectServerOnlyHolesInWindow(List<Long> localUids, Set<Long> serverUids, long cursor) {
        long minLocal = localUids.getFirst();
        long top = Math.max(localUids.getLast(), cursor);
        Set<Long> localSet = Set.copyOf(localUids);
        return serverUids.stream().filter(uid -> uid > minLocal && uid <= top && !localSet.contains(uid)).sorted()
                .toList();
    }
}
