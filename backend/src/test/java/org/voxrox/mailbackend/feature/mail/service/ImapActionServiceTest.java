package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.FolderClosedException;
import jakarta.mail.FolderNotFoundException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.ReadOnlyFolderException;
import jakarta.mail.UIDFolder;
import jakarta.mail.search.HeaderTerm;

import org.eclipse.angus.mail.iap.CommandFailedException;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.config.mail.SyncProperties;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailConnectionException;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagRow;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagWriteRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

@ExtendWith(MockitoExtension.class)
class ImapActionServiceTest {

    private static final long ACCOUNT_ID = 7L;
    private static final String DRAFTS = "[Gmail]/Koncepty";
    private static final long DRAFT_UID = 176L;

    @Mock
    private ImapFolderExecutor folderExecutor;

    @Mock
    private ImapConnectionManager connectionManager;

    @Mock
    private MailMetrics metrics;

    @Mock
    private PendingFlagWriteRepository pendingFlagWrites;

    @Mock
    private PendingServerMoveRepository pendingMoves;

    private ImapActionService service(FolderListCache folderListCache) {
        SyncProperties sync = new SyncProperties(100, 2, Duration.ofMinutes(5), Duration.ofSeconds(10), 50, 30, 300, 4,
                256, 200, Duration.ofMinutes(30), Duration.ofSeconds(30), Duration.ofHours(1));
        // ImapActionService reads only mailProps.sync().batchSize().
        return new ImapActionService(folderExecutor, connectionManager, metrics, folderListCache, pendingFlagWrites,
                pendingMoves, new MailClientProperties(null, null, sync, null));
    }

    /**
     * The server half of a flag the user changed (#1063). The row already holds the
     * value and marks it as waiting; these pin which outcomes clear that mark and
     * which keep it for the folder's next sync.
     */
    @Nested
    @DisplayName("Writing waiting flags to the server")
    class PendingFlags {

        private static final String INBOX = "INBOX";
        private static final long UID = 42L;
        private static final long UID_VALIDITY = 3L;

        private final FolderListCache folderListCache = mock(FolderListCache.class);
        private ImapActionService service;
        private final Folder folder = mock(Folder.class);
        private final UIDFolder uidFolder = mock(UIDFolder.class);
        private final Message message = mock(Message.class);

        // Not in the field initializer: the outer test's @Mock fields are filled only
        // before each test, after this nested instance is built.
        @BeforeEach
        void setUp() {
            service = service(folderListCache);
        }

