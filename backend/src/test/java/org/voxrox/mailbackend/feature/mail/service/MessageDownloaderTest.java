package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.UIDFolder;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.config.mail.SyncProperties;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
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

@ExtendWith(MockitoExtension.class)
class MessageDownloaderTest {

    private static final Long ACCOUNT_ID = 7L;
    private static final String FOLDER = "[Gmail]/All Mail";

    @Mock
    private MessageRepository messageRepository;
    @Mock
    private MessageFetcher messageFetcher;
    @Mock
    private SyncStateService syncStateService;
    @Mock
    private TransactionTemplate transactionTemplate;
    @Mock
    private MailClientProperties mailProps;
    @Mock
    private MessageMapper messageMapper;
    @Mock
    private ThreadingService threadingService;
    @Mock
    private CorrespondentService correspondentService;
    @Mock
    private PendingServerMoveRepository pendingMoves;
    @Mock
    private MessageProtectionRepository protections;
    @Mock
    private MessageReplyToRepository replyTos;
    @Mock
    private AwaitedAnswers awaitedAnswers;
    @Mock
    private Folder folder;
    @Mock
    private UIDFolder uidFolder;

    private final FolderEmptyingGuard emptyingGuard = new FolderEmptyingGuard();
    private RefusedMoves refusedMoves;
    private MessageDownloader downloader;
    private AccountEntity account;
    private FolderSyncStateEntity syncState;

    @BeforeEach
    void setUp() {
        refusedMoves = new RefusedMoves(pendingMoves);
        downloader = new MessageDownloader(messageRepository, messageFetcher, syncStateService, transactionTemplate,
                mailProps, messageMapper, threadingService, correspondentService, pendingMoves, protections, replyTos,
                emptyingGuard, refusedMoves, awaitedAnswers);

        account = new AccountEntity();
        account.setId(ACCOUNT_ID);
        syncState = new FolderSyncStateEntity(account, FOLDER);
        syncState.setUidValidity(1L);

        SyncProperties sync = new SyncProperties(100, 200, Duration.ofMinutes(5), Duration.ofSeconds(10), 50, 30, 300,
                4, 256, 200, Duration.ofMinutes(30), Duration.ofSeconds(30), java.time.Duration.ofHours(1), 500);
        // lenient — tests with an empty folder / no download never ask for sync
        // properties or the transaction template. Strict would flag them as unused.
        lenient().when(mailProps.sync()).thenReturn(sync);
        lenient().doAnswer(invocation -> {
            java.util.function.Consumer<org.springframework.transaction.TransactionStatus> callback = invocation
                    .getArgument(0);
            callback.accept(null);
            return null;
        }).when(transactionTemplate).executeWithoutResult(any());
    }

    @Nested
    @DisplayName("syncNewMessages — initial sync (lastKnownUid = 0)")
    class InitialSync {

        @Test
        @DisplayName("Downloads the last N messages by sequence numbers (not by UID window)")
        void downloadsLatestWindowBySequenceNumbers() throws Exception {
            Message message = stubSequenceDownload(1, 1, 1001L, 500L);

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isEqualTo(1);
            verify(folder).getMessages(1, 1);
            verify(syncStateService).updateLastKnownUid(syncState.getId(), 500L);
            verify(syncStateService).updateLastKnownUid(syncState.getId(), 1000L);
            assertThat(syncState.getLastKnownUid()).isEqualTo(1000L);
            verify(uidFolder, never()).getMessagesByUID(any(Long.class), any(Long.class));
            assertThat(message).isNotNull();
        }

        @Test
        @DisplayName("UID gap: UIDNEXT high, but messages have low UIDs — download proceeds via sequence numbers")
        void downloadsMessagesEvenWhenUidGapExceedsWindowSize() throws Exception {
            Message message = stubSequenceDownload(1, 1, 58871L, 42L);

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isEqualTo(1);
            verify(folder).getMessages(1, 1);
            verify(syncStateService).updateLastKnownUid(syncState.getId(), 42L);
            verify(syncStateService).updateLastKnownUid(syncState.getId(), 58870L);
            assertThat(syncState.getLastKnownUid()).isEqualTo(58870L);
            assertThat(message).isNotNull();
        }

        @Test
        @DisplayName("Large INBOX: from 250 messages download the last 100 (seq. 151..250)")
        void downloadsOnlyLastWindowFromLargeMailbox() throws Exception {
            when(uidFolder.getUIDNext()).thenReturn(1001L);
            when(folder.getMessageCount()).thenReturn(250);
            Message message = mock(Message.class);
            when(folder.getMessages(151, 250)).thenReturn(new Message[]{message});
            when(uidFolder.getUID(message)).thenReturn(1000L);
            FetchedMessage dto = fetchedMessage(1000L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto));
            when(messageMapper.toEntity(dto, account, FOLDER, syncState.getUidValidity()))
                    .thenReturn(new MessageEntity());

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isEqualTo(1);
            verify(folder).getMessages(151, 250);
        }

        @Test
        @DisplayName("Empty folder: downloads nothing, advances lastKnownUid to UIDNEXT-1 so it does not loop")
        void emptyFolderAdvancesLastKnownUid() throws Exception {
            when(uidFolder.getUIDNext()).thenReturn(101L);
            when(folder.getMessageCount()).thenReturn(0);

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isZero();
            verify(syncStateService).updateLastKnownUid(syncState.getId(), 100L);
            assertThat(syncState.getLastKnownUid()).isEqualTo(100L);
        }

