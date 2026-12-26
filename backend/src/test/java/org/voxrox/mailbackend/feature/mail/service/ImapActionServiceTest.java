package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.LongStream;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.FolderClosedException;
import jakarta.mail.FolderNotFoundException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.ReadOnlyFolderException;
import jakarta.mail.UIDFolder;
import jakarta.mail.search.HeaderTerm;

import org.eclipse.angus.mail.iap.BadCommandException;
import org.eclipse.angus.mail.iap.CommandFailedException;
import org.eclipse.angus.mail.iap.Response;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol;
import org.eclipse.angus.mail.imap.protocol.IMAPResponse;
import org.eclipse.angus.mail.imap.protocol.Status;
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
import org.springframework.http.HttpStatus;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.config.mail.SyncProperties;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailConnectionException;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.dto.FolderEmptyPreviewResponse;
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

    @Mock
    private FolderCountCache folderCountCache;

    @Mock
    private SyncStateService syncStateService;

    @Mock
    private MessageService messageService;

    /** Real: the emptying tests assert what it refuses while a folder empties. */
    private final FolderEmptyingGuard emptyingGuard = new FolderEmptyingGuard();

    private ImapActionService service(FolderListCache folderListCache) {
        SyncProperties sync = new SyncProperties(100, 2, Duration.ofMinutes(5), Duration.ofSeconds(10), 50, 30, 300, 4,
                256, 200, Duration.ofMinutes(30), Duration.ofSeconds(30), Duration.ofHours(1), 500);
        // ImapActionService reads only mailProps.sync().batchSize().
        return new ImapActionService(folderExecutor, connectionManager, metrics, folderListCache, folderCountCache,
                pendingFlagWrites, pendingMoves, syncStateService, messageService,
                new MailClientProperties(null, null, sync, null), emptyingGuard, new RefusedMoves(pendingMoves));
    }

    /**
     * What Angus throws for a tagged NO to a command: the line rides on the cause.
     */
    private static MessagingException no(String line) {
        return new MessagingException(line, new CommandFailedException(new Response(line)));
    }

    /**
     * Makes an Angus folder mock answer capability questions as a server
     * advertising exactly {@code capabilities} would. The protocol command the
     * service hands {@link IMAPFolder#doCommand} is run against a protocol mock, so
     * the test sees what the service asks for rather than a canned answer.
     */
    private static void advertises(IMAPFolder folder, String... capabilities) throws Exception {
        IMAPProtocol protocol = mock(IMAPProtocol.class);
        List<String> advertised = List.of(capabilities);
        when(protocol.hasCapability(anyString()))
                .thenAnswer(invocation -> advertised.contains(invocation.<String>getArgument(0)));
        when(folder.doCommand(any())).thenAnswer(invocation -> {
            IMAPFolder.ProtocolCommand command = invocation.getArgument(0);
            return command.doCommand(protocol);
        });
    }

    /**
     * A server that expunges a message on the STORE that marks it {@code \Deleted}
     * and reports the {@code EXPUNGE} in that STORE's answer, as seznam.cz does
     * (#1075): from then on Angus knows the message as expunged.
     */
    private static void theStoreExpunges(Message msg) throws MessagingException {
        AtomicBoolean expunged = new AtomicBoolean();
        when(msg.isExpunged()).thenAnswer(invocation -> expunged.get());
        doAnswer(invocation -> {
            expunged.set(true);
            return null;
        }).when(msg).setFlag(Flags.Flag.DELETED, true);
    }

    /**
     * The rest of seznam.cz as #1075 met it: it advertises UIDPLUS, and a
     * {@code UID EXPUNGE} of a message Angus knows as expunged goes out as
     * {@code UID EXPUNGE null}, since Angus leaves such a message out of the UID
     * set, and comes back as the server's BAD. Lenient: a client that saw the
     * expunge asks for neither.
     */
    private static void uidExpungeOfItIsBad(IMAPFolder folder, Message msg) throws Exception {
        IMAPProtocol protocol = mock(IMAPProtocol.class);
        lenient().when(protocol.hasCapability(anyString()))
                .thenAnswer(invocation -> "UIDPLUS".equals(invocation.getArgument(0)));
        lenient().when(folder.doCommand(any())).thenAnswer(invocation -> {
            IMAPFolder.ProtocolCommand command = invocation.getArgument(0);
            return command.doCommand(protocol);
        });
        lenient().doThrow(bad("A6 BAD mtd: internal error: Bad sequence set.")).when(folder)
                .expunge(new Message[]{msg});
    }

    /**
     * What Angus throws for a tagged BAD to a command.
     */
    private static MessagingException bad(String line) {
        return new MessagingException(line, new BadCommandException(new Response(line)));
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
            targetNamed("MOVE");

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder).moveMessages(new Message[]{message}, dest);
            // The count first: with the record gone, nothing takes the message off it.
            InOrder order = inOrder(folderCountCache, pendingMoves);
            order.verify(folderCountCache).invalidate(ACCOUNT_ID, INBOX);
            order.verify(pendingMoves).settle(MOVE_ID);
            verify(metrics).recordMove(MailMetrics.OUTCOME_SUCCESS);
            verify(folderListCache).invalidate(ACCOUNT_ID);
        }

        /*
         * MOVE names the target without selecting it. Opening the target took a second
         * connection, as the source holds the one Angus keeps pooled: a sign-in per
         * message moved (ImapConnectionReuseGreenMailIT).
         */
        @Test
        @DisplayName("IMAP MOVE leaves the target closed")
        void moveLeavesTheTargetClosed() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetNamed("MOVE");

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(connectionManager, never()).openFolder(any(), anyString(), anyInt());
            verify(dest, never()).open(anyInt());
            verify(folder).moveMessages(new Message[]{message}, dest);
        }

        /*
         * The move deleted the local row, and with it the mark of a flag the server had
         * not stored yet, so the record carries the flag and the move stores it first.
         */
        @Test
        @DisplayName("Stores the flags the record took from the row before the move, so they travel with it")
        void storesTheRecordsWaitingFlagsBeforeTheMove() throws Exception {
            waiting(move(TRASH).withWaitingFlags(true, null, false));
            sourceHoldsTheMessage();
            targetNamed("MOVE");

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            InOrder order = inOrder(message, folder, pendingMoves);
            order.verify(message).setFlag(Flags.Flag.SEEN, true);
            order.verify(message).setFlag(Flags.Flag.ANSWERED, false);
            order.verify(folder).moveMessages(new Message[]{message}, dest);
            order.verify(pendingMoves).settle(MOVE_ID);
            verify(message, never()).setFlag(eq(Flags.Flag.FLAGGED), anyBoolean());
        }

        @Test
        @DisplayName("A flag the server refuses for good does not stop the move")
        void flagRefusedForGoodStillMoves() throws Exception {
            waiting(move(TRASH).withWaitingFlags(true, null, null));
            sourceHoldsTheMessage();
            targetNamed("MOVE");
            doThrow(no("A7 NO [CANNOT] Flag not allowed")).when(message).setFlag(Flags.Flag.SEEN, true);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder).moveMessages(new Message[]{message}, dest);
            verify(pendingMoves).settle(MOVE_ID);
            verify(metrics).recordMove(MailMetrics.OUTCOME_SUCCESS);
        }

        @Test
        @DisplayName("A NO to a flag that says the refusal passes keeps the record, and the move waits for it")
        void flagRefusedForNowKeepsTheRecord() throws Exception {
            waiting(move(TRASH).withWaitingFlags(true, null, null));
            sourceHoldsTheMessage();
            doThrow(no("A7 NO [UNAVAILABLE] Temporary failure")).when(message).setFlag(Flags.Flag.SEEN, true);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(connectionManager, never()).openFolder(any(), anyString(), anyInt());
            verify(folder, never()).moveMessages(any(Message[].class), any(Folder.class));
            verifyRecordKept();
            verify(metrics).recordMove(MailMetrics.OUTCOME_FAILURE);
        }

        @Test
        @DisplayName("A delete in the trash stores no flag: the message is expunged")
        void purgeStoresNoFlag() throws Exception {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, TRASH, UID))
                    .thenReturn(List.of(move(null).withWaitingFlags(true, true, null)));
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(folder.getMessageByUID(UID)).thenReturn(message);
            stubExecutorRuns(TRASH);

            service.hardDeleteAsync(ACCOUNT_ID, TRASH, UID);

            verify(message, never()).setFlag(eq(Flags.Flag.SEEN), anyBoolean());
            verify(message, never()).setFlag(eq(Flags.Flag.FLAGGED), anyBoolean());
            verify(message).setFlag(Flags.Flag.DELETED, true);
            verify(pendingMoves).settle(MOVE_ID);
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
            targetNamed("MOVE");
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
            targetNamed("MOVE");
            doThrow(new MessagingException("MOVE failed", new CommandFailedException("NO [OVERQUOTA] MOVE failed")))
                    .when(folder).moveMessages(any(Message[].class), eq(dest));

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingMoves).markRefused(MOVE_ID);
            verify(pendingMoves, never()).settle(anyLong());
            verify(metrics).recordMove(MailMetrics.OUTCOME_FAILURE);
        }

        @Test
        @DisplayName("A MOVE answered by a NO that says the refusal passes keeps the record, like a dropped connection")
        void moveRefusedForNowKeepsTheRecord() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetNamed("MOVE");
            doThrow(no("A7 NO [UNAVAILABLE] Temporary failure")).when(folder).moveMessages(any(Message[].class),
                    eq(dest));

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verifyRecordKept();
            verify(metrics).recordMove(MailMetrics.OUTCOME_FAILURE);
        }

        // What Angus raises for a MOVE the server answers NO [TRYCREATE].
        @Test
        @DisplayName("A target that no longer exists refuses the MOVE")
        void missingTargetRefusesTheMove() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetNamed("MOVE");
            doThrow(new FolderNotFoundException(dest, "Trash does not exist")).when(folder)
                    .moveMessages(any(Message[].class), eq(dest));

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingMoves).markRefused(MOVE_ID);
            verify(pendingMoves, never()).settle(anyLong());
        }

        @Test
        @DisplayName("Without MOVE, a target that no longer exists refuses the move before any COPY")
        void missingTargetRefusesTheCopy() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            advertises(folder, "UIDPLUS");
            when(folder.getStore()).thenReturn(store);
            when(connectionManager.openFolder(store, TRASH, Folder.READ_WRITE))
                    .thenThrow(new FolderNotFoundException(dest, "Trash does not exist"));

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(pendingMoves).markRefused(MOVE_ID);
            verify(folder, never()).copyMessages(any(Message[].class), any(Folder.class));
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
            targetOpens("UIDPLUS");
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
            targetOpens("UIDPLUS");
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
            targetOpens("UIDPLUS");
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
            targetOpens("UIDPLUS");
            when(dest.getUIDValidity()).thenReturn(5L);
            when(message.getHeader("Message-ID")).thenReturn(null);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(dest, never()).getMessagesByUID(anyLong(), anyLong());
            verify(folder).copyMessages(new Message[]{message}, dest);
            // The UIDNEXT of the first attempt still bounds every copy since.
            verify(pendingMoves, never()).recordCopyTarget(anyLong(), anyLong(), anyLong());
            verify(pendingMoves).settle(MOVE_ID);
        }

        /*
         * Neither MOVE nor UIDPLUS: a plain EXPUNGE is the only way to finish the move,
         * and it takes the folder's other \Deleted messages with it (#1067). Angus
         * refuses UID EXPUNGE there, so sending it would fail the move on every
         * attempt.
         */
        @Test
        @DisplayName("Without MOVE or UIDPLUS the COPY is finished with a plain EXPUNGE")
        void copyWithoutUidplusFinishesWithAPlainExpunge() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetOpens();
            when(dest.getUIDValidity()).thenReturn(5L);
            when(dest.getUIDNext()).thenReturn(50L);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder).copyMessages(new Message[]{message}, dest);
            verify(message).setFlag(Flags.Flag.DELETED, true);
            verify(folder).expunge();
            verify(folder, never()).expunge(any(Message[].class));
            verify(pendingMoves).settle(MOVE_ID);
        }

        @Test
        @DisplayName("A delete in the trash sets \\Deleted, expunges only its message and settles its record")
        void purgeExpungesAndSettlesTheRecord() throws Exception {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, TRASH, UID)).thenReturn(List.of(move(null)));
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(folder.getMessageByUID(UID)).thenReturn(message);
            advertises(folder, "UIDPLUS");
            stubExecutorRuns(TRASH);

            service.hardDeleteAsync(ACCOUNT_ID, TRASH, UID);

            InOrder order = inOrder(message, folder, pendingMoves);
            order.verify(message).setFlag(Flags.Flag.DELETED, true);
            order.verify(folder).expunge(new Message[]{message});
            order.verify(pendingMoves).settle(MOVE_ID);
            verify(folder, never()).expunge();
            verify(metrics).recordPurge(MailMetrics.OUTCOME_SUCCESS);
            verify(folderListCache).invalidate(ACCOUNT_ID);
        }

        @Test
        @DisplayName("A delete in the trash without UIDPLUS falls back to a plain EXPUNGE")
        void purgeWithoutUidplusExpungesTheFolder() throws Exception {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, TRASH, UID)).thenReturn(List.of(move(null)));
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(folder.getMessageByUID(UID)).thenReturn(message);
            advertises(folder);
            stubExecutorRuns(TRASH);

            service.hardDeleteAsync(ACCOUNT_ID, TRASH, UID);

            verify(folder).expunge();
            verify(folder, never()).expunge(any(Message[].class));
            verify(pendingMoves).settle(MOVE_ID);
        }

        @Test
        @DisplayName("A delete in the trash that the server expunged on the STORE sends no UID EXPUNGE and is done")
        void purgeExpungedOnTheStoreIsDone() throws Exception {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, TRASH, UID)).thenReturn(List.of(move(null)));
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(folder.getMessageByUID(UID)).thenReturn(message);
            theStoreExpunges(message);
            uidExpungeOfItIsBad(folder, message);
            stubExecutorRuns(TRASH);

            service.hardDeleteAsync(ACCOUNT_ID, TRASH, UID);

            verify(folder, never()).expunge(any(Message[].class));
            verify(folder, never()).expunge();
            verify(pendingMoves).settle(MOVE_ID);
            verify(pendingMoves, never()).markRefused(anyLong());
            verify(metrics).recordPurge(MailMetrics.OUTCOME_SUCCESS);
            verify(metrics, never()).recordPurge(MailMetrics.OUTCOME_FAILURE);
        }

        @Test
        @DisplayName("A delete in the trash whose UID EXPUNGE the server answers BAD is refused")
        void purgeWhoseUidExpungeIsBadIsRefused() throws Exception {
            when(pendingMoves.findWaitingOfUid(ACCOUNT_ID, TRASH, UID)).thenReturn(List.of(move(null)));
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            when(folder.getMessageByUID(UID)).thenReturn(message);
            advertises(folder, "UIDPLUS");
            doThrow(bad("A6 BAD Bad sequence set.")).when(folder).expunge(new Message[]{message});
            stubExecutorRuns(TRASH);

            service.hardDeleteAsync(ACCOUNT_ID, TRASH, UID);

            verify(pendingMoves).markRefused(MOVE_ID);
            verify(pendingMoves, never()).settle(anyLong());
            verify(metrics).recordPurge(MailMetrics.OUTCOME_FAILURE);
        }

        @Test
        @DisplayName("Without MOVE, a source the server expunged on the STORE is not expunged again")
        void copyWhoseSourceWasExpungedOnTheStoreIsDone() throws Exception {
            waiting(move(TRASH));
            sourceHoldsTheMessage();
            targetOpens("UIDPLUS");
            when(dest.getUIDValidity()).thenReturn(5L);
            when(dest.getUIDNext()).thenReturn(50L);
            theStoreExpunges(message);

            service.moveOnServerAsync(ACCOUNT_ID, INBOX, UID);

            verify(folder).copyMessages(new Message[]{message}, dest);
            verify(folder, never()).expunge(any(Message[].class));
            verify(folder, never()).expunge();
            verify(pendingMoves).settle(MOVE_ID);
            verify(metrics).recordMove(MailMetrics.OUTCOME_SUCCESS);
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

        /**
         * The target is named on the source's store without being opened, and the
         * source's connection advertises these.
         */
        private void targetNamed(String... capabilities) throws Exception {
            when(folder.getStore()).thenReturn(store);
            when(store.getFolder(TRASH)).thenReturn(dest);
            advertises(folder, capabilities);
        }

        /** The target opens, and the source's connection advertises these. */
        private void targetOpens(String... capabilities) throws Exception {
            when(folder.getStore()).thenReturn(store);
            advertises(folder, capabilities);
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
     * Emptying the trash or the junk folder (#1078): what the preview reports, and
     * what the confirmed action removes, on the server and locally.
     */
    @Nested
    @DisplayName("Emptying a folder")
    class EmptyFolder {

        private static final String TRASH = "Trash";
        private static final long UID_VALIDITY = 3L;
        private static final long UID_NEXT = 20L;

        private final FolderListCache folderListCache = mock(FolderListCache.class);
        private ImapActionService service;
        private final IMAPFolder folder = mock(IMAPFolder.class);

        /** What each selection of the folder holds, in turn. */
        private final List<Message[]> selections = new ArrayList<>();
        private Message[] current = new Message[0];
        private final Map<Message, Long> uidOf = new HashMap<>();
        private final Map<Long, Message> byUid = new HashMap<>();
        private final Set<Message> expunged = new HashSet<>();
        /** Runs as each selection opens, before the share's action. */
        private Runnable duringSelection = () -> {
        };

        @BeforeEach
        void setUp() {
            service = service(folderListCache);
        }

        @Test
        @DisplayName("Removes only the UIDs below the preview's UIDNEXT, by UID EXPUNGE alone; mail that arrived since stays")
        void removesOnlyBelowUidNext() throws Exception {
            selectionsHold(new long[]{10, 11, UID_NEXT});
            advertises(folder, "UIDPLUS");
            // The message that arrived after the preview, unread.
            when(folder.getUnreadMessageCount()).thenReturn(1);

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            assertThat(emptied.removed()).isEqualTo(2);
            assertThat(emptied.unreadLeft()).as("counted on the folder the emptying has open").isEqualTo(1);
            verify(folder).setFlags(new Message[]{byUid.get(10L), byUid.get(11L)}, new Flags(Flags.Flag.DELETED), true);
            verify(folder).expunge(new Message[]{byUid.get(10L), byUid.get(11L)});
            verify(folder, never()).expunge();
            verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);
            verify(folderListCache).invalidate(ACCOUNT_ID);
        }

        @Test
        @DisplayName("Carries out the moves and deletes waiting to leave the folder before it empties it")
        void replaysWaitingMovesFirst() throws Exception {
            selectionsHold(new long[]{10});
            advertises(folder, "UIDPLUS");

            service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            InOrder order = inOrder(pendingMoves, folderExecutor);
            // Before anything that waits, during which a sync can bring a message back.
            order.verify(pendingMoves).findRefusedWithRow(ACCOUNT_ID, TRASH);
            order.verify(pendingMoves).countWaiting(ACCOUNT_ID, TRASH);
            order.verify(folderExecutor).executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(TRASH), any());
        }

        /*
         * The move's record already deleted the row, and the move is the user's later
         * word on that message, whether it waits or the server refused it. Which
         * records those are, the repository's own test says.
         */
        @Test
        @DisplayName("Leaves out a message the user moved out of the folder that is still in it")
        void leavesOutAMessageMovedOut() throws Exception {
            selectionsHold(new long[]{10, 11});
            advertises(folder, "UIDPLUS");
            when(pendingMoves.findUidsMovedOut(ACCOUNT_ID, TRASH, UID_VALIDITY)).thenReturn(List.of(10L));

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            assertThat(emptied.removed()).isEqualTo(1);
            assertThat(emptied.refusedLeft()).as("its move only waits").isZero();
            verify(folder).setFlags(new Message[]{byUid.get(11L)}, new Flags(Flags.Flag.DELETED), true);
            verify(folder).expunge(new Message[]{byUid.get(11L)});
        }

        @Test
        @DisplayName("Counts the messages left for a refused move, but not one another client has removed")
        void countsTheRefusedOnesLeft() throws Exception {
            selectionsHold(new long[]{10, 11});
            advertises(folder, "UIDPLUS");
            when(pendingMoves.findUidsMovedOut(ACCOUNT_ID, TRASH, UID_VALIDITY)).thenReturn(List.of(9L, 10L));
            when(pendingMoves.findRefused(ACCOUNT_ID, TRASH))
                    .thenReturn(List.of(new PendingServerMoveEntity(1L, ACCOUNT_ID, TRASH, UID_VALIDITY, 9L, "Archive"),
                            new PendingServerMoveEntity(2L, ACCOUNT_ID, TRASH, UID_VALIDITY, 10L, "Archive")));

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            assertThat(emptied.removed()).isEqualTo(1);
            assertThat(emptied.refusedLeft()).isEqualTo(1);
        }

        @Test
        @DisplayName("A folder with a new UIDVALIDITY is refused with a 409, and nothing is sent or deleted")
        void refusesANewUidValidity() throws Exception {
            selectionsHold(new long[]{10});
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY + 1);

            assertThatThrownBy(() -> service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT))
                    .isInstanceOfSatisfying(MailOperationException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                        assertThat(e.getCode()).isEqualTo(ErrorCode.FOLDER_CHANGED);
                        assertThat(e.getMessageKey()).isEqualTo("error.folder.changedSinceConfirm");
                    });

            verify(folder, never()).setFlags(any(Message[].class), any(Flags.class), anyBoolean());
            verify(folder, never()).expunge(any(Message[].class));
            verify(folder, never()).expunge();
            verifyNoInteractions(messageService);
        }

        /*
         * Emptying is the one action where removing whatever is marked \Deleted is what
         * the user asked for (#1067 keeps every other action from it).
         */
        @Test
        @DisplayName("Without UIDPLUS sends one plain EXPUNGE")
        void plainExpungeWithoutUidplus() throws Exception {
            selectionsHold(new long[]{10, 11});
            advertises(folder);

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            assertThat(emptied.removed()).isEqualTo(2);
            verify(folder).expunge();
            verify(folder, never()).expunge(any(Message[].class));
            verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);
        }

        /*
         * Seznam expunges on the STORE (#1075). A UID EXPUNGE of nothing would go out
         * as UID EXPUNGE null and come back BAD, failing an emptying that has
         * succeeded.
         */
        @Test
        @DisplayName("A server that expunges on the STORE is sent no expunge, and the emptying succeeds")
        void noExpungeAfterTheStoreExpunged() throws Exception {
            selectionsHold(new long[]{10, 11});
            doAnswer(invocation -> {
                expunged.addAll(Arrays.asList(invocation.<Message[]>getArgument(0)));
                return null;
            }).when(folder).setFlags(any(Message[].class), eq(new Flags(Flags.Flag.DELETED)), eq(true));

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            assertThat(emptied.removed()).isEqualTo(2);
            assertThat(emptied.expunge()).isEqualTo("the server's own expunge on STORE");
            verify(folder, never()).expunge(any(Message[].class));
            verify(folder, never()).expunge();
            verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);
        }

        @Test
        @DisplayName("The local rows go only once the server has expunged their messages")
        void localDeleteFollowsTheExpunge() throws Exception {
            selectionsHold(new long[]{10});
            advertises(folder, "UIDPLUS");

            service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            InOrder order = inOrder(folder, messageService);
            order.verify(folder).expunge(new Message[]{byUid.get(10L)});
            order.verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);
        }

        @Test
        @DisplayName("A failure on the server deletes nothing locally")
        void aServerFailureDeletesNothingLocally() throws Exception {
            selectionsHold(new long[]{10, 11});
            advertises(folder, "UIDPLUS");
            doThrow(new FolderClosedException(folder)).when(folder).expunge(any(Message[].class));

            assertThatThrownBy(() -> service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT))
                    .isInstanceOf(MailOperationException.class);

            verifyNoInteractions(messageService);
            verify(folderListCache, never()).invalidate(anyLong());
        }

        /*
         * Another client emptied it first. The rows below the bound mirror messages the
         * server no longer has, so they go now rather than at the next sync.
         */
        @Test
        @DisplayName("An empty folder is sent nothing, and its rows below the bound go")
        void anEmptyFolderIsSentNothing() throws Exception {
            selectionsHold(new long[]{});

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            assertThat(emptied.removed()).isZero();
            verify(folder, never()).setFlags(any(Message[].class), any(Flags.class), anyBoolean());
            verify(folder, never()).expunge();
            verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);
            verify(folderListCache, never()).invalidate(anyLong());
        }

        @Test
        @DisplayName("A share that ends the folder with nothing to remove still takes the rows below the preview's bound")
        void theLastShareTakesTheRowsBelowTheBound() throws Exception {
            int chunk = ImapActionService.MAX_EMPTY_CHUNK;
            // The first selection ends at the cap; the second holds only mail that
            // arrived after the preview.
            selectionsHold(LongStream.rangeClosed(1, chunk + 1L).toArray(), new long[]{chunk + 20L});
            advertises(folder, "UIDPLUS");

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 10L);

            assertThat(emptied.removed()).isEqualTo(chunk);
            InOrder order = inOrder(messageService);
            order.verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 1L);
            order.verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 10L);
        }

        @Test
        @DisplayName("A folder larger than one selection can expunge is emptied over several, each deleting its own rows")
        void emptiesOverSeveralSelections() throws Exception {
            int chunk = ImapActionService.MAX_EMPTY_CHUNK;
            selectionsHold(LongStream.rangeClosed(1, chunk + 2L).toArray(), new long[]{chunk + 1L, chunk + 2L});
            advertises(folder, "UIDPLUS");

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 10L);

            assertThat(emptied.removed()).isEqualTo(chunk + 2);
            verify(folder).getMessages(1, chunk);
            verify(folder).getMessages(1, 2);
            // Only the last selection counts what is left unread.
            verify(folder).getUnreadMessageCount();
            InOrder order = inOrder(messageService);
            order.verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 1L);
            order.verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 10L);
        }

        @Test
        @DisplayName("A message the server kept after its expunge fails the emptying rather than going round again")
        void failsWhenTheServerKeepsAnExpungedMessage() throws Exception {
            int chunk = ImapActionService.MAX_EMPTY_CHUNK;
            // The first selection holds enough that the ceiling stays above what is
            // removed, so only the rising-UID check can stop this.
            selectionsHold(LongStream.rangeClosed(1, chunk + 20L).toArray(), new long[]{chunk, chunk + 1L, chunk + 2L});
            advertises(folder, "UIDPLUS");

            assertThatThrownBy(() -> service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 10L))
                    .isInstanceOf(MailOperationException.class);

            verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 1L);
            verify(messageService, never()).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 10L);
        }

        /*
         * The shape the audit pass of 2026-12-07 ran without end: a server that removes
         * nothing and answers each share with UIDs no share has seen.
         */
        @Test
        @DisplayName("A server listing more messages below the bound than the folder held fails the emptying before the share's STORE")
        void failsPastTheFirstSelectionsCount() throws Exception {
            int chunk = ImapActionService.MAX_EMPTY_CHUNK;
            selectionsHold(LongStream.rangeClosed(1, chunk + 2L).toArray(),
                    LongStream.rangeClosed(chunk + 3L, 2L * chunk + 4L).toArray());
            advertises(folder, "UIDPLUS");

            assertThatThrownBy(() -> service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, 3L * chunk))
                    .isInstanceOf(MailOperationException.class);

            // The first share's STOREs, in batches of the test's two, and none after.
            verify(folder, times(chunk / 2)).setFlags(any(Message[].class), any(Flags.class), anyBoolean());
            verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, chunk + 1L);
        }

        /*
         * Between two shares a sync can bring the message of a refused move back and
         * delete its record. The user took it out of the folder before the emptying was
         * confirmed, so it stays, at the front of the folder and below UIDs already
         * removed.
         */
        @Test
        @DisplayName("Keeps a message an earlier share spared, although its move no longer has a record")
        void keepsASparedMessageOnceItsMoveHasNoRecord() throws Exception {
            int chunk = ImapActionService.MAX_EMPTY_CHUNK;
            selectionsHold(LongStream.rangeClosed(1, chunk + 2L).toArray(), new long[]{1, chunk + 2L});
            advertises(folder, "UIDPLUS");
            when(pendingMoves.findUidsMovedOut(ACCOUNT_ID, TRASH, UID_VALIDITY)).thenReturn(List.of(1L))
                    .thenReturn(List.of());

            ImapActionService.EmptiedFolder emptied = service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, 3L * chunk);

            assertThat(emptied.removed()).isEqualTo(chunk + 1);
            assertThat(expunged).doesNotContain(byUid.get(1L));
            verify(messageService).deleteEmptied(ACCOUNT_ID, TRASH, UID_VALIDITY, 3L * chunk);
        }

        @Test
        @DisplayName("Refuses a move out of the folder and a second emptying while it empties, and releases the folder after")
        void holdsTheFolderWhileItEmpties() throws Exception {
            selectionsHold(new long[]{10, 11});
            advertises(folder, "UIDPLUS");
            List<Throwable> refusals = new ArrayList<>();
            duringSelection = () -> {
                try {
                    emptyingGuard.recordMoveOut(ACCOUNT_ID, TRASH, () -> {
                        throw new AssertionError("a move out of the folder was recorded while it emptied");
                    });
                } catch (MailOperationException e) {
                    refusals.add(e);
                }
                try {
                    service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);
                } catch (MailOperationException e) {
                    refusals.add(e);
                }
            };

            service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT);

            assertThat(refusals).hasSize(2).allSatisfy(e -> {
                assertThat(((MailOperationException) e).getStatus()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(((MailOperationException) e).getCode()).isEqualTo(ErrorCode.FOLDER_BEING_EMPTIED);
            });
            AtomicBoolean recorded = new AtomicBoolean();
            emptyingGuard.recordMoveOut(ACCOUNT_ID, TRASH, () -> recorded.set(true));
            assertThat(recorded).as("a move after the emptying").isTrue();
        }

        @Test
        @DisplayName("Releases the folder when the emptying fails")
        void releasesTheFolderOnFailure() throws Exception {
            selectionsHold(new long[]{10});
            when(folder.getUIDValidity()).thenReturn(UID_VALIDITY + 1);

            assertThatThrownBy(() -> service.emptyFolder(ACCOUNT_ID, TRASH, UID_VALIDITY, UID_NEXT))
                    .isInstanceOf(MailOperationException.class);

            AtomicBoolean recorded = new AtomicBoolean();
            emptyingGuard.recordMoveOut(ACCOUNT_ID, TRASH, () -> recorded.set(true));
            assertThat(recorded).isTrue();
        }

        @Test
        @DisplayName("One selection expunges as many as fit in half the budget, and no more than the cap")
        void chunkSizeKeepsUnderTheBudget() {
            long budget = BoundedImapProtocol.MAX_SELECTION_EXPUNGE_STEPS / 2;
            for (long n : new long[]{0, 1, 100, 5_000, 36_000, 200_000, 1_000_000, BoundedImapProtocol.MAX_MESSAGES}) {
                long k = ImapActionService.emptyChunkSize(n);
                long size = Math.max(n, 1);
                assertThat(k).as("chunk for n=%d", n).isBetween(1L, (long) ImapActionService.MAX_EMPTY_CHUNK);
                assertThat(k * size + k * (k - 1) / 2).as("steps for n=%d", n).isLessThanOrEqualTo(budget);
                if (k < ImapActionService.MAX_EMPTY_CHUNK) {
                    long more = k + 1;
                    assertThat(more * size + more * (more - 1) / 2).as("one more for n=%d", n).isGreaterThan(budget);
                }
            }
        }

        @Test
        @DisplayName("The preview is one STATUS of the folder on the interactive lane, without selecting it")
        void previewIsOneStatus() throws Exception {
            IMAPStore store = storeOnTheInteractiveLane();
            when(store.getFolder(TRASH)).thenReturn(folder);
            when(folder.exists()).thenReturn(true);
            when(folder.getFullName()).thenReturn(TRASH);
            IMAPProtocol protocol = mock(IMAPProtocol.class);
            when(protocol.status(TRASH, new String[]{"MESSAGES", "UIDNEXT", "UIDVALIDITY"}))
                    .thenReturn(new Status(new IMAPResponse("* STATUS Trash (MESSAGES 42 UIDNEXT 120 UIDVALIDITY 3)")));
            when(folder.doCommand(any())).thenAnswer(
                    invocation -> invocation.<IMAPFolder.ProtocolCommand>getArgument(0).doCommand(protocol));

            FolderEmptyPreviewResponse preview = service.previewEmptyFolder(ACCOUNT_ID, TRASH);

            assertThat(preview).isEqualTo(new FolderEmptyPreviewResponse(42, 3L, 120L));
            verify(folder, never()).open(anyInt());
        }

        @Test
        @DisplayName("The preview of a folder the server no longer has is a 404")
        void previewOfAMissingFolder() throws Exception {
            IMAPStore store = storeOnTheInteractiveLane();
            when(store.getFolder(TRASH)).thenReturn(folder);
            when(folder.exists()).thenReturn(false);

            assertThatThrownBy(() -> service.previewEmptyFolder(ACCOUNT_ID, TRASH))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        private IMAPStore storeOnTheInteractiveLane() {
            IMAPStore store = mock(IMAPStore.class);
            when(connectionManager.executeWithLock(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), any())).thenAnswer(
                    invocation -> invocation.<ImapConnectionManager.StoreAction<?>>getArgument(2).execute(store));
            return store;
        }

        /**
         * The folder holds these UIDs in its first selection, these in its second, and
         * so on. Each run of the executor is one selection; a run past the last fails
         * the test.
         */
        private void selectionsHold(long[]... uidsPerSelection) throws MessagingException {
            for (long[] uids : uidsPerSelection) {
                Message[] messages = new Message[uids.length];
                for (int i = 0; i < uids.length; i++) {
                    Message message = mock(Message.class);
                    lenient().when(message.isExpunged()).thenAnswer(invocation -> expunged.contains(message));
                    uidOf.put(message, uids[i]);
                    byUid.put(uids[i], message);
                    messages[i] = message;
                }
                selections.add(messages);
            }
            // What ImapFolderExecutor makes of a MessagingException the action throws.
            when(folderExecutor.executeReadWrite(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(TRASH), any()))
                    .thenAnswer(invocation -> {
                        current = selections.removeFirst();
                        duringSelection.run();
                        try {
                            return invocation.<ImapFolderAction<?>>getArgument(3).apply(folder, folder);
                        } catch (MessagingException e) {
                            throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "Failed", e);
                        }
                    });
            lenient().when(folder.getUIDValidity()).thenReturn(UID_VALIDITY);
            lenient().when(folder.getMessageCount()).thenAnswer(invocation -> current.length);
            lenient().when(folder.getMessages(anyInt(), anyInt())).thenAnswer(invocation -> Arrays.copyOfRange(current,
                    invocation.<Integer>getArgument(0) - 1, invocation.<Integer>getArgument(1)));
            lenient().when(folder.getUID(any(Message.class)))
                    .thenAnswer(invocation -> uidOf.get(invocation.<Message>getArgument(0)));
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
     * With UIDPLUS the delete names its message (RFC 4315 UID EXPUNGE), so the
     * other messages a client marked {@code \Deleted} in the folder stay (#1067).
     * The capability is read off the folder's own connection.
     */
    @Test
    void hardDeleteExpungesOnlyItsMessageWhereTheServerHasUidplus() throws Exception {
        ImapActionService service = service(new FolderListCache());
        IMAPFolder folder = mock(IMAPFolder.class);
        advertises(folder, "UIDPLUS");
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
        IMAPFolder folder = mock(IMAPFolder.class);
        advertises(folder);
        Message msg = mock(Message.class);
        when(folder.getMessageByUID(DRAFT_UID)).thenReturn(msg);
        stubExecutorRunsAction(folder, folder);

        boolean result = service.hardDelete(ACCOUNT_ID, DRAFTS, DRAFT_UID);

        assertThat(result).isTrue();
        verify(folder).expunge();
        verify(folder, never()).expunge(any(Message[].class));
    }

    /**
     * seznam.cz expunges the previous draft revision on the STORE of
     * {@code \Deleted} (#1075). The delete has succeeded then, and sends nothing
     * more: a {@code UID EXPUNGE} after it went out as {@code UID EXPUNGE null},
     * and its BAD logged an error on every autosave.
     */
    @Test
    void hardDeleteSendsNothingMoreWhenTheServerExpungedOnTheStore() throws Exception {
        ImapActionService service = service(new FolderListCache());
        IMAPFolder folder = mock(IMAPFolder.class);
        Message msg = mock(Message.class);
        when(folder.getMessageByUID(DRAFT_UID)).thenReturn(msg);
        theStoreExpunges(msg);
        uidExpungeOfItIsBad(folder, msg);
        stubExecutorRunsAction(folder, folder);

        ListAppender<ILoggingEvent> appender = attachAppender();
        boolean result;
        try {
            result = service.hardDelete(ACCOUNT_ID, DRAFTS, DRAFT_UID);
        } finally {
            detachAppender(appender);
        }

        assertThat(result).isTrue();
        verify(folder, never()).expunge(any(Message[].class));
        verify(folder, never()).expunge();
        assertThat(appender.list).noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN));
        assertThat(appender.list).anyMatch(
                e -> e.getLevel() == Level.INFO && e.getFormattedMessage().contains("Hard delete of UID " + DRAFT_UID)
                        && e.getFormattedMessage().contains("expunge on STORE"));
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
