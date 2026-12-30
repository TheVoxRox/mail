package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.eclipse.angus.mail.iap.CommandFailedException;
import org.eclipse.angus.mail.iap.ConnectionException;
import org.eclipse.angus.mail.iap.ProtocolException;
import org.eclipse.angus.mail.iap.Response;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol;
import org.eclipse.angus.mail.imap.protocol.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.dao.CannotAcquireLockException;
import org.voxrox.mailbackend.core.config.RetryConfig;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ValidationException;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.CreateFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.DeleteFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.RenameFolderRequest;
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

/**
 * The refusals {@code FolderManagementGreenMailIT} cannot bring about:
 * GreenMail marks no SPECIAL-USE folder, is not Gmail, and refuses nothing.
 */
class FolderManagementServiceTest {

    private static final long ACCOUNT = 7L;
    private static final String WORK = "Work";

    private final AccountService accountService = mock(AccountService.class);
    private final ImapConnectionManager connectionManager = mock(ImapConnectionManager.class);
    private final ImapFolderService imapFolderService = mock(ImapFolderService.class);
    private final ImapActionService imapActionService = mock(ImapActionService.class);
    private final FolderMirrorService mirror = mock(FolderMirrorService.class);
    private final PendingServerMoveRepository pendingMoves = mock(PendingServerMoveRepository.class);
    private final SyncLockManager locks = mock(SyncLockManager.class);
    private final FolderEmptyingGuard guard = mock(FolderEmptyingGuard.class);
    private final MailSyncService sync = mock(MailSyncService.class);
    private final AccountEntity account = mock(AccountEntity.class);
    private final IMAPStore store = mock(IMAPStore.class);
    private final IMAPFolder folder = mock(IMAPFolder.class);
    private final IMAPProtocol protocol = mock(IMAPProtocol.class);