        @Test
        @DisplayName("Truly empty folder (UIDNEXT=1): no UID advance")
        void brandNewEmptyFolderDoesNothing() throws Exception {
            when(uidFolder.getUIDNext()).thenReturn(1L);
            when(folder.getMessageCount()).thenReturn(0);

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isZero();
            verify(syncStateService, never()).updateLastKnownUid(any(), any());
            assertThat(syncState.getLastKnownUid()).isZero();
        }
    }

    @Nested
    @DisplayName("syncNewMessages — incremental sync (lastKnownUid > 0)")
    class IncrementalSync {

        @Test
        @DisplayName("Continues from lastKnownUid + 1")
        void startsAfterLastKnownUid() throws Exception {
            syncState.setLastKnownUid(950L);
            Message message = mock(Message.class);
            when(uidFolder.getUIDNext()).thenReturn(1001L);
            when(uidFolder.getMessagesByUID(951L, 1000L)).thenReturn(new Message[]{message});
            when(uidFolder.getUID(message)).thenReturn(1000L);
            FetchedMessage dto = fetchedMessage(1000L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto));
            when(messageMapper.toEntity(dto, account, FOLDER, syncState.getUidValidity()))
                    .thenReturn(new MessageEntity());

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isEqualTo(1);
            verify(uidFolder).getMessagesByUID(951L, 1000L);
            assertThat(syncState.getLastKnownUid()).isEqualTo(1000L);
        }

        @Test
        @DisplayName("The batch's highest UID is asked for before its transaction, which holds the write lock")
        void highestUidIsReadOutsideTheTransaction() throws Exception {
            syncState.setLastKnownUid(950L);
            Message message = mock(Message.class);
            when(uidFolder.getUIDNext()).thenReturn(1001L);
            when(uidFolder.getMessagesByUID(951L, 1000L)).thenReturn(new Message[]{message});
            when(uidFolder.getUID(message)).thenReturn(1000L);
            FetchedMessage dto = fetchedMessage(1000L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto));
            when(messageMapper.toEntity(dto, account, FOLDER, syncState.getUidValidity()))
                    .thenReturn(new MessageEntity());

            downloader.syncNewMessages(context());

            InOrder order = inOrder(uidFolder, transactionTemplate);
            order.verify(uidFolder).getUID(message);
            order.verify(transactionTemplate).executeWithoutResult(any());
            order.verifyNoMoreInteractions();
        }

        @Test
        @DisplayName("A folder mirrored empty (UIDNEXT 1) continues from uid 1: its first message is no initial window")
        void folderMirroredEmptyContinuesFromTheFirstUid() throws Exception {
            // No uid recorded, but a cycle completed: the folder was empty at its first
            // sync and has been mirrored all the same.
            syncState.setLastSyncAt(LocalDateTime.now());
            Message message = mock(Message.class);
            when(uidFolder.getUIDNext()).thenReturn(2L);
            when(uidFolder.getMessagesByUID(1L, 1L)).thenReturn(new Message[]{message});
            when(uidFolder.getUID(message)).thenReturn(1L);
            FetchedMessage dto = fetchedMessage(1L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto));
            when(messageMapper.toEntity(dto, account, FOLDER, syncState.getUidValidity()))
                    .thenReturn(new MessageEntity());

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isEqualTo(1);
            verify(uidFolder).getMessagesByUID(1L, 1L);
            verify(folder, never()).getMessages(anyInt(), anyInt());
            assertThat(syncState.getLastKnownUid()).isEqualTo(1L);
        }

        @Test
        @DisplayName("Server reports new UID but the range returns empty (messages moved) — advance lastKnownUid anyway")
        void emptyRangeAdvancesLastKnownUidToPreventLoop() throws Exception {
            syncState.setLastKnownUid(950L);
            when(uidFolder.getUIDNext()).thenReturn(1001L);
            when(uidFolder.getMessagesByUID(951L, 1000L)).thenReturn(new Message[0]);

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isZero();
            verify(syncStateService).updateLastKnownUid(syncState.getId(), 1000L);
            assertThat(syncState.getLastKnownUid()).isEqualTo(1000L);
        }

        @Test
        @DisplayName("No new UIDs (lastKnownUid >= maxUid): no-op")
        void noNewUidNoOp() throws Exception {
            syncState.setLastKnownUid(1000L);
            when(uidFolder.getUIDNext()).thenReturn(1001L);

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isZero();
            verify(syncStateService, never()).updateLastKnownUid(any(), any());
        }
    }

    /**
     * IMAP/SMTP audit B1-14. The folder holds every message it downloads until it
     * closes, so a catch-up no longer takes the whole new range in one open folder:
     * at most the local window, newest first, and the rows from before it go, so
     * the gap cannot read as a hole the same pass downloads after all.
     */
    @Nested
    @DisplayName("syncNewMessages — a catch-up is bounded by the local window")
    class BoundedCatchUp {

        /** Windows of two UIDs and a local window of three messages. */
        private final SyncProperties small = new SyncProperties(2, 200, Duration.ofMinutes(5), Duration.ofSeconds(10),
                50, 30, 3, 4, 256, 200, Duration.ofMinutes(30), Duration.ofSeconds(30), Duration.ofHours(1), 500);

        @Test
        @DisplayName("Past the window only the newest new messages come down, and the rows below them go")
        void downloadsTheNewestAndDropsTheRowsBelow() throws Exception {
            when(mailProps.sync()).thenReturn(small);
            syncState.setLastKnownUid(10L);
            when(uidFolder.getUIDNext()).thenReturn(21L);
            Message m17 = onServer(17L);
            Message m18 = onServer(18L);
            Message m19 = onServer(19L);
            Message m20 = onServer(20L);
            when(uidFolder.getMessagesByUID(19L, 20L)).thenReturn(new Message[]{m19, m20});
            when(uidFolder.getMessagesByUID(17L, 18L)).thenReturn(new Message[]{m17, m18});
            fetchesWhatItIsGiven();

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isEqualTo(3);
            ArgumentCaptor<Message[]> batches = ArgumentCaptor.forClass(Message[].class);
            verify(messageFetcher, times(2)).fetchBatch(batches.capture(), eq(uidFolder), eq(FOLDER));
            assertThat(batches.getAllValues().get(1)).containsExactly(m18);
            verify(uidFolder, never()).getMessagesByUID(15L, 16L);
            verify(messageRepository).deleteOlderThan(ACCOUNT_ID, FOLDER, 18L);
            assertThat(syncState.getLastKnownUid()).isEqualTo(20L);
        }

        @Test
        @DisplayName("A catch-up within the window comes down whole and drops nothing")
        void aCatchUpWithinTheWindowDropsNothing() throws Exception {
            when(mailProps.sync()).thenReturn(small);
            syncState.setLastKnownUid(17L);
            when(uidFolder.getUIDNext()).thenReturn(21L);
            Message m18 = onServer(18L);
            Message m19 = onServer(19L);
            Message m20 = onServer(20L);
            when(uidFolder.getMessagesByUID(19L, 20L)).thenReturn(new Message[]{m19, m20});
            when(uidFolder.getMessagesByUID(18L, 18L)).thenReturn(new Message[]{m18});
            fetchesWhatItIsGiven();

            int downloaded = downloader.syncNewMessages(context());

            assertThat(downloaded).isEqualTo(3);
            verify(messageRepository, never()).deleteOlderThan(any(), any(), anyLong());
        }

        private final Map<Message, Long> uids = new HashMap<>();

        private Message onServer(long uid) throws Exception {
            Message message = mock(Message.class);
            uids.put(message, uid);
            lenient().when(uidFolder.getUID(message)).thenReturn(uid);
            return message;
        }

        private void fetchesWhatItIsGiven() throws Exception {
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenAnswer(invocation -> {
                List<FetchedMessage> fetched = new ArrayList<>();
                for (Message message : (Message[]) invocation.getArgument(0)) {
                    fetched.add(fetchedMessage(uids.getOrDefault(message, -1L)));
                }
                return fetched;
            });
            lenient().when(messageMapper.toEntity(any(), eq(account), eq(FOLDER), eq(syncState.getUidValidity())))
                    .thenAnswer(_ -> new MessageEntity());
        }
    }

    @Nested
    @DisplayName("downloadSequenceRange (lazy page fetch)")
    class DownloadSequenceRange {

        @Test
        @DisplayName("Downloads the messages at the given sequence positions and saves them")
        void downloadsAndSavesRange() throws Exception {
            Message message = mock(Message.class);
            when(folder.getMessages(1491, 1690)).thenReturn(new Message[]{message});
            when(uidFolder.getUID(message)).thenReturn(500L);
            FetchedMessage dto = fetchedMessage(500L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto));
            when(messageMapper.toEntity(dto, account, FOLDER, syncState.getUidValidity()))
                    .thenReturn(new MessageEntity());

            int downloaded = downloader.downloadSequenceRange(context(), 1491, 1690);

            assertThat(downloaded).isEqualTo(1);
            verify(folder).getMessages(1491, 1690);
        }

        @Test
        @DisplayName("Empty range (endSeq < startSeq) returns 0 without touching the server")
        void emptyRangeIsNoop() throws Exception {
            int downloaded = downloader.downloadSequenceRange(context(), 100, 50);

            assertThat(downloaded).isZero();
            verify(folder, never()).getMessages(anyInt(), anyInt());
        }
    }

    @Nested
    @DisplayName("concurrent sync idempotency")
    class ConcurrentSyncIdempotency {

        @Test
        @DisplayName("Skips uids a concurrent sync already persisted — inserts only the new ones")
        void skipsAlreadyPersistedUids() throws Exception {
            syncState.setLastKnownUid(950L);
            Message m1 = mock(Message.class);
            Message m2 = mock(Message.class);
            when(uidFolder.getUIDNext()).thenReturn(1002L);
            when(uidFolder.getMessagesByUID(951L, 1001L)).thenReturn(new Message[]{m1, m2});
            when(uidFolder.getUID(m2)).thenReturn(1001L);
            FetchedMessage dto1 = fetchedMessage(1000L);
            FetchedMessage dto2 = fetchedMessage(1001L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto1, dto2));
            MessageEntity e1 = entityWithUid(1000L);
            MessageEntity e2 = entityWithUid(1001L);
            when(messageMapper.toEntity(dto1, account, FOLDER, syncState.getUidValidity())).thenReturn(e1);
            when(messageMapper.toEntity(dto2, account, FOLDER, syncState.getUidValidity())).thenReturn(e2);
            // uid 1000 was already inserted by a concurrent (e.g. send-triggered) sync.
            when(messageRepository.findExistingUids(ACCOUNT_ID, FOLDER, List.of(1000L, 1001L)))
                    .thenReturn(List.of(1000L));
            when(messageRepository.saveAll(List.of(e2))).thenReturn(List.of(e2));

            downloader.syncNewMessages(context());

            // Only the not-yet-persisted message is inserted — no (account, folder, uid)
            // unique-constraint failure, no aborted batch.
            verify(messageRepository).saveAll(List.of(e2));
        }
    }

    @Nested
    @DisplayName("protection and Reply-To of a stored message")
    class ProtectionAndReplyToOfAStoredMessage {

        @Test
        @DisplayName("Records the protection and the Reply-To of each newly stored message that has one")
        void recordsProtectionAndReplyToOfNewlyStoredMessages() throws Exception {
            syncState.setLastKnownUid(950L);
            Message m1 = mock(Message.class);
            Message m2 = mock(Message.class);
            Message m3 = mock(Message.class);
            when(uidFolder.getUIDNext()).thenReturn(1003L);
            when(uidFolder.getMessagesByUID(951L, 1002L)).thenReturn(new Message[]{m1, m2, m3});
            when(uidFolder.getUID(m3)).thenReturn(1002L);
            // 1000 is signed but already stored by a concurrent sync, 1001 is signed and
            // new, 1002 is neither; the first two name a Reply-To.
            FetchedMessage dto1 = fetchedMessage(1000L, MessageProtection.SMIME_SIGNED, "old@example.com");
            FetchedMessage dto2 = fetchedMessage(1001L, MessageProtection.OPENPGP_SIGNED, "desk@example.com");
            FetchedMessage dto3 = fetchedMessage(1002L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto1, dto2, dto3));
            MessageEntity e1 = entityWithUid(1000L);
            MessageEntity e2 = entityWithUid(1001L);
            MessageEntity e3 = entityWithUid(1002L);
            e2.setId(72L);
            e3.setId(73L);
            when(messageMapper.toEntity(dto1, account, FOLDER, syncState.getUidValidity())).thenReturn(e1);
            when(messageMapper.toEntity(dto2, account, FOLDER, syncState.getUidValidity())).thenReturn(e2);
            when(messageMapper.toEntity(dto3, account, FOLDER, syncState.getUidValidity())).thenReturn(e3);
            when(messageRepository.findExistingUids(ACCOUNT_ID, FOLDER, List.of(1000L, 1001L, 1002L)))
                    .thenReturn(List.of(1000L));
            when(messageRepository.saveAll(List.of(e2, e3))).thenReturn(List.of(e2, e3));

            downloader.syncNewMessages(context());

            verify(protections).upsert(72L, "OPENPGP_SIGNED");
            verify(replyTos).upsert(72L, "desk@example.com");
            verifyNoMoreInteractions(protections, replyTos);
        }
    }

    @Nested
    @DisplayName("duplicate Message-ID within one folder")
    class DuplicateMessageIdWithinFolder {

        /**
         * A trash folder collects deletions from every other folder, so deleting a
         * message from the inbox and its own copy from Sent leaves two IMAP messages
         * with different uids and one Message-ID — which the mapper derives one
         * stableId from. Both must persist.
         */
        @Test
        @DisplayName("Two copies of one Message-ID both persist — the higher uid moves onto the uid identity")
        void secondCopyFallsBackToUidIdentity() throws Exception {
            String shared = "shared-stable-id";
            MessageEntity older = entityWith(1000L, shared);
            MessageEntity newer = entityWith(1001L, shared);
            stubBatch(List.of(1000L, 1001L), List.of(older, newer));
            when(messageRepository.saveAll(List.of(older, newer))).thenReturn(List.of(older, newer));

            downloader.downloadSequenceRange(context(), 1, 2);

            // Neither is dropped, and the ids no longer collide.
            verify(messageRepository).saveAll(List.of(older, newer));
            assertThat(older.getStableId()).isEqualTo(shared);
            assertThat(newer.getStableId()).isEqualTo(MessageStableId.computeFromUid(ACCOUNT_ID, FOLDER, 1001L, 1L));
        }

        @Test
        @DisplayName("The lowest uid keeps the Message-ID identity regardless of the order the batch arrives in")
        void lowestUidWinsRegardlessOfBatchOrder() throws Exception {
            // The fetch loop walks windows downwards, so the higher uid can come first.
            String shared = "shared-stable-id";
            MessageEntity newer = entityWith(1001L, shared);
            MessageEntity older = entityWith(1000L, shared);
            stubBatch(List.of(1001L, 1000L), List.of(newer, older));
            when(messageRepository.saveAll(List.of(newer, older))).thenReturn(List.of(newer, older));

            downloader.downloadSequenceRange(context(), 1, 2);

            // Same assignment as the ascending batch above — otherwise a backfill would
            // hand the same two messages the opposite ids.
            assertThat(older.getStableId()).isEqualTo(shared);
            assertThat(newer.getStableId()).isEqualTo(MessageStableId.computeFromUid(ACCOUNT_ID, FOLDER, 1001L, 1L));
        }

        @Test
        @DisplayName("Collides with a committed row: the incoming copy moves onto the uid identity")
        void collisionAgainstAlreadyPersistedRow() throws Exception {
            String taken = "already-persisted-stable-id";
            MessageEntity incoming = entityWith(1001L, taken);
            stubBatch(List.of(1001L), List.of(incoming));
            // An earlier sync already persisted the other copy under this id.
            when(messageRepository.findExistingStableIds(List.of(taken))).thenReturn(List.of(taken));
            when(messageRepository.saveAll(List.of(incoming))).thenReturn(List.of(incoming));

            downloader.downloadSequenceRange(context(), 1, 1);

            verify(messageRepository).saveAll(List.of(incoming));
            assertThat(incoming.getStableId()).isEqualTo(MessageStableId.computeFromUid(ACCOUNT_ID, FOLDER, 1001L, 1L));
        }

        @Test
        @DisplayName("Both identities already taken: that copy is dropped and the rest of the batch still inserts")
        void unplaceableCopyIsDroppedWithoutLosingTheBatch() throws Exception {
            // Nothing a correct server produces — dropAlreadyPersisted removes a
            // committed uid before this runs, so a row can hold the uid identity only in
            // an inconsistent state. The guard exists so one such message cannot cost the
            // folder its whole sync the way the stable_id collision did.
            String shared = "shared-stable-id";
            String byUid = MessageStableId.computeFromUid(ACCOUNT_ID, FOLDER, 1001L, 1L);
            MessageEntity unplaceable = entityWith(1001L, shared);
            MessageEntity other = entityWith(1002L, "other-stable-id");
            stubBatch(List.of(1001L, 1002L), List.of(unplaceable, other));
            when(messageRepository.findExistingStableIds(List.of(shared, "other-stable-id")))
                    .thenReturn(List.of(shared, byUid));
            when(messageRepository.saveAll(List.of(other))).thenReturn(List.of(other));

            downloader.downloadSequenceRange(context(), 1, 2);

            verify(messageRepository).saveAll(List.of(other));
        }

        @Test
        @DisplayName("A null uid orders instead of throwing — the ordering must not become a way to lose the batch")
        void nullUidDoesNotAbortTheBatch() throws Exception {
            // getUid() is a boxed Long. The fetch path reads it as a primitive so this
            // is not reachable today, but unboxing null while ordering would throw
            // inside the batch transaction and roll the folder back — the very failure
            // this method prevents. Pinned so the comparator cannot go back to
            // comparingLong unnoticed.
            MessageEntity noUid = new MessageEntity();
            noUid.setStableId("no-uid-stable-id");
            MessageEntity normal = entityWith(1002L, "other-stable-id");
            stubBatch(List.of(1001L, 1002L), List.of(noUid, normal));
            when(messageRepository.saveAll(List.of(noUid, normal))).thenReturn(List.of(noUid, normal));

            downloader.downloadSequenceRange(context(), 1, 2);

            verify(messageRepository).saveAll(List.of(noUid, normal));
        }

        @Test
        @DisplayName("A null uid among two dropped copies orders too — the warn log is the method's other ordering")
        void droppedNullUidDoesNotAbortTheBatch() throws Exception {
            // The sibling of the case above, for the second place this method orders
            // uids: the warn line that names what it dropped. It kept a bare sorted()
            // when the batch ordering was given nullsFirst, and one dropped message
            // cannot expose that — sorting a single element never calls the comparator.
            // So it takes two, which is what this sets up.
            MessageEntity noUid = new MessageEntity();
            noUid.setStableId("dup-a");
            noUid.setUidValidity(1L);
            MessageEntity alsoUnplaceable = entityWith(1003L, "dup-b");
            MessageEntity survivor = entityWith(1002L, "other-stable-id");
            stubBatch(List.of(1001L, 1002L, 1003L), List.of(noUid, survivor, alsoUnplaceable));
            // Both are unplaceable: their Message-ID identity and their uid identity are
            // each already held by a committed row.
            when(messageRepository.findExistingStableIds(List.of("dup-a", "other-stable-id", "dup-b")))
                    .thenReturn(List.of("dup-a", "dup-b", MessageStableId.computeFromUid(ACCOUNT_ID, FOLDER, null, 1L),
                            MessageStableId.computeFromUid(ACCOUNT_ID, FOLDER, 1003L, 1L)));
            when(messageRepository.saveAll(List.of(survivor))).thenReturn(List.of(survivor));

            downloader.downloadSequenceRange(context(), 1, 3);

            // The two that cannot be placed are dropped, and the rest of the batch still
            // inserts — the log line must not be what costs the folder its sync.
            verify(messageRepository).saveAll(List.of(survivor));
        }

        /**
         * Drives one batch through the fetch/map seam: {@code uids} are the server's
         * uids in batch order, {@code entities} the rows the mapper returns for them.
         */
        private void stubBatch(List<Long> uids, List<MessageEntity> entities) throws Exception {
            List<Message> messages = uids.stream().map(_ -> mock(Message.class)).toList();
            when(folder.getMessages(1, uids.size())).thenReturn(messages.toArray(new Message[0]));
            when(uidFolder.getUID(messages.getLast())).thenReturn(uids.getLast());
            List<FetchedMessage> dtos = uids.stream().map(MessageDownloaderTest::fetchedMessage).toList();
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(dtos);
            for (int i = 0; i < uids.size(); i++) {
                when(messageMapper.toEntity(dtos.get(i), account, FOLDER, syncState.getUidValidity()))
                        .thenReturn(entities.get(i));
            }
        }
    }

    @Nested
    @DisplayName("reconcileServerOnlyUids (server-only holes)")
    class ReconcileServerOnlyUids {

        @Test
        @DisplayName("Empty hole list is a no-op — no server round-trip")
        void emptyHolesIsNoop() throws Exception {
            int reconciled = downloader.reconcileServerOnlyUids(context(), List.of(), 0);

            assertThat(reconciled).isZero();
            verify(uidFolder, never()).getMessagesByUID(any(long[].class));
        }

        @Test
        @DisplayName("Fetches exactly the hole UIDs, persists them, and never regresses lastKnownUid")
        void reconcilesInteriorHole() throws Exception {
            // An interior hole sits below the forward cursor by construction, so the
            // reconcile must fill it without moving lastKnownUid.
            syncState.setLastKnownUid(20L);
            Message m = mock(Message.class);
            when(uidFolder.getMessagesByUID(new long[]{11L})).thenReturn(new Message[]{m});
            when(uidFolder.getUID(m)).thenReturn(11L);
            FetchedMessage dto = fetchedMessage(11L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto));
            MessageEntity entity = entityWithUid(11L);
            when(messageMapper.toEntity(dto, account, FOLDER, syncState.getUidValidity())).thenReturn(entity);
            when(messageRepository.saveAll(List.of(entity))).thenReturn(List.of(entity));

            int reconciled = downloader.reconcileServerOnlyUids(context(), List.of(11L), 0);

            assertThat(reconciled).isEqualTo(1);
            verify(uidFolder).getMessagesByUID(new long[]{11L});
            verify(messageRepository).saveAll(List.of(entity));
            // Filling an interior hole must not advance the forward cursor.
            verify(syncStateService, never()).updateLastKnownUid(any(), any());
            assertThat(syncState.getLastKnownUid()).isEqualTo(20L);
        }

        @Test
        @DisplayName("Null entries (UID expunged between enumeration and fetch) are dropped")
        void dropsNullEntriesFromServer() throws Exception {
            syncState.setLastKnownUid(20L);
            // The server no longer has UID 11 (expunged in the meantime) -> null slot.
            when(uidFolder.getMessagesByUID(new long[]{11L})).thenReturn(new Message[]{null});

            int reconciled = downloader.reconcileServerOnlyUids(context(), List.of(11L), 0);

            assertThat(reconciled).isZero();
            verify(messageFetcher, never()).fetchBatch(any(), any(), any());
        }

        /** A local window of three messages, batches of 50. */
        private final SyncProperties small = new SyncProperties(2, 200, Duration.ofMinutes(5), Duration.ofSeconds(10),
                50, 30, 3, 4, 256, 200, Duration.ofMinutes(30), Duration.ofSeconds(30), Duration.ofHours(1), 500);

        /**
         * B1-14: a gap as wide as the folder — a catch-up that ended mid-way, or
         * another client moving messages into the window — used to come down whole in
         * one open folder. Only the newest holes that fit the window come down, and the
         * rows below the oldest of them go, as after a catch-up cut short.
         */
        @Test
        @DisplayName("Past the window only the newest holes come down, and the rows below them go (B1-14)")
        void reconcilesOnlyTheNewestHolesThatFit() throws Exception {
            when(mailProps.sync()).thenReturn(small);
            syncState.setLastKnownUid(100L);
            Message m30 = mock(Message.class);
            Message m40 = mock(Message.class);
            when(uidFolder.getMessagesByUID(new long[]{30L, 40L})).thenReturn(new Message[]{m30, m40});
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of());

            int reconciled = downloader.reconcileServerOnlyUids(context(), List.of(10L, 20L, 30L, 40L), 1);

            assertThat(reconciled).isZero();
            verify(uidFolder).getMessagesByUID(new long[]{30L, 40L});
            verify(messageRepository).deleteOlderThan(ACCOUNT_ID, FOLDER, 30L);
        }

        @Test
        @DisplayName("Holes that fit the window come down whole and drop nothing")
        void holesThatFitDropNothing() throws Exception {
            when(mailProps.sync()).thenReturn(small);
            when(uidFolder.getMessagesByUID(new long[]{10L, 20L}))
                    .thenReturn(new Message[]{mock(Message.class), mock(Message.class)});
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of());

            downloader.reconcileServerOnlyUids(context(), List.of(10L, 20L), 1);

            verify(uidFolder).getMessagesByUID(new long[]{10L, 20L});
            verify(messageRepository, never()).deleteOlderThan(any(), any(), anyLong());
        }

        @Test
        @DisplayName("A pass that has filled the window leaves the holes for the next one, and drops nothing")
        void aFullWindowLeavesTheHolesForTheNextPass() throws Exception {
            when(mailProps.sync()).thenReturn(small);

            int reconciled = downloader.reconcileServerOnlyUids(context(), List.of(10L, 20L), 3);

            assertThat(reconciled).isZero();
            verify(uidFolder, never()).getMessagesByUID(any(long[].class));
            verify(messageRepository, never()).deleteOlderThan(any(), any(), anyLong());
        }
    }

    /**
     * Moves the user made that the server has not carried out yet (#1063). The
     * server still has those messages in the folder, so every download would bring
     * them back; and one it refused is to come back.
     */
    @Nested
    @DisplayName("moves waiting for the server")
    class WaitingMoves {

        /** A local window of three messages, batches of 50. */
        private final SyncProperties small = new SyncProperties(2, 200, Duration.ofMinutes(5), Duration.ofSeconds(10),
                50, 30, 3, 4, 256, 200, Duration.ofMinutes(30), Duration.ofSeconds(30), Duration.ofHours(1), 500);

        @Test
        @DisplayName("A message whose move waits is not stored again, under the UIDVALIDITY it was fetched with")
        void aWaitingMoveIsNotStoredAgain() throws Exception {
            syncState.setLastKnownUid(20L);
            when(uidFolder.getMessagesByUID(new long[]{11L, 12L}))
                    .thenReturn(new Message[]{mock(Message.class), mock(Message.class)});
            FetchedMessage dto11 = fetchedMessage(11L);
            FetchedMessage dto12 = fetchedMessage(12L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto11, dto12));
            MessageEntity moved = entityWithUid(11L);
            MessageEntity kept = entityWithUid(12L);
            when(messageMapper.toEntity(dto11, account, FOLDER, 1L)).thenReturn(moved);
            when(messageMapper.toEntity(dto12, account, FOLDER, 1L)).thenReturn(kept);
            when(pendingMoves.findWaitingUids(ACCOUNT_ID, FOLDER, 1L, List.of(11L, 12L))).thenReturn(List.of(11L));
            when(messageRepository.saveAll(List.of(kept))).thenReturn(List.of(kept));

            downloader.reconcileServerOnlyUids(context(), List.of(11L, 12L), 0);

            // Only the message whose move does not wait is stored.
            verify(messageRepository).saveAll(List.of(kept));
        }

        @Test
        @DisplayName("A refused move's message is downloaded back, and its record stays")
        void aRefusedMoveComesBack() throws Exception {
            refused(30L);
            when(messageRepository.findMinUid(ACCOUNT_ID, FOLDER)).thenReturn(10L);
            onServer(30L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of());

            downloader.restoreRefusedMoves(context(), 0);

            verify(messageFetcher).fetchBatch(any(), eq(uidFolder), eq(FOLDER));
            verify(pendingMoves).deleteOfOtherUidValidity(ACCOUNT_ID, FOLDER, 1L);
            verify(pendingMoves, never()).deleteRefused(any(), any(), anyList());
        }

        @Test
        @DisplayName("Back in the list, the message is not downloaded again; its record goes once the user has been told")
        void aRestoredMoveIsSettledOnceTold() throws Exception {
            List<PendingServerMoveEntity> moves = refused(30L);
            when(pendingMoves.findRefusedWithRow(ACCOUNT_ID, FOLDER)).thenReturn(moves);
            onServer(30L);

            downloader.restoreRefusedMoves(context(), 0);
            verify(pendingMoves, never()).deleteRefused(any(), any(), anyList());

            assertThat(refusedMoves.tellOfLeft(ACCOUNT_ID, FOLDER, 1L, Set.of(30L))).isOne();
            downloader.restoreRefusedMoves(context(), 0);
            verify(pendingMoves).deleteRefused(ACCOUNT_ID, FOLDER, List.of(30L));
            verify(messageFetcher, never()).fetchBatch(any(), any(), any());
        }

        /*
         * The end of the pass can prune what it has just brought back from a full
         * window, and the record is then all that is left of the message (found by the
         * audit pass of 2026-12-23).
         */
        @Test
        @DisplayName("The pass that brings a message back does not settle its record, told or not")
        void thePassThatRestoresDoesNotSettle() throws Exception {
            List<PendingServerMoveEntity> moves = refused(30L);
            when(pendingMoves.findRefusedWithRow(ACCOUNT_ID, FOLDER)).thenReturn(List.of()).thenReturn(moves);
            onServer(30L);
            when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of());
            assertThat(refusedMoves.tellOfLeft(ACCOUNT_ID, FOLDER, 1L, Set.of(30L))).isOne();

            downloader.restoreRefusedMoves(context(), 0);

            verify(messageFetcher).fetchBatch(any(), eq(uidFolder), eq(FOLDER));
            verify(pendingMoves, never()).deleteRefused(any(), any(), anyList());
        }

        @Test
        @DisplayName("A refused delete inside the folder is settled once its message is back, with nothing to tell")
        void aRefusedDeleteIsSettledByItsRow() throws Exception {
            List<PendingServerMoveEntity> purge = List
                    .of(new PendingServerMoveEntity(1L, ACCOUNT_ID, FOLDER, 1L, 30L, null));
            when(pendingMoves.findRefused(ACCOUNT_ID, FOLDER)).thenReturn(purge);
            when(pendingMoves.findRefusedWithRow(ACCOUNT_ID, FOLDER)).thenReturn(purge);
            onServer(30L);

            downloader.restoreRefusedMoves(context(), 0);

            verify(pendingMoves).deleteRefused(ACCOUNT_ID, FOLDER, List.of(30L));
        }

        private List<PendingServerMoveEntity> refused(long... uids) {
            List<PendingServerMoveEntity> moves = Arrays.stream(uids)
                    .mapToObj(uid -> new PendingServerMoveEntity(uid, ACCOUNT_ID, FOLDER, 1L, uid, "Archive")).toList();
            when(pendingMoves.findRefused(ACCOUNT_ID, FOLDER)).thenReturn(moves);
            return moves;
        }

        @Test
        @DisplayName("A refused move whose message the server no longer has is settled, wherever it was")
        void aRefusedMoveOfAGoneMessageIsSettled() throws Exception {
            refused(5L, 30L);
            when(messageRepository.findMinUid(ACCOUNT_ID, FOLDER)).thenReturn(10L);
            when(uidFolder.getMessagesByUID(any(long[].class))).thenReturn(new Message[2]);

            int restored = downloader.restoreRefusedMoves(context(), 0);

            assertThat(restored).isZero();
            verify(pendingMoves).deleteRefused(ACCOUNT_ID, FOLDER, List.of(5L, 30L));
        }

        @Test
        @DisplayName("While the folder is being emptied nothing comes back and no record goes")
        void anEmptyingKeepsTheRecords() throws Exception {
            refused(30L);
            emptyingGuard.begin(ACCOUNT_ID, FOLDER);

            assertThat(downloader.restoreRefusedMoves(context(), 0)).isZero();

            verify(uidFolder, never()).getMessagesByUID(any(long[].class));
            verify(pendingMoves, never()).deleteRefused(any(), any(), anyList());
        }

        @Test
        @DisplayName("An emptying that begins during the download keeps the records too")
        void anEmptyingBegunMeanwhileKeepsTheRecords() throws Exception {
            refused(5L, 30L);
            when(uidFolder.getMessagesByUID(any(long[].class))).thenAnswer(_ -> {
                emptyingGuard.begin(ACCOUNT_ID, FOLDER);
                return new Message[2];
            });

            downloader.restoreRefusedMoves(context(), 0);

            verify(pendingMoves, never()).deleteRefused(any(), any(), anyList());
        }

        @Test
        @DisplayName("A refused move below the oldest row is not downloaded below a gap, and keeps its record")
        void aRefusedMoveBelowTheWindowIsNotDownloaded() throws Exception {
            refused(5L);
            when(messageRepository.findMinUid(ACCOUNT_ID, FOLDER)).thenReturn(10L);
            onServer(5L);

            downloader.restoreRefusedMoves(context(), 0);

            verify(messageFetcher, never()).fetchBatch(any(), any(), any());
            verify(pendingMoves, never()).deleteRefused(any(), any(), anyList());
        }

        private void onServer(long uid) throws Exception {
            Message message = mock(Message.class);
            when(uidFolder.getMessagesByUID(new long[]{uid})).thenReturn(new Message[]{message});
            when(uidFolder.getUID(message)).thenReturn(uid);
        }

        @Test
        @DisplayName("A pass that has filled the window leaves the refused moves for the next one")
        void aFullWindowLeavesTheRefusedMovesForTheNextPass() throws Exception {
            when(mailProps.sync()).thenReturn(small);
            refused(30L);

            int restored = downloader.restoreRefusedMoves(context(), 3);

            assertThat(restored).isZero();
            verify(uidFolder, never()).getMessagesByUID(any(long[].class));
            verify(pendingMoves, never()).deleteRefused(any(), any(), anyList());
        }

        @Test
        @DisplayName("Nothing refused: no server round trip")
        void nothingRefusedFetchesNothing() throws Exception {
            int restored = downloader.restoreRefusedMoves(context(), 0);

            assertThat(restored).isZero();
            verify(uidFolder, never()).getMessagesByUID(any(long[].class));
            verify(messageRepository, never()).findMinUid(any(), any());
        }
    }

    private FolderSyncContext context() {
        return new FolderSyncContext(account, FOLDER, folder, uidFolder, syncState);
    }

    private static MessageEntity entityWithUid(long uid) {
        MessageEntity entity = new MessageEntity();
        entity.setUid(uid);
        return entity;
    }

    /** As {@link #entityWithUid}, plus the derived id the mapper would have set. */
    private static MessageEntity entityWith(long uid, String stableId) {
        MessageEntity entity = entityWithUid(uid);
        entity.setStableId(stableId);
        entity.setUidValidity(1L);
        return entity;
    }

    private Message stubSequenceDownload(int startSeq, int endSeq, long uidNext, long messageUid) throws Exception {
        Message message = mock(Message.class);
        when(uidFolder.getUIDNext()).thenReturn(uidNext);
        when(folder.getMessageCount()).thenReturn(endSeq);
        when(folder.getMessages(startSeq, endSeq)).thenReturn(new Message[]{message});
        when(uidFolder.getUID(message)).thenReturn(messageUid);
        FetchedMessage dto = fetchedMessage(messageUid);
        when(messageFetcher.fetchBatch(any(), eq(uidFolder), eq(FOLDER))).thenReturn(List.of(dto));
        when(messageMapper.toEntity(dto, account, FOLDER, syncState.getUidValidity())).thenReturn(new MessageEntity());
        return message;
    }

    private static FetchedMessage fetchedMessage(long uid) {
        return fetchedMessage(uid, MessageProtection.NONE, null);
    }

    private static FetchedMessage fetchedMessage(long uid, MessageProtection protection, @Nullable String replyTo) {
        return new FetchedMessage(uid, "Subject", "from@example.com", replyTo, "to@example.com", null, null,
                LocalDateTime.of(2026, 1, 1, 10, 0), false, false, false, null, null, null, List.of(), protection);
    }
}