        @Test
        @DisplayName("Stores the row's value and clears its mark")
        void storesTheRowValueAndClearsItsMark() throws Exception {
            List<PendingFlagRow> rows = List.of(seenRow(UID, UID_VALIDITY, true));
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID)).thenReturn(rows);
            serverHolds(UID_VALIDITY, new long[]{UID}, message);

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder).setFlags(new Message[]{message}, new Flags(Flags.Flag.SEEN), true);
            verify(pendingFlagWrites).clearSeen(ACCOUNT_ID, INBOX, List.of(UID), true);
            verify(folderListCache).invalidate(ACCOUNT_ID);
        }

        @Test
        @DisplayName("Nothing waiting: the folder is not opened")
        void nothingWaitingOpensNothing() {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID)).thenReturn(List.of());

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verify(folderExecutor, never()).executeReadWrite(anyLong(), any(), anyString(), any());
        }

        @Test
        @DisplayName("A connection that cannot be opened keeps the mark, and nothing escapes the async task")
        void connectionFailureKeepsTheMark() {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID))
                    .thenReturn(List.of(seenRow(UID, UID_VALIDITY, true)));
            doThrow(new MailConnectionException("IMAP session not opened by the provider",
                    new IOException("User is authenticated but not connected."))).when(folderExecutor)
                    .executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any());

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verifyNoMarkCleared();
        }

        @Test
        @DisplayName("A connection that drops under the STORE keeps the mark")
        void droppedStoreKeepsTheMark() throws Exception {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID))
                    .thenReturn(List.of(seenRow(UID, UID_VALIDITY, true)));
            when(uidFolder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(uidFolder.getMessagesByUID(new long[]{UID})).thenReturn(new Message[]{message});
            FolderClosedException dropped = new FolderClosedException(folder, "connection reset");
            doThrow(dropped).when(folder).setFlags(any(Message[].class), any(Flags.class), eq(true));
            // What ImapFolderExecutor makes of a MessagingException the action throws.
            when(folderExecutor.executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any()))
                    .thenAnswer(invocation -> {
                        try {
                            return invocation.<ImapFolderAction<?>>getArgument(3).apply(folder, uidFolder);
                        } catch (MessagingException e) {
                            throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "Failed", e);
                        }
                    });

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verifyNoMarkCleared();
        }

        @Test
        @DisplayName("A STORE the server answers NO settles the change: the mark is cleared")
        void refusedStoreClearsTheMark() throws Exception {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID))
                    .thenReturn(List.of(seenRow(UID, UID_VALIDITY, true)));
            serverHolds(UID_VALIDITY, new long[]{UID}, message);
            doThrow(new MessagingException("STORE failed", new CommandFailedException("NO STORE failed"))).when(folder)
                    .setFlags(any(Message[].class), any(Flags.class), eq(true));

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingFlagWrites).clearSeen(ACCOUNT_ID, INBOX, List.of(UID), true);
            verify(folderListCache, never()).invalidate(ACCOUNT_ID);
        }

        @Test
        @DisplayName("A message the server no longer has settles the change")
        void goneMessageClearsTheMark() throws Exception {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID))
                    .thenReturn(List.of(seenRow(UID, UID_VALIDITY, true)));
            serverHolds(UID_VALIDITY, new long[]{UID}, (Message) null);

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder, never()).setFlags(any(Message[].class), any(Flags.class), anyBoolean());
            verify(pendingFlagWrites).deleteForUids(ACCOUNT_ID, INBOX, List.of(UID));
        }

        @Test
        @DisplayName("A UID fetched under another UIDVALIDITY is never stored: it names another message now")
        void uidOfAnotherUidValidityIsNotStored() throws Exception {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID))
                    .thenReturn(List.of(seenRow(UID, UID_VALIDITY, true)));
            when(uidFolder.getUIDValidity()).thenReturn(UID_VALIDITY + 1);
            stubExecutorRuns(INBOX);

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verify(uidFolder, never()).getMessagesByUID(any(long[].class));
            verify(folder, never()).setFlags(any(Message[].class), any(Flags.class), anyBoolean());
            verify(pendingFlagWrites).deleteForUids(ACCOUNT_ID, INBOX, List.of(UID));
        }

        @Test
        @DisplayName("A folder the server opens read-only settles every change in it")
        void readOnlyFolderClearsTheMarks() {
            List<PendingFlagRow> rows = List.of(seenRow(UID, UID_VALIDITY, true));
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID)).thenReturn(rows);
            doThrow(new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "Failed",
                    new ReadOnlyFolderException(folder, "Cannot open in desired mode"))).when(folderExecutor)
                    .executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any());

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingFlagWrites).deleteForUids(ACCOUNT_ID, INBOX, List.of(UID));
        }

        @Test
        @DisplayName("The sync's replay stores one command per flag, value and batch, and clears each batch")
        void replayGroupsByFlagValueAndBatch() throws Exception {
            // Batch size 2: three messages to mark read take two STOREs.
            Message m1 = mock(Message.class);
            Message m2 = mock(Message.class);
            Message m3 = mock(Message.class);
            Message m4 = mock(Message.class);
            Message m5 = mock(Message.class);
            List<PendingFlagRow> rows = List.of(seenRow(1L, UID_VALIDITY, true), seenRow(2L, UID_VALIDITY, true),
                    seenRow(3L, UID_VALIDITY, true), seenRow(4L, UID_VALIDITY, false),
                    new PendingFlagRow(5L, UID_VALIDITY, false, false, true, true, false, false));
            when(pendingFlagWrites.countPending(ACCOUNT_ID, INBOX)).thenReturn(5L);
            when(pendingFlagWrites.findPending(ACCOUNT_ID, INBOX)).thenReturn(rows);
            serverHolds(UID_VALIDITY, new long[]{1L, 2L, 3L, 4L, 5L}, m1, m2, m3, m4, m5);

            service.replayPendingFlags(ACCOUNT_ID, INBOX);

            Flags seen = new Flags(Flags.Flag.SEEN);
            verify(folder).setFlags(new Message[]{m1, m2}, seen, true);
            verify(folder).setFlags(new Message[]{m3}, seen, true);
            verify(folder).setFlags(new Message[]{m4}, seen, false);
            verify(folder).setFlags(new Message[]{m5}, new Flags(Flags.Flag.FLAGGED), true);
            verify(pendingFlagWrites).clearSeen(ACCOUNT_ID, INBOX, List.of(1L, 2L), true);
            verify(pendingFlagWrites).clearSeen(ACCOUNT_ID, INBOX, List.of(3L), true);
            verify(pendingFlagWrites).clearSeen(ACCOUNT_ID, INBOX, List.of(4L), false);
            verify(pendingFlagWrites).clearFlagged(ACCOUNT_ID, INBOX, List.of(5L), true);
        }

        @Test
        @DisplayName("The sync's replay opens nothing when no flag waits")
        void replayWithNothingWaitingOpensNothing() {
            when(pendingFlagWrites.countPending(ACCOUNT_ID, INBOX)).thenReturn(0L);

            service.replayPendingFlags(ACCOUNT_ID, INBOX);

            verify(folderExecutor, never()).executeReadWrite(anyLong(), any(), anyString(), any());
        }

        @Test
        @DisplayName("The sync's replay never throws: a failure keeps the marks for the next cycle")
        void replayFailureKeepsTheMarks() {
            when(pendingFlagWrites.countPending(ACCOUNT_ID, INBOX)).thenReturn(1L);
            doThrow(new MailConnectionException("Critical IMAP error", new IOException("Connection refused")))
                    .when(folderExecutor).executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any());

            service.replayPendingFlags(ACCOUNT_ID, INBOX);

            verifyNoMarkCleared();
        }

        private void serverHolds(long uidValidity, long[] uids, Message... messages) throws MessagingException {
            when(uidFolder.getUIDValidity()).thenReturn(uidValidity);
            when(uidFolder.getMessagesByUID(uids)).thenReturn(messages);
            stubExecutorRuns(INBOX);
        }

        private void stubExecutorRuns(String folderName) {
            when(folderExecutor.executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(folderName), any()))
                    .thenAnswer(invocation -> invocation.<ImapFolderAction<?>>getArgument(3).apply(folder, uidFolder));
        }

        private void verifyNoMarkCleared() {
            verify(pendingFlagWrites, never()).clearSeen(anyLong(), anyString(), anyList(), anyBoolean());
            verify(pendingFlagWrites, never()).clearFlagged(anyLong(), anyString(), anyList(), anyBoolean());
            verify(pendingFlagWrites, never()).clearAnswered(anyLong(), anyString(), anyList(), anyBoolean());
            verify(pendingFlagWrites, never()).deleteForUids(anyLong(), anyString(), anyList());
            verify(pendingFlagWrites, never()).deleteSettled();
        }

        private static PendingFlagRow seenRow(long uid, long uidValidity, boolean seen) {
            return new PendingFlagRow(uid, uidValidity, seen, true, false, false, false, false);
        }
    }
    /**
     * The server half of a move or delete the user made (#1063). The local row is
     * gone and a record waits; these pin which outcomes end that record, which keep
     * it for the folder's next sync, and which turn it into a refusal that brings
     * the message back.
     */
    @Nested
    @DisplayName("Carrying out waiting moves on the server")
    class PendingMoves {

        private static final String INBOX = "INBOX";
        private static final String TRASH = "Trash";
        private static final long UID = 42L;
        private static final long UID_VALIDITY = 3L;
        private static final long MOVE_ID = 9L;

        private final FolderListCache folderListCache = mock(FolderListCache.class);
        private ImapActionService service;
        private final IMAPFolder folder = mock(IMAPFolder.class);
        private final IMAPFolder dest = mock(IMAPFolder.class);
        private final IMAPStore store = mock(IMAPStore.class);
        private final Message message = mock(Message.class);

        // Not in the field initializer: the outer test's @Mock fields are filled only
        // before each test, after this nested instance is built.
        @BeforeEach
        void setUp() {
            service = service(folderListCache);
        }

        @Test
        @DisplayName("A move the server takes goes by IMAP MOVE and settles its record")
        void moveTheServerTakesSettlesTheRecord() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetOpens(true);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder).moveMessages(new Message[]{message}, dest);
            verify(pendingMoves).settle(MOVE_ID);
            verify(metrics).recordMove(MailMetrics.OUTCOME_SUCCESS);
            verify(folderListCache).invalidate(ACCOUNT_ID);
            verify(dest).close(false);
        }

        @Test
        @DisplayName("Nothing waiting: the folder is not opened")
        void nothingWaitingOpensNothing() {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, INBOX, UID)).thenReturn(List.of());

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(folderExecutor, never()).executeReadWrite(any(), any(), any(), any());
        }

        @Test
        @DisplayName("A connection that cannot be opened keeps the record, and nothing escapes the async task")
        void connectionFailureKeepsTheRecord() {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, INBOX, UID)).thenReturn(List.of(move(TRASH)));
            doThrow(new MailConnectionException("IMAP session not opened by the provider",
                    new IOException("User is authenticated but not connected."))).when(folderExecutor)
                    .executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any());

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verifyRecordKept();
            verify(metrics).recordMove(MailMetrics.OUTCOME_FAILURE);
        }

        @Test
        @DisplayName("A connection that drops under the MOVE keeps the record")
        void droppedMoveKeepsTheRecord() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetOpens(true);
            doThrow(new FolderClosedException(folder, "connection reset")).when(folder)
                    .moveMessages(any(Message[].class), eq(dest));

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verifyRecordKept();
            verify(metrics).recordMove(MailMetrics.OUTCOME_FAILURE);
        }

        @Test
        @DisplayName("A MOVE the server answers NO is refused: the record stays to bring the message back")
        void refusedMoveMarksTheRecordRefused() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetOpens(true);
            doThrow(new MessagingException("MOVE failed", new CommandFailedException("NO [OVERQUOTA] MOVE failed")))
                    .when(folder).moveMessages(any(Message[].class), eq(dest));

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingMoves).markRefused(MOVE_ID);
            verify(pendingMoves, never()).settle(anyLong());
            verify(metrics).recordMove(MailMetrics.OUTCOME_FAILURE);
        }

        @Test
        @DisplayName("A target that no longer exists refuses the move")
        void missingTargetRefusesTheMove() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            when(folder.getStore()).thenReturn(store);
            when(connectionManager.openFolder(store, TRASH, Folder.READ_WRITE))
                    .thenThrow(new FolderNotFoundException(dest, "Trash does not exist"));

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingMoves).markRefused(MOVE_ID);
            verify(folder, never()).moveMessages(any(Message[].class), any(Folder.class));
        }

        @Test
        @DisplayName("A UID no longer in the folder settles the move: what the user asked for holds")
        void goneMessageSettlesTheMove() throws Exception {
            waiting(move(TRASH));
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(folder.getMessageByUID(UID)).thenReturn(null);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingMoves).settle(MOVE_ID);
            verify(connectionManager, never()).openFolder(any(), anyString(), anyInt());
        }

        @Test
        @DisplayName("A UID fetched under another UIDVALIDITY is never moved: it names another message now")
        void uidOfAnotherUidValidityIsNotMoved() throws Exception {
            waiting(move(TRASH));
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY + 1);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder, never()).getMessageByUID(anyLong());
            verify(pendingMoves).settle(MOVE_ID);
            verify(pendingMoves, never()).markRefused(anyLong());
        }

        @Test
        @DisplayName("A folder gone from the server drops the moves out of it")
        void goneFolderDropsItsMoves() {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, INBOX, UID)).thenReturn(List.of(move(TRASH)));
            doThrow(new ResourceNotFoundException("Folder 'INBOX' was not found on the server.",
                    "error.folder.notFoundOnServer")).when(folderExecutor)
                    .executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any());

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingMoves).settle(MOVE_ID);
            verify(pendingMoves, never()).markRefused(anyLong());
        }

        @Test
        @DisplayName("A folder the server opens read-only refuses every move out of it")
        void readOnlyFolderRefusesItsMoves() {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, INBOX, UID)).thenReturn(List.of(move(TRASH)));
            doThrow(new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "Failed",
                    new ReadOnlyFolderException(folder, "Cannot open in desired mode"))).when(folderExecutor)
                    .executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any());

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingMoves).markRefused(MOVE_ID);
            verify(pendingMoves, never()).settle(anyLong());
        }

        @Test
        @DisplayName("Without MOVE: the target's UIDNEXT is recorded before the COPY, then \\Deleted and UID EXPUNGE")
        void copyRecordsTheTargetBeforeCopying() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetOpens(false);
            when(dest.getUIDValidity()).thenReturn(5L);
            when(dest.getUIDNext()).thenReturn(50L);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            InOrder order = inOrder(pendingMoves, folder, message);
            order.verify(pendingMoves).recordCopyTarget(MOVE_ID, 5L, 50L);
            order.verify(folder).copyMessages(new Message[]{message}, dest);
            order.verify(message).setFlag(Flags.Flag.DELETED, true);
            order.verify(folder).expunge(new Message[]{message});
            order.verify(pendingMoves).settle(MOVE_ID);
            verify(folder, never()).moveMessages(any(Message[].class), any(Folder.class));
        }

        @Test
        @DisplayName("A retried COPY whose copy already landed above the recorded UIDNEXT is not copied again")
        void copyThatLandedIsNotCopiedAgain() throws Exception {
            waiting(move(TRASH).withCopyTarget(5L, 50L));
            sourceHoldsTheMessage();
            targetOpens(false);
            when(dest.getUIDValidity()).thenReturn(5L);
            when(message.getHeader("Message-ID")).thenReturn(new String[]{"<a@example.com>"});
            Message copy = mock(Message.class);
            when(dest.getMessagesByUID(50L, UIDFolder.MAXUID)).thenReturn(new Message[]{copy});
            when(dest.getUID(copy)).thenReturn(51L);
            when(dest.search(any(HeaderTerm.class), eq(new Message[]{copy}))).thenReturn(new Message[]{copy});

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder, never()).copyMessages(any(Message[].class), any(Folder.class));
            verify(pendingMoves, never()).recordCopyTarget(anyLong(), anyLong(), anyLong());
            verify(message).setFlag(Flags.Flag.DELETED, true);
            verify(folder).expunge(new Message[]{message});
            verify(pendingMoves).settle(MOVE_ID);
        }

        @Test
        @DisplayName("A message the target held before the first COPY does not count as the copy")
        void aMessageBelowTheRecordedUidNextIsNotTheCopy() throws Exception {
            waiting(move(TRASH).withCopyTarget(5L, 50L));
            sourceHoldsTheMessage();
            targetOpens(false);
            when(dest.getUIDValidity()).thenReturn(5L);
            when(message.getHeader("Message-ID")).thenReturn(new String[]{"<a@example.com>"});
            // 50:* names the folder's last message even when its UID is below 50.
            Message older = mock(Message.class);
            when(dest.getMessagesByUID(50L, UIDFolder.MAXUID)).thenReturn(new Message[]{older});
            when(dest.getUID(older)).thenReturn(48L);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(dest, never()).search(any(), any(Message[].class));
            verify(folder).copyMessages(new Message[]{message}, dest);
        }

        @Test
        @DisplayName("Without a Message-ID a retried COPY copies again: a duplicate at worst, never a loss")
        void aMessageWithoutMessageIdIsCopiedAgain() throws Exception {
            waiting(move(TRASH).withCopyTarget(5L, 50L));
            sourceHoldsTheMessage();
            targetOpens(false);
            when(dest.getUIDValidity()).thenReturn(5L);
            when(message.getHeader("Message-ID")).thenReturn(null);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(dest, never()).getMessagesByUID(anyLong(), anyLong());
            verify(folder).copyMessages(new Message[]{message}, dest);
            // The UIDNEXT of the first attempt still bounds every copy since.
            verify(pendingMoves, never()).recordCopyTarget(anyLong(), anyLong(), anyLong());
            verify(pendingMoves).settle(MOVE_ID);
        }

        @Test
        @DisplayName("A delete in the trash sets \\Deleted, expunges and settles its record")
        void purgeExpungesAndSettlesTheRecord() throws Exception {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, TRASH, UID)).thenReturn(List.of(move(null)));
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(folder.getMessageByUID(UID)).thenReturn(message);
            stubExecutorRuns(TRASH);

            service.hardDeleteAsync(ACCOUNT_ID, TRASH, UID);

            verify(message).setFlag(Flags.Flag.DELETED, true);
            verify(folder).expunge();
            verify(pendingMoves).settle(MOVE_ID);
            verify(metrics).recordPurge(MailMetrics.OUTCOME_SUCCESS);
            verify(folderListCache).invalidate(ACCOUNT_ID);
        }

        @Test
        @DisplayName("A delete in the trash whose connection fails keeps its record")
        void purgeConnectionFailureKeepsTheRecord() {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, TRASH, UID)).thenReturn(List.of(move(null)));
            doThrow(new MailConnectionException("Critical IMAP error", new IOException("Connection refused")))
                    .when(folderExecutor).executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(TRASH), any());

            service.hardDeleteAsync(ACCOUNT_ID, TRASH, UID);

            verifyRecordKept();
            verify(metrics).recordPurge(MailMetrics.OUTCOME_FAILURE);
            verify(folderListCache, never()).invalidate(ACCOUNT_ID);
        }

        @Test
        @DisplayName("The sync's replay opens nothing when no move waits")
        void replayWithNothingWaitingOpensNothing() {
            when(pendingMoves.countWaiting(ACCOUNT_ID, INBOX)).thenReturn(0L);

            service.replayPendingMoves(ACCOUNT_ID, INBOX);

            verify(folderExecutor, never()).executeReadWrite(any(), any(), any(), any());
        }

        @Test
        @DisplayName("The sync's replay never throws: a failure keeps the records for the next cycle")
        void replayFailureKeepsTheRecords() {
            when(pendingMoves.countWaiting(ACCOUNT_ID, INBOX)).thenReturn(1L);
            doThrow(new MailConnectionException("Critical IMAP error", new IOException("Connection refused")))
                    .when(folderExecutor).executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any());

            service.replayPendingMoves(ACCOUNT_ID, INBOX);

            verifyRecordKept();
        }

        @Test
        @DisplayName("The account's replay carries out every folder with a move waiting, the user's own included")
        void accountReplayCoversEveryFolder() {
            when(pendingMoves.findFoldersWithWaiting(ACCOUNT_ID)).thenReturn(List.of(INBOX, "Projects"));

            service.replayAllPendingMoves(ACCOUNT_ID);

            verify(pendingMoves).countWaiting(ACCOUNT_ID, INBOX);
            verify(pendingMoves).countWaiting(ACCOUNT_ID, "Projects");
        }

        private PendingServerMoveEntity move(@Nullable String target) {
            return new PendingServerMoveEntity(MOVE_ID, ACCOUNT_ID, target == null ? TRASH : INBOX, UID_VALIDITY, UID,
                    target);
        }

        private void waiting(PendingServerMoveEntity move) {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, INBOX, UID)).thenReturn(List.of(move));
            // What ImapFolderExecutor makes of a MessagingException the action throws.
            when(folderExecutor.executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(INBOX), any()))
                    .thenAnswer(invocation -> {
                        try {
                            return invocation.<ImapFolderAction<?>>getArgument(3).apply(folder, folder);
                        } catch (MessagingException e) {
                            throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "Failed", e);
                        }
                    });
        }

        private void sourceHoldsTheMessage() throws MessagingException {
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(folder.getMessageByUID(UID)).thenReturn(message);
        }

        private void targetOpens(boolean move) throws MessagingException {
            when(folder.getStore()).thenReturn(store);
            when(folder.doCommand(any())).thenReturn(move);
            when(connectionManager.openFolder(store, TRASH, Folder.READ_WRITE)).thenReturn(dest);
            when(dest.isOpen()).thenReturn(true);
        }

        private void stubExecutorRuns(String folderName) {
            when(folderExecutor.executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(folderName), any()))
                    .thenAnswer(invocation -> invocation.<ImapFolderAction<?>>getArgument(3).apply(folder, folder));
        }

        private void verifyRecordKept() {
            verify(pendingMoves, never()).settle(anyLong());
            verify(pendingMoves, never()).markRefused(anyLong());
        }
    }

    /**
     * Idempotency contract: when the draft UID is already gone (a concurrent
     * cleanup path — e.g. the send handler's move-to-trash racing the autosave
     * {@code replaces} delete — removed it first) the postcondition "absent from
     * folder" already holds. So hardDelete must NOT expunge and must NOT warn — the
     * missing UID is a no-op success, not the anomaly the old WARN implied.
     */
    @Test
    void hardDeleteIsIdempotentAndDoesNotWarnWhenUidAlreadyGone() throws Exception {
        ImapActionService service = service(new FolderListCache());
        Folder folder = mock(Folder.class);
        UIDFolder uidFolder = mock(UIDFolder.class);
        when(uidFolder.getMessageByUID(DRAFT_UID)).thenReturn(null);
        stubExecutorRunsAction(folder, uidFolder);

        ListAppender<ILoggingEvent> appender = attachAppender();
        boolean result;
        try {
            result = service.hardDelete(ACCOUNT_ID, DRAFTS, DRAFT_UID);
        } finally {
            detachAppender(appender);
        }

        // The postcondition "absent from folder" already holds — a no-op success.
        assertThat(result).isTrue();
        verify(folder, never()).expunge();
        assertThat(appender.list).noneMatch(e -> e.getLevel() == Level.WARN);
    }

    @Test
    void hardDeleteExpungesAndLogsWhenMessageIsPresent() throws Exception {
        ImapActionService service = service(new FolderListCache());
        Folder folder = mock(Folder.class);
        UIDFolder uidFolder = mock(UIDFolder.class);
        Message msg = mock(Message.class);
        when(uidFolder.getMessageByUID(DRAFT_UID)).thenReturn(msg);
        stubExecutorRunsAction(folder, uidFolder);

        ListAppender<ILoggingEvent> appender = attachAppender();
        boolean result;
        try {
            result = service.hardDelete(ACCOUNT_ID, DRAFTS, DRAFT_UID);
        } finally {
            detachAppender(appender);
        }

        assertThat(result).isTrue();
        verify(msg).setFlag(Flags.Flag.DELETED, true);
        verify(folder).expunge();
        assertThat(appender.list).anyMatch(
                e -> e.getLevel() == Level.INFO && e.getFormattedMessage().contains("Hard delete of UID " + DRAFT_UID));
    }

    /**
     * Makes the mocked executor actually run the supplied folder action against the
     * given mocks.
     */
    private void stubExecutorRunsAction(Folder folder, UIDFolder uidFolder) {
        when(folderExecutor.executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(DRAFTS), any()))
                .thenAnswer(invocation -> {
                    ImapFolderAction<?> action = invocation.getArgument(3);
                    return action.apply(folder, uidFolder);
                });
    }

    private ListAppender<ILoggingEvent> attachAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(ImapActionService.class);
        logger.setLevel(Level.DEBUG);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private void detachAppender(ListAppender<ILoggingEvent> appender) {
        Logger logger = (Logger) LoggerFactory.getLogger(ImapActionService.class);
        logger.detachAppender(appender);
        logger.setLevel(null);
    }
}
