package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.FolderClosedException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.ReadOnlyFolderException;
import jakarta.mail.UIDFolder;

import org.eclipse.angus.mail.iap.CommandFailedException;
import org.eclipse.angus.mail.iap.Response;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol;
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
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagRow;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagWriteRepository;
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
    private SyncStateService syncStateService;

    private ImapActionService service(FolderListCache folderListCache) {
        SyncProperties sync = new SyncProperties(100, 2, Duration.ofMinutes(5), Duration.ofSeconds(10), 50, 30, 300, 4,
                256, 200, Duration.ofMinutes(30), Duration.ofSeconds(30), Duration.ofHours(1));
        // ImapActionService reads only mailProps.sync().batchSize().
        return new ImapActionService(folderExecutor, connectionManager, metrics, folderListCache, pendingFlagWrites,
                syncStateService, new MailClientProperties(null, null, sync, null));
    }

    /**
     * What Angus throws for a tagged NO to a command: the line rides on the cause.
     */
    private static MessagingException no(String line) {
        return new MessagingException(line, new CommandFailedException(new Response(line)));
    }

    @Test
    void moveOnServerAsyncShouldRecordFailureWhenExecutorThrowsBeforeAction() {
        ImapActionService service = service(new FolderListCache());
        doThrow(new RuntimeException("connection down")).when(folderExecutor).executeReadWrite(eq(7L),
                eq(Lane.BACKGROUND), eq("INBOX"), any());

        service.moveOnServerAsync(7L, "INBOX", "Archive", 42L, null);

        verify(metrics).recordMove(MailMetrics.OUTCOME_FAILURE);
    }

    /**
     * A move deletes the local row, and with it the mark of a flag the server has
     * not stored yet (#1063), so the move carries those flags itself.
     */
    @Nested
    @DisplayName("Moving a message whose flags wait for the server")
    class MoveWithWaitingFlags {

        private static final long UID = 42L;
        private static final long UID_VALIDITY = 3L;

        private final Folder source = mock(Folder.class);
        private final UIDFolder uidSource = mock(UIDFolder.class);
        private final Message message = mock(Message.class);
        private ImapActionService service;

        @BeforeEach
        void setUp() throws Exception {
            service = service(new FolderListCache());
            when(uidSource.getMessageByUID(UID)).thenReturn(message);
            when(folderExecutor.executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"), any()))
                    .thenAnswer(invocation -> invocation.<ImapFolderAction<?>>getArgument(3).apply(source, uidSource));
        }

        @Test
        @DisplayName("Stores the waiting flags before the move, so they travel with the message")
        void storesWaitingFlagsBeforeTheMove() throws Exception {
            when(uidSource.getUIDValidity()).thenReturn(UID_VALIDITY);
            PendingFlagRow waiting = new PendingFlagRow(UID, UID_VALIDITY, true, true, false, false, false, false);

            service.moveOnServerAsync(ACCOUNT_ID, "INBOX", "Archive", UID, waiting);

            InOrder order = inOrder(message, source);
            order.verify(message).setFlag(Flags.Flag.SEEN, true);
            order.verify(source).copyMessages(new Message[]{message}, null);
            verify(message, never()).setFlag(eq(Flags.Flag.FLAGGED), anyBoolean());
            verify(metrics).recordMove(MailMetrics.OUTCOME_SUCCESS);
        }

        @Test
        @DisplayName("A refused flag does not stop the move")
        void refusedFlagStillMoves() throws Exception {
            when(uidSource.getUIDValidity()).thenReturn(UID_VALIDITY);
            doThrow(no("A7 NO [UNAVAILABLE] Temporary failure")).when(message).setFlag(Flags.Flag.SEEN, true);
            PendingFlagRow waiting = new PendingFlagRow(UID, UID_VALIDITY, true, true, false, false, false, false);

            service.moveOnServerAsync(ACCOUNT_ID, "INBOX", "Archive", UID, waiting);

            verify(source).copyMessages(new Message[]{message}, null);
            verify(metrics).recordMove(MailMetrics.OUTCOME_SUCCESS);
        }

        @Test
        @DisplayName("Flags of a UID fetched under another UIDVALIDITY are not stored")
        void otherUidValidityStoresNoFlag() throws Exception {
            when(uidSource.getUIDValidity()).thenReturn(UID_VALIDITY + 1);
            PendingFlagRow waiting = new PendingFlagRow(UID, UID_VALIDITY, true, true, false, false, false, false);

            service.moveOnServerAsync(ACCOUNT_ID, "INBOX", "Archive", UID, waiting);

            verify(message, never()).setFlag(eq(Flags.Flag.SEEN), anyBoolean());
            verify(source).copyMessages(new Message[]{message}, null);
        }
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
        // Raised while the stubbed executor runs the action, as the lane is held then.
        private final AtomicBoolean laneHeld = new AtomicBoolean();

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
            verify(syncStateService, never()).forgetModseqBaseline(anyLong(), anyString());
        }

        @Test
        @DisplayName("The marks are settled before the lane is released, so no sync reconciles in between")
        void marksAreSettledWhileTheLaneIsHeld() throws Exception {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID))
                    .thenReturn(List.of(seenRow(UID, UID_VALIDITY, true)));
            serverHolds(UID_VALIDITY, new long[]{UID}, message);
            AtomicBoolean clearedInLane = new AtomicBoolean();
            AtomicBoolean deletedInLane = new AtomicBoolean();
            doAnswer(invocation -> {
                clearedInLane.set(laneHeld.get());
                return 1;
            }).when(pendingFlagWrites).clearSeen(ACCOUNT_ID, INBOX, List.of(UID), true);
            doAnswer(invocation -> {
                deletedInLane.set(laneHeld.get());
                return 1;
            }).when(pendingFlagWrites).deleteSettled();

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            assertThat(clearedInLane).as("mark cleared while the lane is held").isTrue();
            assertThat(deletedInLane).as("settled row deleted while the lane is held").isTrue();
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
            // The server kept its value and the message did not change there: only a full
            // compare brings that value back on a CONDSTORE or QRESYNC server.
            verify(syncStateService).forgetModseqBaseline(ACCOUNT_ID, INBOX);
        }

        @Test
        @DisplayName("A NO with a response code of its own, not a passing one, settles the change too")
        void refusalWithAnotherCodeClearsTheMark() throws Exception {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID))
                    .thenReturn(List.of(seenRow(UID, UID_VALIDITY, true)));
            serverHolds(UID_VALIDITY, new long[]{UID}, message);
            doThrow(no("A7 NO [CANNOT] Flags cannot be changed here")).when(folder).setFlags(any(Message[].class),
                    any(Flags.class), eq(true));

            service.writePendingFlagsAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingFlagWrites).clearSeen(ACCOUNT_ID, INBOX, List.of(UID), true);
            verify(syncStateService).forgetModseqBaseline(ACCOUNT_ID, INBOX);
        }

        @Test
        @DisplayName("A NO that says the refusal passes keeps the mark, like a connection that went away")
        void transientRefusalKeepsTheMark() throws Exception {
            when(pendingFlagWrites.findPendingOfUid(ACCOUNT_ID, INBOX, UID))
                    .thenReturn(List.of(seenRow(UID, UID_VALIDITY, true)));
            when(uidFolder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(uidFolder.getMessagesByUID(new long[]{UID})).thenReturn(new Message[]{message});
            doThrow(no("A7 NO [UNAVAILABLE] Temporary failure")).when(folder).setFlags(any(Message[].class),
                    any(Flags.class), eq(true));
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
            verify(syncStateService, never()).forgetModseqBaseline(anyLong(), anyString());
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
            verify(syncStateService).forgetModseqBaseline(ACCOUNT_ID, INBOX);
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
            // The UIDs are looked up in batches of the same size, not in one command.
            verify(uidFolder).getMessagesByUID(new long[]{1L, 2L});
            verify(uidFolder).getMessagesByUID(new long[]{3L, 4L});
            verify(uidFolder).getMessagesByUID(new long[]{5L});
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
            verify(syncStateService, never()).forgetModseqBaseline(anyLong(), anyString());
        }

        /**
         * The server holds {@code messages[i]} under {@code uids[i]}, null where it has
         * none, and answers a lookup of any subset of them, in the order asked.
         */
        private void serverHolds(long uidValidity, long[] uids, Message... messages) throws MessagingException {
            Map<Long, Message> held = new HashMap<>();
            for (int i = 0; i < uids.length; i++) {
                held.put(uids[i], messages[i]);
            }
            when(uidFolder.getUIDValidity()).thenReturn(uidValidity);
            when(uidFolder.getMessagesByUID(any(long[].class))).thenAnswer(invocation -> Arrays
                    .stream(invocation.<long[]>getArgument(0)).mapToObj(held::get).toArray(Message[]::new));
            stubExecutorRuns(INBOX);
        }

        private void stubExecutorRuns(String folderName) {
            when(folderExecutor.executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(folderName), any()))
                    .thenAnswer(invocation -> {
                        laneHeld.set(true);
                        try {
                            return invocation.<ImapFolderAction<?>>getArgument(3).apply(folder, uidFolder);
                        } finally {
                            laneHeld.set(false);
                        }
                    });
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

    @Test
    void moveOnServerAsyncShouldUseReadWriteSourceFolder() {
        ImapActionService service = service(new FolderListCache());

        service.moveOnServerAsync(7L, "INBOX", "Archive", 42L, null);

        verify(folderExecutor).executeReadWrite(eq(7L), eq(Lane.BACKGROUND), eq("INBOX"), any());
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
     * With UIDPLUS the delete names its message (RFC 4315 UID EXPUNGE), so the
     * other messages a client marked {@code \Deleted} in the folder stay (#1067).
     * The capability is read off the folder's own connection.
     */
    @Test
    void hardDeleteExpungesOnlyItsMessageWhereTheServerHasUidplus() throws Exception {
        ImapActionService service = service(new FolderListCache());
        IMAPFolder folder = imapFolderAdvertisingUidplus(true);
        Message msg = mock(Message.class);
        when(folder.getMessageByUID(DRAFT_UID)).thenReturn(msg);
        stubExecutorRunsAction(folder, folder);

        boolean result = service.hardDelete(ACCOUNT_ID, DRAFTS, DRAFT_UID);

        assertThat(result).isTrue();
        verify(msg).setFlag(Flags.Flag.DELETED, true);
        verify(folder).expunge(new Message[]{msg});
        verify(folder, never()).expunge();
    }

    /**
     * Without UIDPLUS a plain EXPUNGE is the only way to remove the message, and it
     * takes the folder's other {@code \Deleted} messages with it. Pinned so that
     * the delete keeps working there rather than leaving its message marked.
     */
    @Test
    void hardDeleteFallsBackToAPlainExpungeWithoutUidplus() throws Exception {
        ImapActionService service = service(new FolderListCache());
        IMAPFolder folder = imapFolderAdvertisingUidplus(false);
        Message msg = mock(Message.class);
        when(folder.getMessageByUID(DRAFT_UID)).thenReturn(msg);
        stubExecutorRunsAction(folder, folder);

        boolean result = service.hardDelete(ACCOUNT_ID, DRAFTS, DRAFT_UID);

        assertThat(result).isTrue();
        verify(folder).expunge();
        verify(folder, never()).expunge(any(Message[].class));
    }

    /**
     * A server with neither MOVE nor UIDPLUS: the COPY fallback used to send UID
     * EXPUNGE regardless, which Angus refuses without UIDPLUS, so the move was
     * logged as failed and only the executor's expunging close completed it. That
     * close expunges nothing now, so the fallback has to finish the move itself.
     */
    @Test
    void moveWithoutMoveOrUidplusCompletesWithAPlainExpunge() throws Exception {
        ImapActionService service = service(new FolderListCache());
        IMAPFolder source = imapFolderAdvertisingUidplus(false);
        Folder destination = mock(Folder.class);
        Message msg = mock(Message.class);
        when(source.getMessageByUID(42L)).thenReturn(msg);
        when(connectionManager.openFolder(any(), eq("Archive"), eq(Folder.READ_WRITE))).thenReturn(destination);
        doThrow(new MessagingException("MOVE not supported")).when(source).moveMessages(any(), eq(destination));
        when(folderExecutor.executeReadWrite(eq(7L), eq(Lane.BACKGROUND), eq("INBOX"), any()))
                .thenAnswer(invocation -> {
                    ImapFolderAction<?> action = invocation.getArgument(3);
                    return action.apply(source, source);
                });

        service.moveOnServerAsync(7L, "INBOX", "Archive", 42L, null);

        verify(source).copyMessages(new Message[]{msg}, destination);
        verify(msg).setFlag(Flags.Flag.DELETED, true);
        verify(source).expunge();
        verify(metrics).recordMove(MailMetrics.OUTCOME_SUCCESS);
    }

    /**
     * An Angus folder whose connection does or does not advertise UIDPLUS. The
     * protocol command the service hands {@link IMAPFolder#doCommand} is run
     * against a protocol mock, so the test sees what the service asks for rather
     * than a canned answer.
     */
    private static IMAPFolder imapFolderAdvertisingUidplus(boolean uidplus) throws Exception {
        IMAPFolder folder = mock(IMAPFolder.class);
        IMAPProtocol protocol = mock(IMAPProtocol.class);
        when(protocol.hasCapability("UIDPLUS")).thenReturn(uidplus);
        when(folder.doCommand(any())).thenAnswer(invocation -> {
            IMAPFolder.ProtocolCommand command = invocation.getArgument(0);
            return command.doCommand(protocol);
        });
        return folder;
    }

    @Test
    void hardDeleteAsyncRecordsSuccessAndInvalidatesFolderListOnPurge() throws Exception {
        FolderListCache folderListCache = mock(FolderListCache.class);
        ImapActionService service = service(folderListCache);
        Folder folder = mock(Folder.class);
        UIDFolder uidFolder = mock(UIDFolder.class);
        Message msg = mock(Message.class);
        when(uidFolder.getMessageByUID(DRAFT_UID)).thenReturn(msg);
        stubExecutorRunsAction(folder, uidFolder);

        service.hardDeleteAsync(ACCOUNT_ID, DRAFTS, DRAFT_UID);

        verify(folder).expunge();
        verify(metrics).recordPurge(MailMetrics.OUTCOME_SUCCESS);
        verify(folderListCache).invalidate(ACCOUNT_ID);
    }

    @Test
    void hardDeleteAsyncRecordsFailureWhenExpungeFails() throws Exception {
        FolderListCache folderListCache = mock(FolderListCache.class);
        ImapActionService service = service(folderListCache);
        Folder folder = mock(Folder.class);
        UIDFolder uidFolder = mock(UIDFolder.class);
        Message msg = mock(Message.class);
        when(uidFolder.getMessageByUID(DRAFT_UID)).thenReturn(msg);
        doThrow(new jakarta.mail.MessagingException("EXPUNGE failed")).when(folder).expunge();
        stubExecutorRunsAction(folder, uidFolder);

        service.hardDeleteAsync(ACCOUNT_ID, DRAFTS, DRAFT_UID);

        verify(metrics).recordPurge(MailMetrics.OUTCOME_FAILURE);
        verify(folderListCache, never()).invalidate(ACCOUNT_ID);
    }

    @Test
    void hardDeleteAsyncRecordsFailureWhenExecutorThrows() {
        FolderListCache folderListCache = mock(FolderListCache.class);
        ImapActionService service = service(folderListCache);
        doThrow(new RuntimeException("connection down")).when(folderExecutor).executeReadWrite(eq(ACCOUNT_ID),
                eq(Lane.BACKGROUND), eq(DRAFTS), any());

        service.hardDeleteAsync(ACCOUNT_ID, DRAFTS, DRAFT_UID);

        verify(metrics).recordPurge(MailMetrics.OUTCOME_FAILURE);
        verify(folderListCache, never()).invalidate(ACCOUNT_ID);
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