    private final FolderListCache folderListCache = new FolderListCache();
    private FolderManagementService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new FolderManagementService(accountService, connectionManager, imapFolderService, imapActionService,
                mirror, pendingMoves, locks, guard, new RefusedMoves(pendingMoves), folderListCache,
                mock(FolderCountCache.class), new RetryConfig().dbWriteRetryTemplate(), sync, Duration.ZERO);
        when(account.getEmail()).thenReturn("jan.novak@example.com");
        when(accountService.getAccountOrThrow(ACCOUNT)).thenReturn(account);
        when(imapFolderService.getFolders(ACCOUNT))
                .thenReturn(List.of(new FolderResponse(WORK, WORK, 0, FolderRole.USER),
                        new FolderResponse("2026", "Work/2026", 0, FolderRole.USER, WORK)));
        when(connectionManager.executeWithLock(anyLong(), any(), any()))
                .thenAnswer(call -> call.<ImapConnectionManager.StoreAction<?>>getArgument(2).execute(store));
        when(locks.tryLockFolder(anyLong(), any())).thenReturn(true);
        when(store.getFolder(any(String.class))).thenReturn(folder);
        when(folder.exists()).thenReturn(true);
        when(folder.getFullName()).thenReturn(WORK);
        when(folder.getSeparator()).thenReturn('/');
        when(folder.getAttributes()).thenReturn(new String[]{"\\HasNoChildren"});
        when(folder.list(any())).thenReturn(new Folder[0]);
        // As Angus does it: what the server refused comes wrapped.
        when(folder.doCommand(any())).thenAnswer(call -> {
            try {
                return call.<IMAPFolder.ProtocolCommand>getArgument(0).doCommand(protocol);
            } catch (ProtocolException e) {
                throw new MessagingException(e.getMessage(), e);
            }
        });
        Status status = new Status(new Response("* STATUS Work (MESSAGES 2 UIDNEXT 9 UIDVALIDITY 5)"));
        when(protocol.status(any(), any())).thenReturn(status);
    }

    @Test
    @DisplayName("A folder the server marks SPECIAL-USE without a role here is neither renamed nor deleted")
    void refusesOtherSpecialUse() throws Exception {
        for (String attribute : List.of("\\All", "\\Flagged", "\\Important")) {
            when(folder.getAttributes()).thenReturn(new String[]{attribute});

            assertThatThrownBy(() -> service.rename(ACCOUNT, new RenameFolderRequest(WORK, "Job"))).as(attribute)
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> service.previewDelete(ACCOUNT, WORK)).as(attribute)
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> service.delete(ACCOUNT, confirmed())).as(attribute)
                    .isInstanceOf(ValidationException.class);
        }
        verify(protocol, never()).rename(any(), any());
        verify(protocol, never()).delete(any());
        verifyNoInteractions(mirror);
    }

    @Test
    @DisplayName("The server's NO is a refusal of its own, a lost connection is not, and neither touches the local copy")
    void tellsARefusalFromAFailure() throws Exception {
        doThrow(new CommandFailedException("NO")).when(protocol).delete(WORK);
        assertCode(() -> service.delete(ACCOUNT, confirmed()), ErrorCode.FOLDER_REFUSED_BY_SERVER);

        doThrow(new ConnectionException("gone")).when(protocol).delete(WORK);
        assertCode(() -> service.delete(ACCOUNT, confirmed()), ErrorCode.MAIL_CONNECTION_ERROR);

        verifyNoInteractions(mirror);
        verify(guard, times(2)).end(ACCOUNT, WORK);
    }

    @Test
    @DisplayName("A subfolder's running sync holds a rename off, and the folder's own lock is given back")
    void refusesWhileASubfolderSyncs() throws Exception {
        when(locks.tryLockFolder(ACCOUNT, "Work/2026")).thenReturn(false);

        assertCode(() -> service.rename(ACCOUNT, new RenameFolderRequest(WORK, "Job")), ErrorCode.FOLDER_BUSY);

        verify(protocol, never()).rename(any(), any());
        verify(locks).unlockFolder(ACCOUNT, WORK);
        verify(locks, never()).unlockFolder(ACCOUNT, "Work/2026");
    }

    @Test
    @DisplayName("A rename moves the local copy of the folder and of its subfolder once the server has renamed it")
    void renamesTheSubfolderToo() throws Exception {
        when(imapFolderService.getFolders(ACCOUNT))
                .thenReturn(List.of(new FolderResponse(WORK, WORK, 0, FolderRole.USER),
                        new FolderResponse("2026", "Work/2026", 0, FolderRole.USER, WORK),
                        new FolderResponse("Workshop", "Workshop", 0, FolderRole.USER)));
        when(imapFolderService.listChanged(any(), any(), any(), any())).thenAnswer(call -> call.getArgument(2));

        assertThat(service.rename(ACCOUNT, new RenameFolderRequest(WORK, "Job")).folderRef()).isEqualTo("Job");

        InOrder order = inOrder(protocol, mirror);
        order.verify(protocol).rename(WORK, "Job");
        order.verify(mirror).rename(ACCOUNT, Map.of(WORK, "Job", "Work/2026", "Job/2026"));
        verify(imapFolderService).listChanged(eq(ACCOUNT), eq(store), any(),
                argThat(present -> Set.copyOf(present).equals(Set.of("Job", "Job/2026"))));
    }

    /*
     * The listing after the change is another request to the server and can fail
     * alone; ImapFolderService.listChanged then answers with what it was given.
     */
    @Test
    @DisplayName("The folder list follows a change the server carried out before anything after it can fail")
    void theListFollowsAChangeAtOnce() throws Exception {
        List<FolderResponse> behind = List.of(new FolderResponse(WORK, WORK, 2, FolderRole.USER),
                new FolderResponse("2026", "Work/2026", 1, FolderRole.USER, WORK));
        when(imapFolderService.getFolders(ACCOUNT)).thenReturn(behind);
        when(imapFolderService.listChanged(any(), any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        when(store.getPersonalNamespaces()).thenReturn(new Folder[]{folder});
        when(folder.getFullName()).thenReturn("");
        when(folder.getType()).thenReturn(Folder.HOLDS_FOLDERS);

        assertThat(service.create(ACCOUNT, new CreateFolderRequest("New", null)))
                .isEqualTo(new FolderResponse("New", "New", 0, FolderRole.USER));
        assertThat(service.create(ACCOUNT, new CreateFolderRequest("Below", WORK)))
                .isEqualTo(new FolderResponse("Below", "Work/Below", 0, FolderRole.USER, WORK));
        assertThat(service.rename(ACCOUNT, new RenameFolderRequest(WORK, "Job")))
                .isEqualTo(new FolderResponse("Job", "Job", 2, FolderRole.USER));

        assertThat(folderListCache.put(ACCOUNT, behind)).containsExactlyInAnyOrder(
                new FolderResponse("New", "New", 0, FolderRole.USER),
                new FolderResponse("Below", "Work/Below", 0, FolderRole.USER, WORK),
                new FolderResponse("Job", "Job", 2, FolderRole.USER),
                new FolderResponse("2026", "Job/2026", 1, FolderRole.USER, "Job"));
    }

    @Test
    @DisplayName("A rename the server carried out is known also when the local copy could not follow")
    void theListFollowsARenameTheCopyDidNot() throws Exception {
        doThrow(new IllegalStateException("database")).when(mirror).rename(any(), any());

        assertThatThrownBy(() -> service.rename(ACCOUNT, new RenameFolderRequest(WORK, "Job")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(folderListCache.put(ACCOUNT, List.of(new FolderResponse(WORK, WORK, 0, FolderRole.USER))))
                .extracting(FolderResponse::folderRef).containsExactlyInAnyOrder("Job", "Job/2026");
    }

    @Test
    @DisplayName("A busy database is tried again for the local copy of a folder the server has renamed or deleted")
    void theLocalCopyWaitsForABusyDatabase() throws Exception {
        doThrow(new CannotAcquireLockException("busy")).doNothing().when(mirror).rename(any(), any());
        doThrow(new CannotAcquireLockException("busy")).doNothing().when(mirror).forget(any(), any());
        when(imapFolderService.listChanged(any(), any(), any(), any())).thenAnswer(call -> call.getArgument(2));

        service.rename(ACCOUNT, new RenameFolderRequest(WORK, "Job"));
        service.delete(ACCOUNT, confirmed());

        verify(protocol).rename(WORK, "Job");
        verify(mirror, times(2)).rename(ACCOUNT, Map.of(WORK, "Job", "Work/2026", "Job/2026"));
        verify(protocol).delete(WORK);
        verify(mirror, times(2)).forget(ACCOUNT, WORK);
    }

    @Test
    @DisplayName("A connection lost under the subscribing does not fail a folder that was made")
    void subscribingCannotFailAChange() throws Exception {
        when(store.getPersonalNamespaces()).thenReturn(new Folder[]{folder});
        when(folder.getFullName()).thenReturn("");
        when(store.getFolder("New")).thenReturn(folder).thenThrow(new IllegalStateException("Not connected"));
        when(imapFolderService.listChanged(any(), any(), any(), any())).thenAnswer(call -> call.getArgument(2));

        assertThat(service.create(ACCOUNT, new CreateFolderRequest("New", null)).folderRef()).isEqualTo("New");
        verify(protocol).create("New");
    }

    @Test
    @DisplayName("Every change goes over one connection, and so does the question before a delete that follows one")
    void asksTheConnectionThatMadeTheChange() throws Exception {
        service.previewDelete(ACCOUNT, WORK);
        verify(connectionManager).executeWithLock(eq(ACCOUNT), eq(Lane.INTERACTIVE), any());

        when(folder.exists()).thenReturn(false);
        when(imapFolderService.listChanged(any(), any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        when(store.getPersonalNamespaces()).thenReturn(new Folder[]{folder});
        service.create(ACCOUNT, new CreateFolderRequest("Job", null));
        when(folder.exists()).thenReturn(true);
        service.rename(ACCOUNT, new RenameFolderRequest(WORK, "Job"));
        service.delete(ACCOUNT, confirmed());
        service.previewDelete(ACCOUNT, WORK);

        verify(connectionManager).executeWithLock(eq(ACCOUNT), eq(Lane.INTERACTIVE), any());
        assertThat(folderListCache.put(ACCOUNT, List.of(new FolderResponse(WORK, WORK, 0, FolderRole.USER))))
                .as("a listing that still has the deleted folder").extracting(FolderResponse::folderRef)
                .doesNotContain(WORK);
    }

    @Test
    @DisplayName("A move that still waits for the server keeps the folder, after another try to carry it out")
    void refusesWhileAMoveWaits() throws Exception {
        when(pendingMoves.countMovesTouching(ACCOUNT, WORK)).thenReturn(1L);

        assertCode(() -> service.delete(ACCOUNT, confirmed()), ErrorCode.FOLDER_BUSY);

        InOrder order = inOrder(guard, imapActionService, pendingMoves);
        order.verify(guard).begin(ACCOUNT, WORK);
        order.verify(imapActionService).replayAllPendingMoves(ACCOUNT);
        order.verify(pendingMoves).countMovesTouching(ACCOUNT, WORK);
        order.verify(guard).end(ACCOUNT, WORK);
        verify(protocol, never()).delete(any());
    }

    @Test
    @DisplayName("A message whose move out was refused keeps the folder, and the sync that brings it back starts")
    void refusesWhileARefusedMoveIsToComeBack() throws Exception {
        List<PendingServerMoveEntity> refused = List
                .of(new PendingServerMoveEntity(1L, ACCOUNT, WORK, 7L, 5L, "Archive"));
        PendingServerMoveEntity purge = new PendingServerMoveEntity(2L, ACCOUNT, WORK, 7L, 6L, null);
        when(pendingMoves.findRefused(ACCOUNT, WORK)).thenReturn(List.of(refused.getFirst(), purge));

        assertThatThrownBy(() -> service.delete(ACCOUNT, confirmed()))
                .isInstanceOfSatisfying(MailOperationException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.FOLDER_HOLDS_REFUSED_MOVES);
                    assertThat(e.getMessageKey()).isEqualTo("error.folder.refusedMoveComesBack");
                    assertThat(e.getMessageArgs()).as("the refused delete inside is not counted").containsExactly(1);
                });

        verify(protocol, never()).delete(any());
        // Waiting before refused, so a move refused between the two is counted.
        InOrder counts = inOrder(pendingMoves);
        counts.verify(pendingMoves).countMovesTouching(ACCOUNT, WORK);
        counts.verify(pendingMoves, atLeastOnce()).findRefused(ACCOUNT, WORK);
        // After the folder's lock is given back, or the cycle would find it taken.
        InOrder order = inOrder(locks, sync);
        order.verify(locks).unlockFolder(ACCOUNT, WORK);
        order.verify(sync).syncAndBackfillAsync(account, WORK, 0);

        // Told, but the message is not back: still refused.
        assertCode(() -> service.delete(ACCOUNT, confirmed()), ErrorCode.FOLDER_HOLDS_REFUSED_MOVES);
        // Brought back by a sync only while the delete ran: nobody has seen it.
        doAnswer(_ -> when(pendingMoves.findRefusedWithRow(ACCOUNT, WORK)).thenReturn(refused)).when(imapActionService)
                .replayAllPendingMoves(ACCOUNT);
        assertCode(() -> service.delete(ACCOUNT, confirmed()), ErrorCode.FOLDER_HOLDS_REFUSED_MOVES);
        verify(protocol, never()).delete(any());
        // Back before the delete began: the folder goes.
        service.delete(ACCOUNT, confirmed());
        verify(protocol).delete(WORK);
    }

    @Test
    @DisplayName("A deleted folder is not synced again")
    void aDeletedFolderIsNotSynced() throws Exception {
        service.delete(ACCOUNT, confirmed());

        verify(protocol).delete(WORK);
        verifyNoInteractions(sync);
    }

    @Test
    @DisplayName("Each of the three confirmed numbers alone keeps a folder that changed")
    void eachNumberAloneKeepsTheFolder() throws Exception {
        for (String line : List.of("(MESSAGES 3 UIDNEXT 9 UIDVALIDITY 5)", "(MESSAGES 2 UIDNEXT 10 UIDVALIDITY 5)",
                "(MESSAGES 2 UIDNEXT 9 UIDVALIDITY 6)")) {
            Status changed = new Status(new Response("* STATUS Work " + line));
            when(protocol.status(any(), any())).thenReturn(changed);

            assertCode(() -> service.delete(ACCOUNT, confirmed()), ErrorCode.FOLDER_CHANGED);
        }
        verify(protocol, never()).delete(any());
    }

    @Test
    @DisplayName("A folder that holds a system folder is not renamed, whether the app or the server says it is one")
    void refusesToRenameAroundASystemFolder() throws Exception {
        when(imapFolderService.getFolders(ACCOUNT))
                .thenReturn(List.of(new FolderResponse(WORK, WORK, 0, FolderRole.USER),
                        new FolderResponse("Trash", "Work/Trash", 0, FolderRole.TRASH, WORK)));
        assertHoldsASystemFolder();

        when(imapFolderService.getFolders(ACCOUNT))
                .thenReturn(List.of(new FolderResponse(WORK, WORK, 0, FolderRole.USER),
                        new FolderResponse("All", "Work/All", 0, FolderRole.USER, WORK)));
        IMAPFolder allMail = mock(IMAPFolder.class);
        when(allMail.getAttributes()).thenReturn(new String[]{"\\HasNoChildren", "\\All"});
        when(folder.list("*")).thenReturn(new Folder[]{allMail});
        assertHoldsASystemFolder();

        verify(protocol, never()).rename(any(), any());
        verifyNoInteractions(mirror);
    }

    private void assertHoldsASystemFolder() {
        assertThatThrownBy(() -> service.rename(ACCOUNT, new RenameFolderRequest(WORK, "Job"))).isInstanceOfSatisfying(
                ValidationException.class,
                e -> assertThat(e.getMessageKey()).isEqualTo("validation.folder.holdsSystemFolder"));
    }

    @Test
    @DisplayName("On Gmail the preview says the messages outlive the folder")
    void saysThatGmailKeepsMessages() throws Exception {
        assertThat(service.previewDelete(ACCOUNT, WORK).messagesKept()).isFalse();
        when(store.hasCapability("X-GM-EXT-1")).thenReturn(true);
        assertThat(service.previewDelete(ACCOUNT, WORK).messagesKept()).isTrue();
    }

    private static DeleteFolderRequest confirmed() {
        return new DeleteFolderRequest(WORK, 2, 5L, 9L);
    }

    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(MailOperationException.class,
                e -> assertThat(e.getCode()).isEqualTo(code));
    }
}
