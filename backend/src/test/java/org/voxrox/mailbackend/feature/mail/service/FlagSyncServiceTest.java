package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.UIDFolder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.config.mail.SyncProperties;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;

/**
 * Unit tests for {@link FlagSyncService}.
 *
 * Mocks: - {@link Folder}, {@link UIDFolder}, {@link Message} (jakarta.mail
 * interfaces — Mockito can handle them) - {@link MessageRepository},
 * {@link SyncStateService}, {@link MailboxMaintenanceService} -
 * {@link TransactionTemplate} via an anonymous subclass that calls the lambda
 * inline.
 *
 * Covers: - handleUidValidity: no local state (first run) -> stores the server
 * one - handleUidValidity: match -> passes - handleUidValidity: mismatch ->
 * CRITICAL: clearLocalCache + reset lastKnownUid + store the new validity,
 * returns false - syncMessageFlagsBatched: empty local set -> no-op -
 * syncMessageFlagsBatched: batching by batch-size - the flags of a batch: flag
 * change -> updateFlagsIfChanged is called - the flags of a batch: missing
 * server msg for uid -> skip (must not throw) - the flags of a batch:
 * MessagingException while reading flags -> log, continue -
 * cleanupDeletedInWindow: empty local set -> no-op - cleanupDeletedInWindow:
 * deleted UIDs -> delete - cleanupDeletedInWindow: everything still exists ->
 * no delete.
 */
@ExtendWith(MockitoExtension.class)
class FlagSyncServiceTest {

    private static final Long ACCOUNT_ID = 42L;
    private static final String FOLDER = "INBOX";

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private SyncStateService syncStateService;

    @Mock
    private MailboxMaintenanceService maintenanceService;

    @Mock
    private UidEnumerationSchedule enumerationSchedule;

    @Mock
    private Folder folder;

    @Mock
    private UIDFolder uidFolder;

    private FlagSyncService service;
    private FolderSyncStateEntity syncState;
    /** The highest UID the forward sync has passed. */
    private static final long CURSOR = 100L;
    private FolderSyncContext ctx;

    /**
     * Inline TransactionTemplate — the lambda is invoked synchronously without a
     * real transaction.
     */
    private static TransactionTemplate inlineTransactionTemplate() {
        return new TransactionTemplate() {
            @Override
            public void executeWithoutResult(
                    java.util.function.Consumer<org.springframework.transaction.TransactionStatus> action) {
                action.accept(null);
            }

            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
    }

    private MailClientProperties propsWithBatchSize(int batchSize) {
        SyncProperties sync = new SyncProperties(100, batchSize, java.time.Duration.ofMinutes(5),
                java.time.Duration.ofSeconds(10), 50, 30, 300, 4, 256, 200, java.time.Duration.ofMinutes(30),
                java.time.Duration.ofSeconds(30), java.time.Duration.ofHours(1), 500);
        // FlagSyncService reads only mailProps.sync().batchSize() — imap/smtp are
        // not needed, we pass null. Validation does not run in a unit test.
        return new MailClientProperties(null, null, sync, null);
    }

    private static final Long SYNC_STATE_ID = 555L;

    @BeforeEach
    void setUp() {
        service = new FlagSyncService(messageRepository, syncStateService, maintenanceService,
                inlineTransactionTemplate(), propsWithBatchSize(2), enumerationSchedule);

        AccountEntity account = new AccountEntity();
        account.setId(ACCOUNT_ID);

        syncState = spy(new FolderSyncStateEntity());
        // The ID on the entity is read-only (no setter) — we stub the getter so
        // the dedicated UPDATE queries (updateUidValidity, resetForUidValidityChange)
        // see a concrete ID. lenient() — only the handleUidValidity branch reads
        // the getter, other nested groups do not invoke it.
        lenient().when(syncState.getId()).thenReturn(SYNC_STATE_ID);
        syncState.setLastKnownUid(CURSOR);

        ctx = new FolderSyncContext(account, FOLDER, folder, uidFolder, syncState);
    }

    @Nested
    @DisplayName("handleUidValidity")
    class HandleUidValidity {

        @Test
        void firstSyncWithNoLocalValidityShouldStoreServerValidity() throws Exception {
            when(uidFolder.getUIDValidity()).thenReturn(123456L);
            syncState.setUidValidity(null);

            boolean ok = service.handleUidValidity(ctx);

            assertThat(ok).isTrue();
            assertThat(syncState.getUidValidity()).isEqualTo(123456L);
            assertThat(syncState.getLastKnownUid()).isEqualTo(100L); // unchanged
            verify(syncStateService).updateUidValidity(SYNC_STATE_ID, 123456L);
            verify(maintenanceService, never()).clearLocalCache(anyLong(), anyString());
        }

        @Test
        void matchingValidityShouldPassWithoutDbWrite() throws Exception {
            // No-change branch — no UPDATE, no save. This avoids an unnecessary
            // version bump and an optimistic-lock conflict in later steps of the
            // cycle (saveMessagesBatchAtomic / lastSyncAt).
            when(uidFolder.getUIDValidity()).thenReturn(123456L);
            syncState.setUidValidity(123456L);

            boolean ok = service.handleUidValidity(ctx);

            assertThat(ok).isTrue();
            assertThat(syncState.getLastKnownUid()).isEqualTo(100L);
            verify(maintenanceService, never()).clearLocalCache(anyLong(), anyString());
            verifyNoInteractions(syncStateService);
        }

        @Test
        void changedValidityMustResetLocalCache() throws Exception {
            // CRITICAL: UIDValidity change = the server renumbered all UIDs. If we did
            // not clear the cache, the local DB would reference non-existing / foreign
            // messages.
            when(uidFolder.getUIDValidity()).thenReturn(999999L);
            syncState.setUidValidity(123456L);
            syncState.setLastKnownModseq(42L);
            syncState.setLastSyncAt(LocalDateTime.now());

            boolean ok = service.handleUidValidity(ctx);

            assertThat(ok).isFalse(); // sync must be interrupted
            assertThat(syncState.getLastKnownUid()).isEqualTo(0L); // reset (in-memory mirror)
            assertThat(syncState.getUidValidity()).isEqualTo(999999L); // new validity (in-memory mirror)
            assertThat(syncState.getLastKnownModseq()).isNull(); // modseq is reset as well
            // ...and the completed cycle, so the rebuilt window is not mail that arrived
            assertThat(syncState.getLastSyncAt()).isNull();
            assertThat(MessageDownloader.takesInitialWindow(syncState)).isTrue();
            verify(maintenanceService).clearLocalCache(ACCOUNT_ID, FOLDER);
            verify(syncStateService).resetForUidValidityChange(SYNC_STATE_ID, 999999L);
        }
    }

    @Nested
    @DisplayName("CONDSTORE flag sync — early return + fallback")
    class CondstoreEarlyReturnAndFallback {

        @Test
        @DisplayName("First CONDSTORE cycle (no baseline) -> bounded local sweep, never CHANGEDSINCE 0")
        void firstCondstoreCycleUsesBoundedSweepInsteadOfFullFolderFetch() throws Exception {
            // CHANGEDSINCE 0 would stream the flags of EVERY message in the server
            // folder while we mirror only a window — the first cycle must instead
            // sweep the local UIDs and just record the HIGHESTMODSEQ baseline.
            org.eclipse.angus.mail.imap.IMAPFolder imapFolder = org.mockito.Mockito
                    .mock(org.eclipse.angus.mail.imap.IMAPFolder.class);
            when(imapFolder.getHighestModSeq()).thenReturn(77L);
            syncState.setLastKnownModseq(null);
            FolderSyncContext imapCtx = new FolderSyncContext(ctx.account(), FOLDER, imapFolder, uidFolder, syncState);
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of());

            service.syncMessageFlagsCondstore(imapCtx);

            verify(imapFolder, never()).doCommand(any());
            verify(syncStateService).updateLastKnownModseq(SYNC_STATE_ID, 77L);
            assertThat(syncState.getLastKnownModseq()).isEqualTo(77L);
        }

        private FolderSyncContext imapCtxReporting(long highestModseq) throws MessagingException {
            org.eclipse.angus.mail.imap.IMAPFolder imapFolder = org.mockito.Mockito
                    .mock(org.eclipse.angus.mail.imap.IMAPFolder.class);
            when(imapFolder.getHighestModSeq()).thenReturn(highestModseq);
            return new FolderSyncContext(ctx.account(), FOLDER, imapFolder, uidFolder, syncState);
        }

        /**
         * -1 is Angus for "the SELECT reported no HIGHESTMODSEQ" — Dovecot's answer to
         * a folder opened without CONDSTORE. Stored, it became the MODSEQ the next
         * QRESYNC SELECT resumed from, which the server rejects.
         */
        @Test
        @DisplayName("No HIGHESTMODSEQ reported -> the sweep still runs, and -1 is not stored as a baseline")
        void absentHighestModseqIsNotStoredAsBaseline() throws Exception {
            FolderSyncContext imapCtx = imapCtxReporting(-1L);
            syncState.setLastKnownModseq(null);
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of());

            service.syncMessageFlagsCondstore(imapCtx);

            verify(messageRepository).findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER);
            verify(syncStateService, never()).updateLastKnownModseq(anyLong(), anyLong());
            assertThat(syncState.getLastKnownModseq()).isNull();
        }

        /**
         * A -1 an earlier build stored is no baseline. Read as one, it equalled the -1
         * a plain SELECT reports, so the cycle concluded nothing had changed and missed
         * every flag another client set, for as long as the row lived.
         */
        @Test
        @DisplayName("A stored -1 is no baseline -> the folder is swept and gets a real one")
        void storedMinusOneIsReplacedByARealBaseline() throws Exception {
            FolderSyncContext imapCtx = imapCtxReporting(77L);
            syncState.setLastKnownModseq(-1L);
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of());

            service.syncMessageFlagsCondstore(imapCtx);

            verify((org.eclipse.angus.mail.imap.IMAPFolder) imapCtx.folder(), never()).doCommand(any());
            verify(messageRepository).findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER);
            verify(syncStateService).updateLastKnownModseq(SYNC_STATE_ID, 77L);
            assertThat(syncState.getLastKnownModseq()).isEqualTo(77L);
        }

        /**
         * With a baseline in hand, a SELECT that reported none still leaves the
         * CHANGEDSINCE fetch valid; what it cannot supply is the next baseline, so the
         * old one stays and the next cycle asks again from there.
         */
        @Test
        @DisplayName("No HIGHESTMODSEQ reported over a real baseline -> CHANGEDSINCE runs, baseline kept")
        void absentHighestModseqKeepsTheExistingBaseline() throws Exception {
            FolderSyncContext imapCtx = imapCtxReporting(-1L);
            org.eclipse.angus.mail.imap.IMAPFolder imapFolder = (org.eclipse.angus.mail.imap.IMAPFolder) imapCtx
                    .folder();
            when(imapFolder.doCommand(any())).thenReturn(List.of());
            syncState.setLastKnownModseq(50L);

            service.syncMessageFlagsCondstore(imapCtx);

            verify(imapFolder).doCommand(any());
            verify(syncStateService, never()).updateLastKnownModseq(anyLong(), anyLong());
            assertThat(syncState.getLastKnownModseq()).isEqualTo(50L);
        }

        @Test
        @DisplayName("Non-IMAPFolder ctx -> fall back to full sweep (syncMessageFlagsBatched)")
        void nonImapFolderFallsBackToBatched() throws Exception {
            // The folder mock is not an IMAPFolder, so it should hit the fallback branch.
            // Empty localUids skips further fetch logic — enough to cover the fallback.
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of());

            service.syncMessageFlagsCondstore(ctx);

            verify(messageRepository).findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER);
            verify(messageRepository, never()).updateFlagsIfChanged(anyLong(), anyString(), anyLong(),
                    org.mockito.ArgumentMatchers.anyBoolean(), org.mockito.ArgumentMatchers.anyBoolean(),
                    org.mockito.ArgumentMatchers.anyBoolean());
        }
    }

    @Nested
    @DisplayName("Cleanup deleted — UID enumeration fallback")
    class CleanupFallback {

        @Test
        @DisplayName("Non-IMAPFolder ctx -> fall back to cleanupDeletedInWindow (legacy)")
        void nonImapFolderFallsBackToLegacyCleanup() throws Exception {
            // Same fallback pattern as for flag sync.
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of());

            service.cleanupDeletedViaUidEnumeration(ctx);

            verify(messageRepository).findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER);
        }
    }

    /**
     * The UID-enumeration path is the one a server that advertises CONDSTORE takes:
     * {@code MailSyncService} routes it through
     * {@link FlagSyncService#cleanupDeletedViaUidEnumeration} on every cycle, and a
     * QRESYNC server whenever the enumeration is due. Which servers those are is
     * read at runtime and not written down here (see {@link ImapCapabilities}).
     * Unlike the window fallback (whose server set is range-fetched over
     * {@code [min, max]} and is interior by construction), here
     * {@code fetchAllServerUids} returns the WHOLE server UID set — so the interior
     * restriction has to actively drop the below-window backfill tail. GreenMail
     * does not advertise CONDSTORE, so the GreenMail sync ITs exercise only the
     * fallback. {@code MailSyncQresyncDovecotIT} runs this path in its first cycle,
     * against Dovecot, on three messages that leave no tail below the window; these
     * cover the tail.
     */
    @Nested
    @DisplayName("Cleanup deleted — UID enumeration (IMAPFolder / CONDSTORE)")
    class CleanupEnumeration {

        private FolderSyncContext imapCtx;
        private org.eclipse.angus.mail.imap.IMAPFolder imapFolder;

        @BeforeEach
        void setUpImapFolder() {
            imapFolder = org.mockito.Mockito.mock(org.eclipse.angus.mail.imap.IMAPFolder.class);
            imapCtx = new FolderSyncContext(ctx.account(), FOLDER, imapFolder, uidFolder, syncState);
        }

        @Test
        @DisplayName("Only interior holes reported; below-window server UIDs (backfill tail) excluded")
        void reportsOnlyInteriorHolesFromFullServerSet() throws Exception {
            // Local mirror {10, 12}. The server's full UID set spans the whole
            // mailbox: 8 (below the window = not-yet-backfilled tail), 10, 11 (the
            // interior hole), 12. fetchAllServerUids returns whatever doCommand yields.
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 12L));
            when(imapFolder.doCommand(any())).thenReturn(java.util.Set.of(8L, 10L, 11L, 12L));

            List<Long> holes = service.cleanupDeletedViaUidEnumeration(imapCtx);

            // 8 is below min(local)=10 -> the backfill tail (served by lazy fetch), not
            // a hole; only the interior 11 is reconciled.
            assertThat(holes).containsExactly(11L);
            // Every local UID still exists on the server -> nothing deleted.
            verify(messageRepository, never()).deleteAllByAccountIdAndFolderNameAndUidIn(anyLong(), anyString(), any());
        }

        @Test
        @DisplayName("Same pass deletes server-removed UIDs and reports interior holes")
        void deletesAndReconcilesInOnePass() throws Exception {
            // Local {10, 11, 12, 15}; server {8, 10, 12, 13, 15}. 11 vanished on the
            // server (delete), 13 is a server-only interior hole (reconcile), 8 is the
            // below-window tail (ignored).
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER))
                    .thenReturn(List.of(10L, 11L, 12L, 15L));
            when(imapFolder.doCommand(any())).thenReturn(java.util.Set.of(8L, 10L, 12L, 13L, 15L));

            List<Long> holes = service.cleanupDeletedViaUidEnumeration(imapCtx);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
            verify(messageRepository).deleteAllByAccountIdAndFolderNameAndUidIn(eq(ACCOUNT_ID), eq(FOLDER),
                    captor.capture());
            assertThat(captor.getValue()).containsExactly(11L);
            assertThat(holes).containsExactly(13L);
        }
    }

    /**
     * The QRESYNC path, which no integration test can reach: GreenMail advertises
     * neither CONDSTORE nor QRESYNC, so a real SELECT never returns VANISHED here.
     * The events are therefore built the way Angus builds them — a
     * {@link org.eclipse.angus.mail.imap.MessageVanishedEvent} carrying raw UIDs
     * and a {@link jakarta.mail.event.MessageChangedEvent} carrying a message whose
     * UID the folder resolves.
     */
    @Nested
    @DisplayName("QRESYNC — applying what the SELECT reported")
    class ApplyResyncEvents {

        private FolderSyncContext imapCtx;
        private org.eclipse.angus.mail.imap.IMAPFolder imapFolder;

        @BeforeEach
        void setUpImapFolder() throws MessagingException {
            imapFolder = org.mockito.Mockito.mock(org.eclipse.angus.mail.imap.IMAPFolder.class);
            imapCtx = new FolderSyncContext(ctx.account(), FOLDER, imapFolder, uidFolder, syncState);
            // Every test here reaches persistHighestModseq; the one about a server that
            // reports none re-stubs this with -1.
            lenient().when(imapFolder.getHighestModSeq()).thenReturn(99L);
        }

        private org.eclipse.angus.mail.imap.MessageVanishedEvent vanished(long... uids) {
            return new org.eclipse.angus.mail.imap.MessageVanishedEvent(imapFolder, uids);
        }

        private void holdRange(long min, long max) {
            when(messageRepository.findMinUid(ACCOUNT_ID, FOLDER)).thenReturn(min);
            when(messageRepository.findMaxUid(ACCOUNT_ID, FOLDER)).thenReturn(max);
        }

        @Test
        @DisplayName("VANISHED UIDs are deleted")
        void vanishedUidsAreDeleted() {
            holdRange(10L, 12L);

            service.applyResyncEvents(imapCtx, List.of(vanished(11L, 12L)));

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
            verify(messageRepository).deleteAllByAccountIdAndFolderNameAndUidIn(eq(ACCOUNT_ID), eq(FOLDER),
                    captor.capture());
            assertThat(captor.getValue()).containsExactly(11L, 12L);
        }

        /**
         * A server can name more UIDs than one {@code IN} list should carry, so the
         * delete is chunked. batch-size is 2 in this fixture.
         */
        @Test
        @DisplayName("A vanished set larger than batch-size is deleted in batches")
        void vanishedUidsAreDeletedInBatches() {
            holdRange(11L, 13L);

            service.applyResyncEvents(imapCtx, List.of(vanished(11L, 12L, 13L)));

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
            verify(messageRepository, times(2)).deleteAllByAccountIdAndFolderNameAndUidIn(eq(ACCOUNT_ID), eq(FOLDER),
                    captor.capture());
            assertThat(captor.getAllValues()).containsExactly(List.of(11L, 12L), List.of(13L));
        }

        /**
         * A VANISHED set covers a UID range, and a hostile server need not keep even to
         * the one it was asked about (audit B1-3). What lies outside the local range
         * cannot be a local row, so it never costs a statement. batch-size is 2 in this
         * fixture.
         */
        @Test
        @DisplayName("UIDs outside the local range never reach the database, however many the server names")
        void uidsOutsideLocalRangeAreDropped() {
            holdRange(100L, 104L);
            long[] named = java.util.stream.LongStream.rangeClosed(1, 500_000).toArray();

            service.applyResyncEvents(imapCtx, List.of(vanished(named)));

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
            verify(messageRepository, times(3)).deleteAllByAccountIdAndFolderNameAndUidIn(eq(ACCOUNT_ID), eq(FOLDER),
                    captor.capture());
            assertThat(captor.getAllValues()).containsExactly(List.of(100L, 101L), List.of(102L, 103L), List.of(104L));
        }

        /**
         * The folder may hold far more rows than vanished. Reading all of them to
         * filter one deletion made every cycle that reported any cost as much as a full
         * UID listing, which is what QRESYNC exists to avoid.
         */
        @Test
        @DisplayName("The folder's own UIDs are not read to find the ones that vanished")
        void localUidsAreNotRead() {
            holdRange(1L, 800_000L);

            service.applyResyncEvents(imapCtx, List.of(vanished(123_456L)));

            verify(messageRepository, never()).findUidsByAccountAndFolder(anyLong(), anyString());
            verify(messageRepository).deleteAllByAccountIdAndFolderNameAndUidIn(ACCOUNT_ID, FOLDER, List.of(123_456L));
        }

        @Test
        @DisplayName("A vanished set wholly outside the local range deletes nothing")
        void vanishedSetOutsideLocalRangeDeletesNothing() {
            holdRange(1L, 2L);

            service.applyResyncEvents(imapCtx, List.of(vanished(7L, 8L)));

            verify(messageRepository, never()).deleteAllByAccountIdAndFolderNameAndUidIn(anyLong(), anyString(), any());
            verify(syncStateService).updateLastKnownModseq(SYNC_STATE_ID, 99L);
        }

        @Test
        @DisplayName("A vanished set for a folder without local rows deletes nothing")
        void vanishedSetForEmptyFolderDeletesNothing() {
            when(messageRepository.findMinUid(ACCOUNT_ID, FOLDER)).thenReturn(null);
            when(messageRepository.findMaxUid(ACCOUNT_ID, FOLDER)).thenReturn(null);

            service.applyResyncEvents(imapCtx, List.of(vanished(7L, 8L)));

            verify(messageRepository, never()).deleteAllByAccountIdAndFolderNameAndUidIn(anyLong(), anyString(), any());
            verify(syncStateService).updateLastKnownModseq(SYNC_STATE_ID, 99L);
        }

        @Test
        @DisplayName("A FETCH in the QRESYNC response updates the message's flags")
        void flagChangesAreApplied() throws Exception {
            Message m = mockMessage(true, false, true);
            when(uidFolder.getUID(m)).thenReturn(10L);

            service.applyResyncEvents(imapCtx, List.of(new jakarta.mail.event.MessageChangedEvent(imapFolder,
                    jakarta.mail.event.MessageChangedEvent.FLAGS_CHANGED, m)));

            verify(messageRepository).updateFlagsIfChanged(ACCOUNT_ID, FOLDER, 10L, true, false, true);
        }

        @Test
        @DisplayName("What the SELECT reported is counted: rows deleted and rows whose flags changed")
        void reportedChangesAreCounted() throws Exception {
            holdRange(10L, 12L);
            Message m = mockMessage(true, false, false);
            when(uidFolder.getUID(m)).thenReturn(10L);
            when(messageRepository.updateFlagsIfChanged(ACCOUNT_ID, FOLDER, 10L, true, false, false)).thenReturn(1);
            when(messageRepository.deleteAllByAccountIdAndFolderNameAndUidIn(ACCOUNT_ID, FOLDER, List.of(12L)))
                    .thenReturn(1);

            service.applyResyncEvents(imapCtx,
                    List.of(vanished(12L), new jakarta.mail.event.MessageChangedEvent(imapFolder,
                            jakarta.mail.event.MessageChangedEvent.FLAGS_CHANGED, m)));

            assertThat(imapCtx.changedMessages().get()).isEqualTo(2);
        }

        @Test
        @DisplayName("An ENVELOPE_CHANGED event carries no flags and is ignored")
        void envelopeChangeIsIgnored() {
            Message m = org.mockito.Mockito.mock(Message.class);

            service.applyResyncEvents(imapCtx, List.of(new jakarta.mail.event.MessageChangedEvent(imapFolder,
                    jakarta.mail.event.MessageChangedEvent.ENVELOPE_CHANGED, m)));

            verify(messageRepository, never()).updateFlagsIfChanged(anyLong(), anyString(), anyLong(),
                    any(boolean.class), any(boolean.class), any(boolean.class));
        }

        @Test
        @DisplayName("An unreadable flag change is skipped, not fatal")
        void unreadableFlagChangeIsSkipped() throws Exception {
            Message m = org.mockito.Mockito.mock(Message.class);
            when(uidFolder.getUID(m)).thenThrow(new MessagingException("no UID"));

            service.applyResyncEvents(imapCtx, List.of(new jakarta.mail.event.MessageChangedEvent(imapFolder,
                    jakarta.mail.event.MessageChangedEvent.FLAGS_CHANGED, m)));

            verify(messageRepository, never()).updateFlagsIfChanged(anyLong(), anyString(), anyLong(),
                    any(boolean.class), any(boolean.class), any(boolean.class));
            verify(syncStateService).updateLastKnownModseq(SYNC_STATE_ID, 99L);
        }

        /**
         * Order, not just occurrence: MODSEQ is the resume point of the next SELECT, so
         * storing it before the events are applied would let a crash in between skip
         * them for good. Applying first and storing after only costs a repeated
         * (idempotent) report.
         */
        @Test
        @DisplayName("HIGHESTMODSEQ is stored after the events are applied, never before")
        void highestModseqIsStoredLast() {
            holdRange(11L, 11L);

            service.applyResyncEvents(imapCtx, List.of(vanished(11L)));

            org.mockito.InOrder inOrder = org.mockito.Mockito.inOrder(messageRepository, syncStateService);
            inOrder.verify(messageRepository).deleteAllByAccountIdAndFolderNameAndUidIn(eq(ACCOUNT_ID), eq(FOLDER),
                    any());
            inOrder.verify(syncStateService).updateLastKnownModseq(SYNC_STATE_ID, 99L);
            assertThat(syncState.getLastKnownModseq()).isEqualTo(99L);
        }

        /**
         * -1 is what {@code getHighestModSeq()} returns when the server reported none.
         * Storing it would make the next SELECT ask to resync from a MODSEQ that never
         * existed; keeping the previous value only costs a redundant report.
         */
        @Test
        @DisplayName("A server reporting no HIGHESTMODSEQ leaves the stored value alone")
        void absentHighestModseqIsNotStored() throws Exception {
            when(imapFolder.getHighestModSeq()).thenReturn(-1L);
            syncState.setLastKnownModseq(50L);

            service.applyResyncEvents(imapCtx, List.of());

            verify(syncStateService, never()).updateLastKnownModseq(anyLong(), anyLong());
            assertThat(syncState.getLastKnownModseq()).isEqualTo(50L);
        }
    }

    /**
     * On a QRESYNC server the enumeration is no longer how deletions are found, so
     * it runs on {@link UidEnumerationSchedule}'s slow cadence — but it is still
     * the only thing that sees a server-only hole, so it must not be dropped.
     */
    @Nested
    @DisplayName("QRESYNC — hole scan cadence")
    class HoleScanCadence {

        private FolderSyncContext imapCtx;
        private org.eclipse.angus.mail.imap.IMAPFolder imapFolder;

        @BeforeEach
        void setUpImapFolder() {
            imapFolder = org.mockito.Mockito.mock(org.eclipse.angus.mail.imap.IMAPFolder.class);
            imapCtx = new FolderSyncContext(ctx.account(), FOLDER, imapFolder, uidFolder, syncState);
        }

        @Test
        @DisplayName("Not due -> no enumeration command, no DB read, no holes")
        void notDueSkipsTheEnumerationEntirely() throws Exception {
            when(enumerationSchedule.isDue(ACCOUNT_ID, FOLDER)).thenReturn(false);

            assertThat(service.cleanupDeletedViaUidEnumerationIfDue(imapCtx)).isEmpty();

            verify(imapFolder, never()).doCommand(any());
            verifyNoInteractions(messageRepository);
        }

        @Test
        @DisplayName("Due -> the enumeration runs and reports the interior hole")
        void dueRunsTheEnumeration() throws Exception {
            when(enumerationSchedule.isDue(ACCOUNT_ID, FOLDER)).thenReturn(true);
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 12L));
            when(imapFolder.doCommand(any())).thenReturn(java.util.Set.of(10L, 11L, 12L));

            assertThat(service.cleanupDeletedViaUidEnumerationIfDue(imapCtx)).containsExactly(11L);
            verify(enumerationSchedule).markRan(ACCOUNT_ID, FOLDER);
        }

        /**
         * A scan that died on the IMAP fetch has not happened. Counting it would leave
         * the folder's holes unlooked-for for a whole interval on the strength of a
         * failed attempt — including on the cycle's own retry, which reconnects and
         * calls this again.
         */
        @Test
        @DisplayName("A scan that fails mid-fetch does not count as having run")
        void failedEnumerationDoesNotMarkTheSchedule() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L));
            when(imapFolder.doCommand(any())).thenThrow(new MessagingException("connection reset"));

            assertThatThrownBy(() -> service.cleanupDeletedViaUidEnumeration(imapCtx))
                    .isInstanceOf(MessagingException.class);

            verify(enumerationSchedule, never()).markRan(anyLong(), anyString());
        }

        /**
         * The mark lives in the enumeration itself, not in the caller, so a cycle that
         * ran it for another reason — a CONDSTORE-only server, or a folder's first
         * cycle — also resets the clock instead of leaving a redundant scan queued
         * right behind it.
         */
        @Test
        @DisplayName("Every enumeration resets the schedule, including one nobody asked to throttle")
        void enumerationMarksTheSchedule() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of());

            service.cleanupDeletedViaUidEnumeration(imapCtx);

            verify(enumerationSchedule).markRan(ACCOUNT_ID, FOLDER);
        }
    }

    @Nested
    @DisplayName("syncMessageFlagsBatched")
    class SyncFlags {

        @Test
        void emptyLocalUidsShouldBeNoOp() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of());

            service.syncMessageFlagsBatched(ctx);

            verify(folder, never()).fetch(any(), any());
            verify(uidFolder, never()).getMessagesByUID(anyLong(), anyLong());
        }

        @Test
        void shouldBatchByConfiguredSize() throws Exception {
            // batch-size = 2, 5 UIDs -> 3 batches (2, 2, 1)
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER))
                    .thenReturn(List.of(10L, 11L, 12L, 13L, 14L));
            when(uidFolder.getMessagesByUID(anyLong(), anyLong())).thenReturn(new Message[0]);

            service.syncMessageFlagsBatched(ctx);

            // Folder.fetch called 3x (one per batch)
            verify(folder, times(3)).fetch(any(Message[].class), any(FetchProfile.class));
        }

        @Test
        void shouldUseFirstAndLastUidOfBatchAsRange() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 11L));
            when(uidFolder.getMessagesByUID(anyLong(), anyLong())).thenReturn(new Message[0]);

            service.syncMessageFlagsBatched(ctx);

            verify(uidFolder).getMessagesByUID(10L, 11L);
        }
    }

    @Nested
    @DisplayName("flag update semantics (via syncMessageFlagsBatched)")
    class ProcessFlags {

        @Test
        void shouldUpdateFlagsForMatchingUid() throws Exception {
            Message m = mockMessage(true, false, true);
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L));
            when(uidFolder.getMessagesByUID(10L, 10L)).thenReturn(new Message[]{m});
            when(uidFolder.getUID(m)).thenReturn(10L);

            service.syncMessageFlagsBatched(ctx);

            verify(messageRepository).updateFlagsIfChanged(ACCOUNT_ID, FOLDER, 10L, true, false, true);
        }

        @Test
        @DisplayName("Every flag is read before the transaction that stores them, which holds the write lock")
        void flagsShouldBeReadOutsideTheTransaction() throws Exception {
            AtomicBoolean inTransaction = new AtomicBoolean();
            TransactionTemplate marking = new TransactionTemplate() {
                @Override
                public void executeWithoutResult(
                        java.util.function.Consumer<org.springframework.transaction.TransactionStatus> action) {
                    inTransaction.set(true);
                    action.accept(null);
                    inTransaction.set(false);
                }
            };
            FlagSyncService marked = new FlagSyncService(messageRepository, syncStateService, maintenanceService,
                    marking, propsWithBatchSize(2), enumerationSchedule);
            List<Boolean> readInTransaction = new ArrayList<>();
            Message m = org.mockito.Mockito.mock(Message.class);
            when(m.isSet(any(Flags.Flag.class))).thenAnswer(_ -> {
                readInTransaction.add(inTransaction.get());
                return true;
            });
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L));
            when(uidFolder.getMessagesByUID(10L, 10L)).thenReturn(new Message[]{m});
            when(uidFolder.getUID(m)).thenReturn(10L);

            marked.syncMessageFlagsBatched(ctx);

            assertThat(readInTransaction).containsExactly(false, false, false);
            verify(messageRepository).updateFlagsIfChanged(ACCOUNT_ID, FOLDER, 10L, true, true, true);
        }

        @Test
        void missingServerMessageForUidShouldBeSkipped() throws Exception {
            // The server does not return a message for UID 99 -> absent from serverMap
            // -> skip (must not throw NPE or call the repo).
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(99L));
            when(uidFolder.getMessagesByUID(99L, 99L)).thenReturn(new Message[0]);

            service.syncMessageFlagsBatched(ctx);

            verify(messageRepository, never()).updateFlagsIfChanged(anyLong(), anyString(), anyLong(),
                    any(boolean.class), any(boolean.class), any(boolean.class));
        }

        @Test
        void messagingExceptionDuringFlagReadShouldBeSwallowed() throws Exception {
            Message m = org.mockito.Mockito.mock(Message.class);
            when(m.isSet(Flags.Flag.SEEN)).thenThrow(new MessagingException("flag read failed"));
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L));
            when(uidFolder.getMessagesByUID(10L, 10L)).thenReturn(new Message[]{m});
            when(uidFolder.getUID(m)).thenReturn(10L);

            // Must not throw — log + continue with the next UID.
            service.syncMessageFlagsBatched(ctx);

            verify(messageRepository, never()).updateFlagsIfChanged(anyLong(), anyString(), anyLong(),
                    any(boolean.class), any(boolean.class), any(boolean.class));
        }

        @Test
        void shouldProcessMultipleUidsIndependently() throws Exception {
            Message m1 = mockMessage(true, true, false);
            Message m2 = mockMessage(false, false, false);
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 11L));
            when(uidFolder.getMessagesByUID(10L, 11L)).thenReturn(new Message[]{m1, m2});
            when(uidFolder.getUID(m1)).thenReturn(10L);
            when(uidFolder.getUID(m2)).thenReturn(11L);

            service.syncMessageFlagsBatched(ctx);

            verify(messageRepository).updateFlagsIfChanged(ACCOUNT_ID, FOLDER, 10L, true, true, false);
            verify(messageRepository).updateFlagsIfChanged(ACCOUNT_ID, FOLDER, 11L, false, false, false);
        }

        /**
         * What the cycle reports to the client: a server without CONDSTORE has every
         * mirrored row asked about on every cycle, so counting the rows asked about
         * would make every quiet cycle look like a change.
         */
        @Test
        @DisplayName("Counts the rows whose flags changed, not the rows it asked about")
        void countsOnlyTheRowsThatChanged() throws Exception {
            Message m1 = mockMessage(true, false, false);
            Message m2 = mockMessage(false, false, false);
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 11L));
            when(uidFolder.getMessagesByUID(10L, 11L)).thenReturn(new Message[]{m1, m2});
            when(uidFolder.getUID(m1)).thenReturn(10L);
            when(uidFolder.getUID(m2)).thenReturn(11L);
            when(messageRepository.updateFlagsIfChanged(ACCOUNT_ID, FOLDER, 10L, true, false, false)).thenReturn(1);
            when(messageRepository.updateFlagsIfChanged(ACCOUNT_ID, FOLDER, 11L, false, false, false)).thenReturn(0);

            service.syncMessageFlagsBatched(ctx);

            assertThat(ctx.changedMessages().get()).isOne();
        }
    }

    @Nested
    @DisplayName("cleanupDeletedInWindow")
    class Cleanup {

        @Test
        void emptyLocalUidsShouldBeNoOp() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of());

            service.cleanupDeletedInWindow(ctx);

            verify(uidFolder, never()).getMessagesByUID(anyLong(), anyLong());
            verify(messageRepository, never()).deleteAllByAccountIdAndFolderNameAndUidIn(anyLong(), anyString(), any());
        }

        @Test
        void shouldDeleteUidsMissingOnServer() throws Exception {
            // Locally we have UIDs 10, 11, 12; the server returns only 10 and 12 -> delete
            // 11.
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 11L, 12L));

            Message m10 = mockMessageOnly();
            Message m12 = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m10, m12});
            when(uidFolder.getUID(m10)).thenReturn(10L);
            when(uidFolder.getUID(m12)).thenReturn(12L);

            service.cleanupDeletedInWindow(ctx);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<Long>> captor = ArgumentCaptor.forClass(List.class);
            verify(messageRepository).deleteAllByAccountIdAndFolderNameAndUidIn(eq(ACCOUNT_ID), eq(FOLDER),
                    captor.capture());
            assertThat(captor.getValue()).containsExactly(11L);
        }

        @Test
        @DisplayName("A message deleted on the server counts as a change to the folder's copy")
        void deletionsAreCounted() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 11L, 12L));
            Message m10 = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m10});
            when(uidFolder.getUID(m10)).thenReturn(10L);
            when(messageRepository.deleteAllByAccountIdAndFolderNameAndUidIn(ACCOUNT_ID, FOLDER, List.of(11L, 12L)))
                    .thenReturn(2);

            service.cleanupDeletedInWindow(ctx);

            assertThat(ctx.changedMessages().get()).isEqualTo(2);
        }

        @Test
        void shouldNotCallDeleteWhenAllUidsStillExist() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 11L));

            Message m10 = mockMessageOnly();
            Message m11 = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m10, m11});
            when(uidFolder.getUID(m10)).thenReturn(10L);
            when(uidFolder.getUID(m11)).thenReturn(11L);

            service.cleanupDeletedInWindow(ctx);

            verify(messageRepository, never()).deleteAllByAccountIdAndFolderNameAndUidIn(anyLong(), anyString(), any());
        }

        @Test
        void messagingExceptionDuringGetUidShouldSkipDeletionFailSafe() throws Exception {
            // Fail-safe: if MessagingException is thrown while reading the UID of a
            // server message, we cannot reliably determine what is missing on the
            // server. A missing UID in serverUids would erroneously mark the local
            // message as deleted and the cleanup would drop it even though it still
            // exists on the server. So we'd rather skip deleting in the whole window —
            // the next sync cycle will retry.
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 11L));

            Message m10 = mockMessageOnly();
            Message m11broken = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m10, m11broken});
            when(uidFolder.getUID(m10)).thenReturn(10L);
            when(uidFolder.getUID(m11broken)).thenThrow(new MessagingException("uid read failed"));

            List<Long> holes = service.cleanupDeletedInWindow(ctx);

            verify(messageRepository, never()).deleteAllByAccountIdAndFolderNameAndUidIn(anyLong(), anyString(), any());
            // The unreliable server set must not fabricate phantom holes either.
            assertThat(holes).isEmpty();
        }
    }

    @Nested
    @DisplayName("server-only hole detection (reconcile input)")
    class ServerOnlyHoles {

        @Test
        @DisplayName("Server-only UID inside the window is returned as a hole to reconcile")
        void interiorServerOnlyUidIsReportedAsHole() throws Exception {
            // Local mirror {10, 12}; the server still has 11 sitting in the gap. 11 is
            // invisible to the user (forward sync only fetches above lastKnownUid,
            // cleanup only deletes) -> it must be reported for re-download.
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 12L));

            Message m10 = mockMessageOnly();
            Message m11 = mockMessageOnly();
            Message m12 = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m10, m11, m12});
            when(uidFolder.getUID(m10)).thenReturn(10L);
            when(uidFolder.getUID(m11)).thenReturn(11L);
            when(uidFolder.getUID(m12)).thenReturn(12L);

            List<Long> holes = service.cleanupDeletedInWindow(ctx);

            assertThat(holes).containsExactly(11L);
            // Everything local still exists on the server -> nothing to delete.
            verify(messageRepository, never()).deleteAllByAccountIdAndFolderNameAndUidIn(anyLong(), anyString(), any());
        }

        @Test
        @DisplayName("Contiguous mirror -> no holes")
        void contiguousMirrorHasNoHoles() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 11L, 12L));

            Message m10 = mockMessageOnly();
            Message m11 = mockMessageOnly();
            Message m12 = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m10, m11, m12});
            when(uidFolder.getUID(m10)).thenReturn(10L);
            when(uidFolder.getUID(m11)).thenReturn(11L);
            when(uidFolder.getUID(m12)).thenReturn(12L);

            assertThat(service.cleanupDeletedInWindow(ctx)).isEmpty();
        }

        @Test
        @DisplayName("Server UID below the window is the backfill tail, not a hole")
        void serverUidBelowWindowIsNotAHole() throws Exception {
            // detectServerOnlyHolesInWindow is shared with the UID-enumeration path,
            // where the server set spans the whole mailbox. Only the interior qualifies:
            // a UID below min(local) is the not-yet-backfilled older tail served on
            // demand by lazy page fetch — re-downloading it here would pull the whole
            // mailbox every cycle.
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L, 12L));

            Message m8 = mockMessageOnly(); // below the window
            Message m10 = mockMessageOnly();
            Message m11 = mockMessageOnly(); // interior hole
            Message m12 = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m8, m10, m11, m12});
            when(uidFolder.getUID(m8)).thenReturn(8L);
            when(uidFolder.getUID(m10)).thenReturn(10L);
            when(uidFolder.getUID(m11)).thenReturn(11L);
            when(uidFolder.getUID(m12)).thenReturn(12L);

            // 8 is below min(local)=10 -> excluded; only the interior hole 11 remains.
            assertThat(service.cleanupDeletedInWindow(ctx)).containsExactly(11L);
            // 8 is server-only (not local), so it must not be deleted either.
            verify(messageRepository, never()).deleteAllByAccountIdAndFolderNameAndUidIn(anyLong(), anyString(), any());
        }

        @Test
        @DisplayName("A message the forward sync passed and never stored is a hole, also as the newest of the folder")
        void serverUidUpToTheCursorIsReportedAsHole() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L));

            Message m10 = mockMessageOnly();
            Message passed = mockMessageOnly();
            Message arrivedSince = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m10, passed, arrivedSince});
            when(uidFolder.getUID(m10)).thenReturn(10L);
            when(uidFolder.getUID(passed)).thenReturn(CURSOR);
            when(uidFolder.getUID(arrivedSince)).thenReturn(CURSOR + 1);

            // What came after the download is new mail. Brought here it would never be
            // announced, so it waits for the forward sync.
            assertThat(service.cleanupDeletedInWindow(ctx)).containsExactly(CURSOR);
        }

        @Test
        @DisplayName("A single local message has no interior -> no holes")
        void singleLocalMessageHasNoHoles() throws Exception {
            when(messageRepository.findUidsByAccountAndFolder(ACCOUNT_ID, FOLDER)).thenReturn(List.of(10L));

            Message m10 = mockMessageOnly();
            when(uidFolder.getMessagesByUID(10L, CURSOR)).thenReturn(new Message[]{m10});
            when(uidFolder.getUID(m10)).thenReturn(10L);

            assertThat(service.cleanupDeletedInWindow(ctx)).isEmpty();
        }
    }

    // ---- helpers ----

    private Message mockMessage(boolean seen, boolean flagged, boolean answered) throws MessagingException {
        Message m = org.mockito.Mockito.mock(Message.class);
        when(m.isSet(Flags.Flag.SEEN)).thenReturn(seen);
        when(m.isSet(Flags.Flag.FLAGGED)).thenReturn(flagged);
        when(m.isSet(Flags.Flag.ANSWERED)).thenReturn(answered);
        return m;
    }

    private Message mockMessageOnly() {
        return org.mockito.Mockito.mock(Message.class);
    }
}
