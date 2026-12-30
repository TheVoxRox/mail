package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;
import jakarta.mail.StoreClosedException;
import jakarta.mail.UIDFolder;
import jakarta.mail.event.MailEvent;

import org.eclipse.angus.mail.iap.ConnectionException;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.config.mail.RetryProperties;
import org.voxrox.mailbackend.core.config.mail.SyncProperties;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailAuthenticationException;
import org.voxrox.mailbackend.exception.MailConnectionException;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.account.AccountLastError;
import org.voxrox.mailbackend.feature.account.AccountLastErrorCode;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity;
import org.voxrox.mailbackend.feature.mail.event.FolderCycleRequestedEvent;
import org.voxrox.mailbackend.feature.mail.event.MailSyncCompletedEvent;
import org.voxrox.mailbackend.feature.mail.event.MailSyncCycleCompletedEvent;
import org.voxrox.mailbackend.feature.mail.event.MailSyncErrorStateChangedEvent;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

/**
 * Unit tests for {@link MailSyncService}.
 *
 * Orchestration logic: lock gating, iteration over role-matched folders,
 * backfill guards. The callback inside
 * {@code imapFolderService.executeInFolder} is intentionally not invoked
 * (returns default null) — this keeps the unit tests focused on "what sync
 * triggers" rather than "how sync steps through details".
 */
@ExtendWith(MockitoExtension.class)
class MailSyncServiceTest {

    @Mock
    private ImapFolderService imapFolderService;
    @Mock
    private MessageRepository messageRepository;
    @Mock
    private SyncStateService syncStateService;
    @Mock
    private SyncLockManager lockManager;
    @Mock
    private MailboxMaintenanceService maintenanceService;
    @Mock
    private TransactionTemplate transactionTemplate;
    @Mock
    private MailClientProperties mailProps;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private MessageDownloader messageDownloader;
    @Mock
    private FlagSyncService flagSyncService;
    @Mock
    private MailMetrics mailMetrics;
    @Mock
    private AccountRepository accountRepository;
    @Mock
    private FolderCountCache folderCountCache;

    private final AtomicLong countChanges = new AtomicLong(3);
    @Mock
    private SyncCrashGuard crashGuard;
    @Mock
    private ImapActionService imapActionService;
    @Mock
    private ExpectedArrivals expectedArrivals;

    private MailSyncService service;

    private static final Long ACCOUNT_ID = 7L;
    private static final String EMAIL = "test@example.com";

    private AccountEntity account;

    @BeforeEach
    void setUp() {
        service = new MailSyncService(imapFolderService, messageRepository, syncStateService, lockManager,
                maintenanceService, transactionTemplate, mailProps, eventPublisher, messageDownloader, flagSyncService,
                mailMetrics, accountRepository, folderCountCache, crashGuard, imapActionService, expectedArrivals);

        account = new AccountEntity();
        account.setId(ACCOUNT_ID);
        account.setEmail(EMAIL);

        // performFullSyncCycle reads mail.client.retry.* up front for its bounded
        // transient-retry loop. Tiny backoff keeps the retry tests fast; lenient
        // because not every test drives a full cycle.
        lenient().when(mailProps.retry()).thenReturn(
                new RetryProperties(3, java.time.Duration.ofMillis(1), java.time.Duration.ofMillis(2), 2.0));

        // Folder-level skip-if-running guard defaults to "granted" so existing
        // tests exercise the cycle; the skip behavior has its own tests below.
        lenient().when(lockManager.tryLockFolder(anyLong(), any(String.class))).thenReturn(true);
        // The crash guard lets every sync run unless a test says otherwise.
        lenient().when(crashGuard.enter(any())).thenReturn(true);
    }

    /**
     * The folder has changed three times by now, and changes again while the test's
     * folder is being read. The count read there goes with the three.
     */
    private void folderChangesWhileRead() {
        when(folderCountCache.changesSoFar(ACCOUNT_ID, "INBOX")).thenAnswer(_ -> countChanges.get());
    }

    /**
     * Stubs {@code imapFolderService.executeInFolder} so the action lambda runs
     * with the given folder and a fresh UIDFolder mock. Shared by the nested test
     * classes that exercise behavior inside the IMAP open path.
     */
    private void stubExecuteInFolderRunCallback(Folder folder) {
        /*
         * Both open paths, and both lenient: the sync cycle goes through
         * executeInFolderResynced and everything else through executeInFolder, so any
         * one test uses one of them. Strict stubbing would fail every test on the other
         * one.
         *
         * The resynced stub hands the action a null event list — "not resynchronized",
         * which is what a mock Folder with no Store can produce anyway — so these tests
         * keep exercising the pre-QRESYNC branch they were written for.
         */
        lenient().when(imapFolderService.executeInFolder(eq(ACCOUNT_ID), any(), any(String.class), anyInt(), any()))
                .thenAnswer(inv -> {
                    countChanges.incrementAndGet();
                    org.voxrox.mailbackend.feature.mail.service.ImapFolderAction<?> action = inv.getArgument(4);
                    return action.apply(folder, mock(UIDFolder.class));
                });
        lenient()
                .when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), any(), any(String.class), any(), any()))
                .thenAnswer(inv -> {
                    org.voxrox.mailbackend.feature.mail.service.ImapResyncFolderAction<?> action = inv.getArgument(4);
                    return action.apply(folder, mock(UIDFolder.class), null);
                });
    }

    private void stubTransactionTemplateExecuteRunCallback() {
        when(transactionTemplate.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(null);
        });
    }

    @Nested
    @DisplayName("syncAllFolders")
    class SyncAllFolders {

        @Test
        @DisplayName("Skips synchronization when one already runs for the account (lock not granted)")
        void skipsWhenLocked() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(false);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(imapFolderService, never()).getFolders(anyLong());
            verify(lockManager, never()).unlock(anyLong());
        }

        @Test
        @DisplayName("Synchronizes only the role-matched folders, the archive among them since #1128")
        void syncsOnlyRoleMatchedFolders() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                            new FolderResponse("Sent", "[Gmail]/Sent", FolderRole.SENT),
                            new FolderResponse("Drafts", "[Gmail]/Drafts", FolderRole.DRAFTS),
                            new FolderResponse("Spam", "[Gmail]/Spam", FolderRole.JUNK),
                            new FolderResponse("Trash", "[Gmail]/Trash", FolderRole.TRASH),
                            new FolderResponse("MyCustom", "MyCustom", FolderRole.USER),
                            new FolderResponse("Archive", "All", FolderRole.ARCHIVE)));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            // runFolderCycle -> executeInFolderResynced once per role-matched folder.
            verify(imapFolderService, times(6)).executeInFolderResynced(eq(ACCOUNT_ID), any(), any(), any(), any());
            verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("All"), any(), any());
            verify(imapFolderService, never()).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("MyCustom"), any(),
                    any());
            verify(lockManager).unlock(ACCOUNT_ID);
        }

        @Test
        @DisplayName("Writes the waiting flags of a folder it does not cycle, of none the server lacks (#1063)")
        void replaysWaitingFlagsOfFoldersItDoesNotCycle() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                            new FolderResponse("Projects", "Projects", FolderRole.USER)));
            when(imapActionService.foldersWithPendingFlags(ACCOUNT_ID))
                    .thenReturn(List.of("Projects", "Gone", "INBOX"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(imapActionService).replayPendingFlags(ACCOUNT_ID, "Projects");
            verify(imapActionService, never()).replayPendingFlags(ACCOUNT_ID, "Gone");
            // INBOX replays in its own cycle, and only there.
            verify(imapActionService, times(1)).replayPendingFlags(ACCOUNT_ID, "INBOX");
            /*
             * The replay takes no cycle lock: syncAndBackfill skips a folder whose lock is
             * held, and a user opening the folder meanwhile would get no sync at all.
             */
            verify(lockManager, never()).tryLockFolder(ACCOUNT_ID, "Projects");
        }

        @Test
        @DisplayName("A failed lookup of the folders with waiting flags does not fail the pass")
        void failedWaitingFlagLookupDoesNotFailThePass() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX)));
            when(imapActionService.foldersWithPendingFlags(ACCOUNT_ID))
                    .thenThrow(new DataAccessResourceFailureException("database is locked"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(accountRepository, never()).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), any(AccountLastError.class),
                    any(LocalDateTime.class));
            verify(lockManager).unlock(ACCOUNT_ID);
        }

        @Test
        @DisplayName("Stores the roles the listing detected for every folder, not only the synced ones")
        void reconcilesStoredRolesFromTheListing() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                            new FolderResponse("Robinson", "Robinson", FolderRole.USER)));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(syncStateService).reconcileRoles(ACCOUNT_ID,
                    Map.of("INBOX", FolderRole.INBOX, "Robinson", FolderRole.USER));
        }

        @Test
        @DisplayName("A failure to store the detected roles does not stop the pass")
        void reconcileFailureDoesNotStopThePass() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX)));
            doThrow(new DataAccessResourceFailureException("database is locked")).when(syncStateService)
                    .reconcileRoles(eq(ACCOUNT_ID), any());

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(), any());
            verify(accountRepository, never()).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), any(AccountLastError.class),
                    any(LocalDateTime.class));
            verify(lockManager).unlock(ACCOUNT_ID);
        }

        @Test
        @DisplayName("A pass is bracketed for the crash guard, and the bracket closes when the pass fails")
        void bracketsThePassForTheCrashGuard() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(new IllegalStateException("IMAP down"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            InOrder order = inOrder(crashGuard, imapFolderService);
            order.verify(crashGuard).enter(account);
            order.verify(imapFolderService).getFolders(ACCOUNT_ID);
            order.verify(crashGuard).exit(ACCOUNT_ID);
        }

        @Test
        @DisplayName("A crash guard that throws on entry still releases the account lock")
        void releasesTheLockWhenTheGuardThrows() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(crashGuard.enter(account)).thenThrow(new IllegalStateException("guard broke"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(lockManager).unlock(ACCOUNT_ID);
            verify(imapFolderService, never()).getFolders(anyLong());
            verify(crashGuard, never()).exit(anyLong());
        }

        @Test
        @DisplayName("A pass the crash guard turns away releases the lock, reports, and is not paired with an exit")
        void passTheGuardTurnsAwayReleasesTheLock() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(lockManager.unlock(ACCOUNT_ID)).thenReturn(true);
            when(crashGuard.enter(account)).thenReturn(false);

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            verify(imapFolderService, never()).getFolders(anyLong());
            verify(crashGuard, never()).exit(anyLong());
            verify(lockManager).unlock(ACCOUNT_ID);
            ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
            assertThat(events.getAllValues()).anySatisfy(
                    event -> assertThat(event).isInstanceOfSatisfying(MailSyncCycleCompletedEvent.class, completed -> {
                        assertThat(completed.newMessagesCount()).isZero();
                        assertThat(completed.allFoldersSynced()).isFalse();
                    }));
        }

        @Test
        @DisplayName("A pass that synced every folder itself starts the crash count over")
        void passThatSyncedEveryFolderStartsTheCrashCountOver() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of());

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(crashGuard).passCompleted(account);
        }

        @Test
        @DisplayName("A pass that skipped a folder another sync held leaves the crash count alone")
        void passThatSkippedAFolderLeavesTheCrashCount() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX)));
            // The read path holds INBOX, and may yet be the sync that ends the process.
            when(lockManager.tryLockFolder(ACCOUNT_ID, "INBOX")).thenReturn(false);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(crashGuard, never()).passCompleted(any());
            verify(crashGuard).exit(ACCOUNT_ID);
        }

        @Test
        @DisplayName("A pass that never got its folder listing leaves the crash count alone")
        void passWithoutAListingLeavesTheCrashCount() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(new IllegalStateException("IMAP down"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(crashGuard, never()).passCompleted(any());
        }

        @Test
        @DisplayName("A scheduled pass skips an account whose sync is paused after crashes")
        void scheduledPassSkipsAPausedAccount() {
            account.setSyncPaused(true);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(lockManager, never()).tryLock(anyLong(), anyBoolean());
            verify(imapFolderService, never()).getFolders(anyLong());
            verify(crashGuard, never()).enter(any());
            verify(crashGuard, never()).resumeIfPaused(any());
        }

        @Test
        @DisplayName("A manual sync resumes a paused account and runs the pass")
        void manualSyncResumesAPausedAccount() {
            account.setSyncPaused(true);
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of());

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            InOrder order = inOrder(crashGuard, imapFolderService);
            order.verify(crashGuard).resumeIfPaused(account);
            order.verify(crashGuard).enter(account);
            order.verify(imapFolderService).getFolders(ACCOUNT_ID);
        }

        @Test
        @DisplayName("Exception while listing folders writes last_error and releases the lock")
        void recordsLastErrorAndReleasesLockOnException() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(new RuntimeException("boom"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(lockManager).unlock(ACCOUNT_ID);
            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_ACCOUNT_FAILED);
            // The exception's own text stays in the log the catch writes, out of what an
            // account endpoint returns (API surface audit, §3).
            assertThat(captor.getValue().fallbackMessage()).contains("Account sync failed").contains("RuntimeException")
                    .doesNotContain("boom");
            assertThat(captor.getValue().args()).containsExactly(java.util.Map.entry("cause", "UNEXPECTED"));
        }

        @Test
        @DisplayName("A connection the server closed before the listing is rebuilt within the pass")
        void retriesAListingTheServerClosedTheConnectionUnder() {
            /*
             * The shape of 2026-10-13: the pooled connection passed its liveness probe and
             * the server dropped it under the LIST, so ImapConnectionManager wrapped a
             * StoreClosedException. The pass used to record MAIL_SYNC_CONNECTION_FAILED and
             * leave it standing until the next pass, five minutes later.
             */
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenThrow(new MailConnectionException("Critical IMAP error for account 7",
                            new StoreClosedException(mock(Store.class), "Connection dropped by server?")))
                    .thenReturn(List.of());

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(imapFolderService, times(2)).getFolders(ACCOUNT_ID);
            verify(imapFolderService).invalidateConnection(ACCOUNT_ID);
            verify(accountRepository, never()).updateLastErrorUnlessReauth(anyLong(), any(AccountLastError.class),
                    any());
            verify(accountRepository).clearLastError(eq(ACCOUNT_ID), any(LocalDateTime.class));
        }

        @Test
        @DisplayName("A server that keeps closing the connection under the listing is recorded once, when the retries run out")
        void recordsAListingWhoseRetriesRanOut() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenThrow(new MailConnectionException("Critical IMAP error for account 7",
                            new StoreClosedException(mock(Store.class), "Connection dropped by server?")));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            // RetryProperties in setUp allow three attempts: two reconnects between them.
            verify(imapFolderService, times(3)).getFolders(ACCOUNT_ID);
            verify(imapFolderService, times(2)).invalidateConnection(ACCOUNT_ID);
            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_CONNECTION_FAILED);
            verify(lockManager).unlock(ACCOUNT_ID);
        }

        @Test
        @DisplayName("A server that cannot be reached is left to the connect retry, not retried again by the listing")
        void leavesAnUnreachableServerToTheConnectRetry() {
            /*
             * The connect step already went through imapRetryTemplate before this error
             * arrived. Retrying it here ran out the listing's budget on every outage too —
             * the accelerated soak on #738 counted it as an exhausted hiccup D.
             */
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(new MailConnectionException(
                    "Critical IMAP error for account 7", new java.net.ConnectException("Connection refused")));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(imapFolderService).getFolders(ACCOUNT_ID);
            verify(imapFolderService, never()).invalidateConnection(anyLong());
            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_CONNECTION_FAILED);
        }

        @Test
        @DisplayName("A listing failure that is not transient is recorded without a retry")
        void doesNotRetryAPermanentListingFailure() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(
                    new IllegalStateException("wrapped", new MailAuthenticationException(new RuntimeException("no"))));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(imapFolderService).getFolders(ACCOUNT_ID);
            verify(imapFolderService, never()).invalidateConnection(anyLong());
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), any(AccountLastError.class),
                    any(LocalDateTime.class));
        }

        @Test
        @DisplayName("A connection closed under a folder's open is rebuilt within the pass, which goes on to the next folder")
        void retriesAFolderOpenTheServerClosedTheConnectionUnder() {
            /*
             * The shape of 2026-12-16 21:21: seznam.cz had cycled three folders on the
             * pooled connection and dropped it at the EXAMINE of spam. The pass ended there
             * and recorded MAIL_SYNC_ACCOUNT_FAILED, leaving the folders after it unsynced
             * and the error standing until the next pass, five minutes later.
             */
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                            new FolderResponse("spam", "spam", FolderRole.JUNK),
                            new FolderResponse("trash", "trash", FolderRole.TRASH)));
            // Lenient: the other folders' cycles call it too, and get the default.
            lenient().when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("spam"), any(), any()))
                    .thenThrow(closedAtTheOpen()).thenReturn(null);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(imapFolderService, times(2)).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("spam"), any(),
                    any());
            verify(imapFolderService).invalidateConnection(ACCOUNT_ID);
            verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("trash"), any(), any());
            verify(accountRepository, never()).updateLastErrorUnlessReauth(anyLong(), any(AccountLastError.class),
                    any());
            verify(lockManager).unlock(ACCOUNT_ID);
        }

        @Test
        @DisplayName("An unreachable server is recorded as a cause, not as a developer string")
        void classifiesConnectionFailure() {
            /*
             * last_error is what the failure toast reads out. The generic codes carry
             * e.getMessage(), which for this path is "Critical IMAP error for account 1:
             * Couldn't connect to host, port: ..., 993; timeout 30000" — English, with an
             * internal account id, inside an otherwise Czech sentence. Heard in full during
             * an NVDA session on 2026-09-03.
             */
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenThrow(new MailConnectionException("Critical IMAP error for account 1: timeout 30000",
                            new java.net.SocketTimeoutException("Read timed out")));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_CONNECTION_FAILED);
            assertThat(captor.getValue().args()).isEmpty();
            // The developer string survives where it belongs, in the log the catch
            // writes; the stored fallback names the class and the cause, not the text.
            assertThat(captor.getValue().fallbackMessage()).contains("MailConnectionException")
                    .doesNotContain("timeout 30000");
        }

        @Test
        @DisplayName("A failure that cannot be recorded either is still the cycle's answer, not an exception")
        void aHeldWriteLockEndsTheCycleWithAnAnswer() throws Exception {
            // Another program keeps the write lock: the cycle's first step does not get
            // it, and the record of that failure does not either.
            stubExecuteInFolderRunCallback(mock(Folder.class));
            when(transactionTemplate.execute(any())).thenThrow(new CannotAcquireLockException("locked"));
            doThrow(new CannotAcquireLockException("locked")).when(accountRepository)
                    .updateLastErrorUnlessReauth(eq(ACCOUNT_ID), any(AccountLastError.class), any(LocalDateTime.class));

            assertThat(service.performFullSyncCycle(account, "INBOX")).isFalse();

            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), any(AccountLastError.class),
                    any(LocalDateTime.class));
        }

        @Test
        @DisplayName("A rejected sign-in is classified even when it arrives wrapped")
        void classifiesAuthenticationFailureThroughTheCauseChain() {
            // The connection manager wraps, so the interesting case is not the top type.
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(
                    new IllegalStateException("wrapped", new MailAuthenticationException(new RuntimeException("no"))));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_AUTH_FAILED);
        }

        @Test
        @DisplayName("Clears last_error only after a fully clean pass over all role-matched folders")
        void clearsLastErrorAfterFullyCleanPass() throws Exception {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                            new FolderResponse("Sent", "[Gmail]/Sent", FolderRole.SENT)));
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), any(), any()))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(accountRepository).clearLastError(eq(ACCOUNT_ID), any(LocalDateTime.class));
            verify(accountRepository, never()).updateLastErrorUnlessReauth(anyLong(), any(AccountLastError.class),
                    any(LocalDateTime.class));
        }

        @Test
        @DisplayName("A failed folder blocks clearing last_error even when later folders succeed")
        void failedFolderBlocksClearingLastError() throws Exception {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                            new FolderResponse("Sent", "[Gmail]/Sent", FolderRole.SENT)));
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), any(), any()))
                    .thenReturn(new FolderSyncStateEntity());
            // INBOX fails, SENT succeeds afterwards.
            when(flagSyncService.handleUidValidity(any())).thenThrow(new RuntimeException("IMAP timeout"))
                    .thenReturn(true);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            // The INBOX failure is recorded...
            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED);
            // ...and the later successful SENT cycle must not erase it.
            verify(accountRepository, never()).clearLastError(anyLong(), any(LocalDateTime.class));
        }

        @Test
        @DisplayName("A folder whose state cannot be read for a lost database lock is recorded as failed")
        void lostLockAtTheFirstStepIsRecordedOnTheFolder() throws Exception {
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), any(), any()))
                    .thenThrow(new CannotAcquireLockException("database is locked"));

            assertThat(service.performFullSyncCycle(account, "INBOX")).isFalse();

            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED);
        }

        @Test
        @DisplayName("A folder whose cycle already runs elsewhere is skipped and blocks clearing last_error")
        void skipsFolderLockedElsewhereAndDoesNotClearLastError() throws Exception {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                            new FolderResponse("Sent", "[Gmail]/Sent", FolderRole.SENT)));
            // INBOX is being synced by a user-triggered cycle; SENT is free.
            when(lockManager.tryLockFolder(ACCOUNT_ID, "INBOX")).thenReturn(false);
            when(lockManager.tryLockFolder(ACCOUNT_ID, "[Gmail]/Sent")).thenReturn(true);
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), any(), any()))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            // Only SENT ran; the skipped INBOX released nothing it never acquired.
            verify(imapFolderService, times(1)).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND),
                    eq("[Gmail]/Sent"), any(), any());
            verify(imapFolderService, never()).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"),
                    any(), any());
            verify(lockManager, never()).unlockFolder(ACCOUNT_ID, "INBOX");
            verify(lockManager).unlockFolder(ACCOUNT_ID, "[Gmail]/Sent");
            // An incomplete pass must not clear a last_error the concurrent
            // cycle may be about to record.
            verify(accountRepository, never()).clearLastError(anyLong(), any(LocalDateTime.class));
        }

        @Test
        @DisplayName("Duplicate roles are reduced to one (first match)")
        void duplicateRolesLimitedToFirst() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                            new FolderResponse("Inbox2", "[Gmail]/Inbox2", FolderRole.INBOX)));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(imapFolderService, times(1)).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND),
                    eq("INBOX"), any(), any());
        }
    }

    /**
     * Reporting a finished pass back to the waiting user. The per-folder
     * {@code sync_completed} event cannot serve this: it is suppressed when the
     * folder downloaded nothing, which is the ordinary outcome of pressing
     * Synchronise, so the pass has to say so itself.
     */
    @Nested
    @DisplayName("completion of a user-triggered pass")
    class CycleCompletionReporting {

        @Test
        @DisplayName("A manual trigger asks the lock to have the pass reported")
        void manualTriggerRequestsReport() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of());

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            verify(lockManager).tryLock(ACCOUNT_ID, true);
        }

        @Test
        @DisplayName("The scheduled pass stays silent — it would announce itself every five minutes")
        void scheduledTriggerDoesNotRequestReport() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of());

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(lockManager).tryLock(ACCOUNT_ID, false);
        }

        @Test
        @DisplayName("A pass someone waits on publishes its completion, zero new messages included")
        void publishesCompletionWithZeroCount() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(lockManager.unlock(ACCOUNT_ID)).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of());

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            MailSyncCycleCompletedEvent event = capturePublished(MailSyncCycleCompletedEvent.class);
            assertThat(event.accountId()).isEqualTo(ACCOUNT_ID);
            assertThat(event.newMessagesCount()).isZero();
            // Nothing was skipped, so the client may read the zero as "no mail came".
            assertThat(event.allFoldersSynced()).isTrue();
        }

        @Test
        @DisplayName("A pass nobody waits on publishes nothing")
        void publishesNothingWhenNobodyIsWaiting() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(lockManager.unlock(ACCOUNT_ID)).thenReturn(false);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of());

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(eventPublisher, never()).publishEvent(any(MailSyncCycleCompletedEvent.class));
        }

        @Test
        @DisplayName("The count sums the folders that deliver new mail, and only those")
        void countSumsFoldersThatDeliverNewMail() throws Exception {
            grantLockAndReport();
            // Sent is mirrored, not delivered: counting it would report three
            // messages the user wrote on their phone as three new ones, and a first
            // pass over a fresh account as hundreds.
            stubFolderCycle(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX),
                    new FolderResponse("Newsletters", "Bulk", FolderRole.NEWSLETTERS),
                    new FolderResponse("Sent", "[Gmail]/Sent", FolderRole.SENT));
            // The pass walks rolesToSync order (INBOX, SENT, …, NEWSLETTERS), not the
            // order the folder list came in: 2 inbox, 300 sent, 3 newsletters.
            when(messageDownloader.syncNewMessages(any())).thenReturn(2).thenReturn(300).thenReturn(3);

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            assertThat(capturePublished(MailSyncCycleCompletedEvent.class).newMessagesCount()).isEqualTo(5);
        }

        @Test
        @DisplayName("A skipped folder marks the pass incomplete, so its zero cannot be read as \"nothing arrived\"")
        void skippedFolderMarksThePassIncomplete() {
            grantLockAndReport();
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX)));
            // INBOX is being synced by the cycle every GET /emails dispatches; it
            // downloads into the same mailbox without this pass seeing the count.
            when(lockManager.tryLockFolder(ACCOUNT_ID, "INBOX")).thenReturn(false);

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            MailSyncCycleCompletedEvent event = capturePublished(MailSyncCycleCompletedEvent.class);
            assertThat(event.newMessagesCount()).isZero();
            assertThat(event.allFoldersSynced()).isFalse();
        }

        @Test
        @DisplayName("Messages a transient blip left behind are still counted after the retry")
        void countSurvivesATransientRetry() throws Exception {
            grantLockAndReport();
            stubFolderCycle(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX));
            /*
             * The first attempt persists 4 messages and then hits a blip. Those batches
             * committed and advanced lastKnownUid, so the retry starts above them and
             * legitimately downloads none — without carrying the 4 out of the abandoned
             * attempt the pass would report zero for mail that landed.
             */
            when(messageDownloader.syncNewMessages(any())).thenReturn(4).thenReturn(0);
            when(flagSyncService.cleanupDeletedInWindow(any()))
                    .thenThrow(new MessagingException("failed to create new store connection")).thenReturn(List.of());

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            MailSyncCycleCompletedEvent event = capturePublished(MailSyncCycleCompletedEvent.class);
            assertThat(event.newMessagesCount()).isEqualTo(4);
            assertThat(event.allFoldersSynced()).isTrue();
        }

        private void grantLockAndReport() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(lockManager.unlock(ACCOUNT_ID)).thenReturn(true);
        }

        private void stubFolderCycle(FolderResponse... folders) throws MessagingException {
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of(folders));
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), any(), any()))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
        }

        @Test
        @DisplayName("A pass that failed outright still reports — that is when the user most needs an answer")
        void reportsCompletionAfterFailure() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(lockManager.unlock(ACCOUNT_ID)).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(new IllegalStateException("IMAP down"));

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            assertThat(capturePublished(MailSyncCycleCompletedEvent.class).newMessagesCount()).isZero();
        }

        /**
         * The pass publishes more than one kind of event (the error-state transition
         * rides along), so the assertions pick the one they are about instead of
         * assuming a single publish.
         */
        private <T> T capturePublished(Class<T> eventType) {
            ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
            return events.getAllValues().stream().filter(eventType::isInstance).map(eventType::cast).findFirst()
                    .orElseThrow(() -> new AssertionError("No " + eventType.getSimpleName() + " was published"));
        }
    }

    @Nested
    @DisplayName("A cycle asked for from outside the sync (#971)")
    class RequestedCycle {

        @BeforeEach
        void activeAccount() {
            account.setActive(true);
            lenient().when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));
            lenient().when(syncStateService.mirrorName(eq(ACCOUNT_ID), any()))
                    .thenAnswer(call -> Optional.of(call.getArgument(1)));
        }

        @Test
        @DisplayName("syncs the Inbox under the name its mirror has, not the INBOX the watch asks for")
        void syncsTheInboxUnderItsMirrorName() {
            when(syncStateService.mirrorName(ACCOUNT_ID, "INBOX")).thenReturn(Optional.of("Inbox"));
            when(lockManager.tryLockFolderOrRunAfter(ACCOUNT_ID, "Inbox")).thenReturn(true);

            service.onFolderCycleRequested(new FolderCycleRequestedEvent(ACCOUNT_ID, "INBOX"));

            verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("Inbox"), any(),
                    any());
            verify(lockManager, never()).tryLockFolderOrRunAfter(ACCOUNT_ID, "INBOX");
            verify(lockManager).unlockFolder(ACCOUNT_ID, "Inbox");
        }

        @Test
        @DisplayName("left to the pass while no sync has recorded the Inbox, whose name the server may spell another way")
        void leftToThePassWhileTheInboxIsNotRecorded() {
            when(syncStateService.mirrorName(ACCOUNT_ID, "INBOX")).thenReturn(Optional.empty());

            service.onFolderCycleRequested(new FolderCycleRequestedEvent(ACCOUNT_ID, "INBOX"));

            verifyNoInteractions(imapFolderService, lockManager);
            verify(syncStateService, never()).getOrCreateState(any(), any(), any());
        }

        @Test
        @DisplayName("runs one cycle of the folder, with no backfill, under a lock that queues rather than skips")
        void runsOneCycleUnderTheQueuingLock() {
            when(lockManager.tryLockFolderOrRunAfter(ACCOUNT_ID, "INBOX")).thenReturn(true);

            service.onFolderCycleRequested(new FolderCycleRequestedEvent(ACCOUNT_ID, "INBOX"));

            verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"), any(),
                    any());
            verify(imapFolderService, never()).executeInFolder(anyLong(), any(), any(), anyInt(), any());
            verify(lockManager, never()).tryLockFolder(anyLong(), any(String.class));
            verify(lockManager).unlockFolder(ACCOUNT_ID, "INBOX");
        }

        @Test
        @DisplayName("left to the running cycle, which the lock has recorded it is owed one after")
        void leftToTheRunningCycle() {
            when(lockManager.tryLockFolderOrRunAfter(ACCOUNT_ID, "INBOX")).thenReturn(false);

            service.onFolderCycleRequested(new FolderCycleRequestedEvent(ACCOUNT_ID, "INBOX"));

            verifyNoInteractions(imapFolderService);
            verify(lockManager, never()).unlockFolder(anyLong(), any(String.class));
        }

        @Test
        @DisplayName("skipped for an account that has since left the set anything syncs")
        void skippedForAnAccountThatLeft() {
            account.setRequiresReauth(true);

            service.onFolderCycleRequested(new FolderCycleRequestedEvent(ACCOUNT_ID, "INBOX"));
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.empty());
            service.onFolderCycleRequested(new FolderCycleRequestedEvent(ACCOUNT_ID, "INBOX"));

            verifyNoInteractions(imapFolderService);
            verify(lockManager, never()).tryLockFolderOrRunAfter(anyLong(), any(String.class));
        }
    }

    @Nested
    @DisplayName("syncAndBackfill")
    class SyncAndBackfill {

        /**
         * The two knobs this nested class drives: a backfill batch of 30 and a local
         * window limit of 300. The rest matches the shipped defaults.
         */
        private void stubSyncProperties() {
            when(mailProps.sync()).thenReturn(new SyncProperties(100, 200, java.time.Duration.ofMinutes(5),
                    java.time.Duration.ofSeconds(10), 50, 30, 300, 4, 256, 200, java.time.Duration.ofMinutes(30),
                    java.time.Duration.ofSeconds(30), java.time.Duration.ofHours(1), 500));
        }

        @Test
        @DisplayName("page=0 backfills the batch directly below the local edge, addressed by sequence number")
        void triggersBackfillOnFirstPage() throws Exception {
            Folder folder = mock(Folder.class);
            stubSyncProperties();
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(100L);
            when(folder.getMessageCount()).thenReturn(1790);
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.USER)))
                    .thenReturn(new FolderSyncStateEntity());

            service.syncAndBackfill(account, "INBOX", 0);

            // Local edge = 1790 - 100 = 1690; a batch of 30 below it = 1661..1690.
            verify(messageDownloader).downloadSequenceRange(any(), eq(1661), eq(1690));
        }

        @Test
        @DisplayName("A backfill that brings back refused moves tells the client; one of older history alone does not")
        void announcesRefusedMovesTheBackfillBroughtBack() throws Exception {
            Folder folder = mock(Folder.class);
            stubSyncProperties();
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(40L);
            when(folder.getMessageCount()).thenReturn(52);
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.USER)))
                    .thenReturn(new FolderSyncStateEntity());
            // Before and after each of the two backfills: UID 3 was back already.
            when(messageDownloader.restoredMoves(any())).thenReturn(Set.of(3L), Set.of(3L), Set.of(3L),
                    Set.of(1L, 2L, 3L));

            service.syncAndBackfill(account, "INBOX", 0);
            verify(eventPublisher, never()).publishEvent(argThat((Object event) -> changesTheList(event)));

            service.syncAndBackfill(account, "INBOX", 0);
            verify(eventPublisher).publishEvent(argThat(
                    (Object event) -> changesTheList(event) && ((MailSyncCompletedEvent) event).newMessagesCount() == 2
                            && ((MailSyncCompletedEvent) event).arrivedMessagesCount() == 0));
        }

        private static boolean changesTheList(Object event) {
            return event instanceof MailSyncCompletedEvent completed && completed.changedLocalCopy();
        }

        @Test
        @DisplayName("A sparse UID space no longer stalls the backfill — the batch is full whatever the UIDs are")
        void backfillProgressesOverSparseUidSpace() throws Exception {
            /*
             * Regression for the loop this replaced: the old backfill fetched the 30 UIDs
             * below the oldest local one, which in a long-lived mailbox (a local minimum of
             * 18263 with the next real message at 61072) covers no message at all. It
             * downloaded nothing, the local minimum stayed put, and the next folder open
             * asked for the identical empty range — forever. Sequence positions are dense,
             * so the same folder now yields a full batch of real messages no matter where
             * the UIDs sit.
             */
            Folder folder = mock(Folder.class);
            stubSyncProperties();
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(59L);
            when(folder.getMessageCount()).thenReturn(204);
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.USER)))
                    .thenReturn(new FolderSyncStateEntity());
            when(messageDownloader.downloadSequenceRange(any(), eq(116), eq(145))).thenReturn(30);

            service.syncAndBackfill(account, "INBOX", 0);

            verify(messageDownloader).downloadSequenceRange(any(), eq(116), eq(145));
        }

        @Test
        @DisplayName("A batch that would reach past the oldest message is clamped at sequence 1")
        void clampsAtTheOldestMessage() throws Exception {
            Folder folder = mock(Folder.class);
            stubSyncProperties();
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(40L);
            when(folder.getMessageCount()).thenReturn(52);
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.USER)))
                    .thenReturn(new FolderSyncStateEntity());

            service.syncAndBackfill(account, "INBOX", 0);

            // Edge at 12, a batch of 30 would reach -17; the folder starts at 1.
            verify(messageDownloader).downloadSequenceRange(any(), eq(1), eq(12));
        }

        @Test
        @DisplayName("page>0 only sync, no backfill")
        void noBackfillOnLaterPages() throws Exception {
            service.syncAndBackfill(account, "INBOX", 1);

            verify(imapFolderService, times(1)).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND),
                    eq("INBOX"), any(), any());
            // The backfill open is the other method; page>0 must not reach it at all.
            verify(imapFolderService, never()).executeInFolder(anyLong(), any(), any(), anyInt(), any());
            verify(messageDownloader, never()).downloadSequenceRange(any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("A fully mirrored folder fetches nothing — no history is left below the edge")
        void noBackfillWhenFolderFullyMirrored() throws Exception {
            Folder folder = mock(Folder.class);
            stubSyncProperties();
            stubExecuteInFolderRunCallback(folder);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(52L);
            when(folder.getMessageCount()).thenReturn(52);

            service.syncAndBackfill(account, "INBOX", 0);

            verify(messageDownloader, never()).downloadSequenceRange(any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("At the local window limit the backfill stops, so it cannot feed the pruner its own batch")
        void noBackfillAtLocalWindowLimit() throws Exception {
            Folder folder = mock(Folder.class);
            stubSyncProperties();
            // The backfill's open alone: a cycle that runs to its end refreshes the cached
            // server count from the folder, and only the backfill's guard is under test.
            when(imapFolderService.executeInFolder(eq(ACCOUNT_ID), any(), any(String.class), anyInt(), any()))
                    .thenAnswer(inv -> {
                        org.voxrox.mailbackend.feature.mail.service.ImapFolderAction<?> action = inv.getArgument(4);
                        return action.apply(folder, mock(UIDFolder.class));
                    });
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(300L);

            service.syncAndBackfill(account, "INBOX", 0);

            verify(messageDownloader, never()).downloadSequenceRange(any(), anyInt(), anyInt());
            // The server count is never even asked for — the guard fires first.
            verify(folder, never()).getMessageCount();
        }

        @Test
        @DisplayName("Does not sync a paused account from the read path")
        void readPathSkipsAPausedAccount() {
            account.setSyncPaused(true);

            service.syncAndBackfill(account, "INBOX", 0);

            verify(lockManager, never()).tryLockFolder(anyLong(), any());
            verify(imapFolderService, never()).executeInFolderResynced(anyLong(), any(), any(), any(), any());
            verify(crashGuard, never()).enter(any());
        }

        @Test
        @DisplayName("The read path's cycle is bracketed for the crash guard, also when it throws")
        void readPathCycleIsBracketedForTheCrashGuard() {
            when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"), any(),
                    any())).thenThrow(new RuntimeException("folder open failed"));

            service.syncAndBackfillAsync(account, "INBOX", 1);

            InOrder order = inOrder(crashGuard, imapFolderService);
            order.verify(crashGuard).enter(account);
            order.verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"),
                    any(), any());
            order.verify(crashGuard).exit(ACCOUNT_ID);
        }

        @Test
        @DisplayName("The read path never starts the crash count over: it syncs one folder, not the account")
        void readPathLeavesTheCrashCount() {
            Folder folder = mock(Folder.class);
            stubSyncProperties();
            stubExecuteInFolderRunCallback(folder);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(300L);

            service.syncAndBackfill(account, "INBOX", 0);

            verify(crashGuard).enter(account);
            verify(crashGuard).exit(ACCOUNT_ID);
            verify(crashGuard, never()).passCompleted(any());
        }

        @Test
        @DisplayName("A read-path sync the crash guard turns away releases the folder lock and touches no server")
        void readPathTheGuardTurnsAwayReleasesTheFolderLock() {
            when(crashGuard.enter(account)).thenReturn(false);

            service.syncAndBackfill(account, "INBOX", 0);

            verify(imapFolderService, never()).executeInFolderResynced(anyLong(), any(), any(), any(), any());
            verify(crashGuard, never()).exit(anyLong());
            verify(lockManager).unlockFolder(ACCOUNT_ID, "INBOX");
        }

        @Test
        @DisplayName("A crash guard that throws on entry still releases the folder lock")
        void readPathReleasesTheFolderLockWhenTheGuardThrows() {
            when(crashGuard.enter(account)).thenThrow(new IllegalStateException("guard broke"));

            service.syncAndBackfillAsync(account, "INBOX", 0);

            verify(lockManager).unlockFolder(ACCOUNT_ID, "INBOX");
            verify(crashGuard, never()).exit(anyLong());
        }

        @Test
        @DisplayName("Skips the whole cycle when the folder lock is held (duplicate dispatch dedup)")
        void skipsWhenFolderLockHeld() {
            when(lockManager.tryLockFolder(ACCOUNT_ID, "INBOX")).thenReturn(false);

            service.syncAndBackfill(account, "INBOX", 0);

            verify(imapFolderService, never()).executeInFolderResynced(anyLong(), any(), any(), any(), any());
            verify(imapFolderService, never()).executeInFolder(anyLong(), any(), any(), anyInt(), any());
            verify(messageRepository, never()).countByAccountIdAndFolderName(anyLong(), any());
            verify(lockManager, never()).unlockFolder(anyLong(), any());
        }

        @Test
        @DisplayName("Releases the folder lock even when the cycle throws")
        void releasesFolderLockOnFailure() {
            when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"), any(),
                    any())).thenThrow(new RuntimeException("folder open failed"));

            service.syncAndBackfillAsync(account, "INBOX", 1);

            verify(lockManager).unlockFolder(ACCOUNT_ID, "INBOX");
        }

        @Test
        @DisplayName("syncAndBackfillAsync catches outermost exception and writes last_error")
        void asyncBoundaryRecordsLastError() {
            when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"), any(),
                    any())).thenThrow(new RuntimeException("folder open failed"));

            service.syncAndBackfillAsync(account, "INBOX", 0);

            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED);
            assertThat(captor.getValue().fallbackMessage()).contains("Folder sync INBOX failed")
                    .contains("RuntimeException").doesNotContain("folder open failed");
            assertThat(captor.getValue().args()).containsEntry("folder", "INBOX").containsEntry("cause", "UNEXPECTED");
        }
    }

    /**
     * The scheduled pass extends the mirror of the folders it cycled, one step
     * each, until search finds the whole folder (#1128).
     */
    @Nested
    @DisplayName("header fill after the pass (#1128)")
    class HeaderFill {

        private static final FolderResponse INBOX = new FolderResponse("INBOX", "INBOX", FolderRole.INBOX);
        private static final FolderResponse SENT = new FolderResponse("Sent", "[Gmail]/Sent", FolderRole.SENT);

        private final Folder folder = mock(Folder.class);

        /** A window of 100, a fill step of 500 and the given local window limit. */
        private void stubSyncProperties(int localWindowLimit) {
            lenient().when(mailProps.sync())
                    .thenReturn(new SyncProperties(100, 200, java.time.Duration.ofMinutes(5),
                            java.time.Duration.ofSeconds(10), 50, 30, localWindowLimit, 4, 256, 200,
                            java.time.Duration.ofMinutes(30), java.time.Duration.ofSeconds(30),
                            java.time.Duration.ofHours(1), 500));
        }

        /**
         * A scheduled pass over the folders, each holding {@code serverCount} messages,
         * whose cycles get as far as {@code handleUidValidity} lets them.
         */
        private void passOver(int serverCount, FolderResponse... folders) throws Exception {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of(folders));
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), any(), any()))
                    .thenReturn(new FolderSyncStateEntity());
            when(folder.getMessageCount()).thenReturn(serverCount);
        }

        private static FolderSyncContext in(String folderName) {
            return argThat(ctx -> ctx != null && folderName.equals(ctx.folderName()));
        }

        private void verifyFillOpened(String folderName) {
            verify(imapFolderService).executeInFolder(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(folderName),
                    eq(Folder.READ_ONLY), any());
        }

        private void verifyFillNeverOpened(String folderName) {
            verify(imapFolderService, never()).executeInFolder(eq(ACCOUNT_ID), any(), eq(folderName), anyInt(), any());
        }

        @Test
        @DisplayName("After every cycle, each folder gains one step below its edge, newest window first")
        void fillsEachFolderOneStepAfterAllCycles() throws Exception {
            stubSyncProperties(10_000);
            passOver(2000, INBOX, SENT);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(eq(ACCOUNT_ID), any())).thenReturn(100L);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            // Both cycles ran before either folder was filled.
            InOrder order = inOrder(imapFolderService);
            order.verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(), any());
            order.verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("[Gmail]/Sent"), any(),
                    any());
            order.verify(imapFolderService).executeInFolder(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"),
                    eq(Folder.READ_ONLY), any());
            order.verify(imapFolderService).executeInFolder(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("[Gmail]/Sent"),
                    eq(Folder.READ_ONLY), any());
            // The edge at 2000 - 100 = 1900, a step of 500 below it in windows of 100.
            InOrder windows = inOrder(messageDownloader);
            for (int high = 1900; high > 1400; high -= 100) {
                windows.verify(messageDownloader).downloadSequenceRange(in("INBOX"), eq(high - 99), eq(high));
            }
            verify(messageDownloader, times(5)).downloadSequenceRange(in("[Gmail]/Sent"), anyInt(), anyInt());
            // The fill holds each folder's lock, as its cycle did.
            verify(lockManager, times(2)).unlockFolder(ACCOUNT_ID, "INBOX");
        }

        @Test
        @DisplayName("A folder its cycle saw mirrored whole is not opened again")
        void aFolderMirroredWholeIsNotOpened() throws Exception {
            stubSyncProperties(10_000);
            passOver(52, INBOX);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(52L);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verifyFillNeverOpened("INBOX");
        }

        @Test
        @DisplayName("The step stops at the local window limit, so the pruner is never handed what it brought")
        void theStepStopsAtTheLimit() throws Exception {
            stubSyncProperties(1000);
            passOver(5000, INBOX);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(800L);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            // 800 + 500 would pass the limit of 1000: only 200, sequence 4001-4200.
            verify(messageDownloader).downloadSequenceRange(in("INBOX"), eq(4101), eq(4200));
            verify(messageDownloader).downloadSequenceRange(in("INBOX"), eq(4001), eq(4100));
            verify(messageDownloader, times(2)).downloadSequenceRange(any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("A folder at the local window limit is not opened again")
        void aFolderAtTheLimitIsNotOpened() throws Exception {
            stubSyncProperties(1000);
            passOver(5000, INBOX);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(1000L);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verifyFillNeverOpened("INBOX");
        }

        @Test
        @DisplayName("A user waiting for the pass ends the fill before the next folder")
        void givesWayToAWaitingUser() throws Exception {
            stubSyncProperties(10_000);
            passOver(2000, INBOX, SENT);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(eq(ACCOUNT_ID), any())).thenReturn(100L);
            // Synchronise is pressed while the Inbox is being filled.
            when(lockManager.reportAwaited(ACCOUNT_ID)).thenReturn(false, true);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verifyFillOpened("INBOX");
            verifyFillNeverOpened("[Gmail]/Sent");
        }

        @Test
        @DisplayName("A folder whose own cycle has started since is skipped, and the next one is filled")
        void aFolderCycledElsewhereIsSkipped() throws Exception {
            stubSyncProperties(10_000);
            passOver(2000, INBOX, SENT);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(eq(ACCOUNT_ID), any())).thenReturn(100L);
            // The pass's cycle takes the Inbox; a cycle the watch asked for has it by the
            // fill.
            when(lockManager.tryLockFolder(ACCOUNT_ID, "INBOX")).thenReturn(true, false);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verifyFillNeverOpened("INBOX");
            verify(lockManager, times(1)).unlockFolder(ACCOUNT_ID, "INBOX");
            verifyFillOpened("[Gmail]/Sent");
        }

        @Test
        @DisplayName("A folder whose cycle failed is not filled")
        void aFailedCycleIsNotFilled() throws Exception {
            stubSyncProperties(10_000);
            passOver(2000, INBOX, SENT);
            when(flagSyncService.handleUidValidity(any())).thenThrow(new RuntimeException("IMAP timeout"))
                    .thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "[Gmail]/Sent")).thenReturn(100L);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verifyFillNeverOpened("INBOX");
            verifyFillOpened("[Gmail]/Sent");
        }

        @Test
        @DisplayName("A fill that fails ends the fill and leaves the pass clean")
        void aFailedFillLeavesThePassClean() throws Exception {
            stubSyncProperties(10_000);
            passOver(2000, INBOX, SENT);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(eq(ACCOUNT_ID), any())).thenReturn(100L);
            doThrow(new IllegalStateException("connection dropped")).when(imapFolderService)
                    .executeInFolder(eq(ACCOUNT_ID), any(), eq("INBOX"), anyInt(), any());

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(accountRepository, never()).updateLastErrorUnlessReauth(anyLong(), any(AccountLastError.class),
                    any(LocalDateTime.class));
            verify(accountRepository).clearLastError(eq(ACCOUNT_ID), any(LocalDateTime.class));
            verify(crashGuard).passCompleted(account);
            verify(lockManager, times(2)).unlockFolder(ACCOUNT_ID, "INBOX");
            // The next folder would meet the same connection.
            verifyFillNeverOpened("[Gmail]/Sent");
        }

        @Test
        @DisplayName("A window that fails ends its step: the newer windows stay next to the mirror, no older one is asked for")
        void aFailedWindowEndsItsStep() throws Exception {
            stubSyncProperties(10_000);
            passOver(2000, INBOX);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(100L);
            // Lenient: the newer window comes first and matches no stub, which strict
            // stubbing would take for a mistake.
            lenient().when(messageDownloader.downloadSequenceRange(in("INBOX"), eq(1701), eq(1800)))
                    .thenThrow(new MessagingException("connection dropped"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            // A window below the failed one would leave a gap between it and the mirror.
            InOrder windows = inOrder(messageDownloader);
            windows.verify(messageDownloader).downloadSequenceRange(in("INBOX"), eq(1801), eq(1900));
            windows.verify(messageDownloader).downloadSequenceRange(in("INBOX"), eq(1701), eq(1800));
            verify(messageDownloader, times(2)).downloadSequenceRange(any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("A step that fails inside its folder is logged there, and the next folder is still filled")
        void aStepThatFailsInsideItsFolderLeavesTheNextOne() throws Exception {
            stubSyncProperties(10_000);
            passOver(2000, INBOX, SENT);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(eq(ACCOUNT_ID), any())).thenReturn(100L);
            when(messageDownloader.downloadSequenceRange(in("INBOX"), anyInt(), anyInt()))
                    .thenThrow(new MessagingException("BAD"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(messageDownloader, times(5)).downloadSequenceRange(in("[Gmail]/Sent"), anyInt(), anyInt());
            verify(accountRepository).clearLastError(eq(ACCOUNT_ID), any(LocalDateTime.class));
        }

        @Test
        @DisplayName("The crash count starts over only once the fill has ended, since a crash in it is the pass's")
        void theCrashCountStartsOverAfterTheFill() throws Exception {
            stubSyncProperties(10_000);
            passOver(2000, INBOX);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(100L);

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            InOrder order = inOrder(imapFolderService, crashGuard);
            order.verify(imapFolderService).executeInFolder(eq(ACCOUNT_ID), any(), eq("INBOX"), anyInt(), any());
            order.verify(crashGuard).passCompleted(account);
            order.verify(crashGuard).exit(ACCOUNT_ID);
        }
    }

    @Nested
    @DisplayName("fetchServerCountAndEnsurePageLocally")
    class FetchServerCountAndEnsurePageLocally {

        /**
         * The shipped defaults: a download window of 100 and a listing depth of 10,000.
         * Lenient because a count that fails never reaches the lazy fetch.
         */
        @BeforeEach
        void stubSyncProperties() {
            lenient().when(mailProps.sync()).thenReturn(syncProperties(10_000));
        }

        private SyncProperties syncProperties(int localWindowLimit) {
            return new SyncProperties(100, 200, java.time.Duration.ofMinutes(5), java.time.Duration.ofSeconds(10), 50,
                    30, localWindowLimit, 4, 256, 200, java.time.Duration.ofMinutes(30),
                    java.time.Duration.ofSeconds(30), java.time.Duration.ofHours(1), 500);
        }

        @Test
        @DisplayName("local cache covers the page -> no lazy fetch, returns server count and refreshes cache")
        void noLazyFetchWhenLocalCovers() throws Exception {
            folderChangesWhileRead();
            Folder folder = mock(Folder.class);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(50L);
            when(folder.getMessageCount()).thenReturn(1790);
            stubExecuteInFolderRunCallback(folder);

            OptionalLong total = service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 0, 20);

            assertThat(total).hasValue(1790L);
            verify(messageDownloader, never()).downloadSequenceRange(any(), anyInt(), anyInt());
            verify(folderCountCache).put(ACCOUNT_ID, "INBOX", 1790L, 3L);
        }

        @Test
        @DisplayName("page beyond local cache -> lazy-fetches the range in windows of 100, returns server count")
        void lazyFetchesWhenPageBeyondLocal() throws Exception {
            folderChangesWhileRead();
            Folder folder = mock(Folder.class);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(100L);
            when(folder.getMessageCount()).thenReturn(1790);
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.USER)))
                    .thenReturn(new FolderSyncStateEntity());
            // page 5, size 50 -> needed = 300; endSeq = 1790 - 100 = 1690; startSeq = 1790
            // - 300 + 1 = 1491; newest window first.
            when(messageDownloader.downloadSequenceRange(any(), anyInt(), anyInt())).thenReturn(100);

            OptionalLong total = service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 5, 50);

            assertThat(total).hasValue(1790L);
            InOrder windows = inOrder(messageDownloader);
            windows.verify(messageDownloader).downloadSequenceRange(any(), eq(1591), eq(1690));
            windows.verify(messageDownloader).downloadSequenceRange(any(), eq(1491), eq(1590));
            windows.verifyNoMoreInteractions();
            verify(folderCountCache).put(ACCOUNT_ID, "INBOX", 1790L, 3L);
        }

        @Test
        @DisplayName("The count runs interactive and the download runs background — the split the lanes exist for")
        void countIsInteractiveAndDownloadIsBackground() throws Exception {
            Folder folder = mock(Folder.class);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(100L);
            when(folder.getMessageCount()).thenReturn(1790);
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.USER)))
                    .thenReturn(new FolderSyncStateEntity());

            service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 5, 50);

            // The count is what the user is blocked on ("page X of Y"), so it must not
            // be able to queue behind a sync cycle.
            verify(imapFolderService).executeInFolder(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq("INBOX"),
                    eq(jakarta.mail.Folder.READ_ONLY), any());
            // The download inserts rows from a range derived from the local count, so
            // it stays on the lane the sync cycle uses and keeps being serialized
            // against it by the connection lock (v0.1.0 smoke, bug F).
            verify(imapFolderService).executeInFolder(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"),
                    eq(jakarta.mail.Folder.READ_ONLY), any());
        }

        @Test
        @DisplayName("The sequence range comes from the background SELECT's own count, not the interactive one")
        void rangeUsesTheCountOfTheFolderItAddresses() throws Exception {
            Folder folder = mock(Folder.class);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(100L);
            // Two messages arrive between the two SELECTs. IMAP sequence numbers are
            // relative to the selected folder, so addressing positions in the second
            // session with the first session's count would shift the whole range by
            // two and silently download the wrong window.
            when(folder.getMessageCount()).thenReturn(1790, 1792);
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.USER)))
                    .thenReturn(new FolderSyncStateEntity());

            OptionalLong total = service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 5, 50);

            // The paginator gets the interactive count it asked for...
            assertThat(total).hasValue(1790L);
            // ...while the range is computed from 1792: endSeq = 1792 - 100,
            // startSeq = 1792 - min(300, 1792) + 1, in two windows.
            verify(messageDownloader).downloadSequenceRange(any(), eq(1593), eq(1692));
            verify(messageDownloader).downloadSequenceRange(any(), eq(1493), eq(1592));
        }

        @Test
        @DisplayName("A failure opening the folder for the download does not lose the server count")
        void backgroundOpenFailureKeepsTheServerCount() throws Exception {
            folderChangesWhileRead();
            Folder folder = mock(Folder.class);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(100L);
            when(folder.getMessageCount()).thenReturn(1790);
            // Interactive open runs the callback; the background open throws the way
            // ImapFolderExecutor reports a folder that vanished — before the lambda,
            // and unchecked.
            when(imapFolderService.executeInFolder(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), any(String.class), anyInt(),
                    any())).thenAnswer(inv -> {
                        countChanges.incrementAndGet();
                        ImapFolderAction<?> action = inv.getArgument(4);
                        return action.apply(folder, mock(UIDFolder.class));
                    });
            when(imapFolderService.executeInFolder(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), any(String.class), anyInt(),
                    any())).thenThrow(new ResourceNotFoundException("folder gone", "error.folder.notFoundOnServer"));

            OptionalLong total = service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 5, 50);

            // The count was already fetched and cached; throwing it away would make the
            // paginator show the local count for a folder whose real size is known.
            assertThat(total).hasValue(1790L);
            verify(folderCountCache).put(ACCOUNT_ID, "INBOX", 1790L, 3L);
        }

        /**
         * B1-9. The range down to a deep page used to be taken whole: a click on the
         * last page of a large folder asked for every message between the mirror and
         * the oldest one, and what it downloaded was pruned again after the next cycle.
         */
        @Test
        @DisplayName("A page below the listing depth downloads only down to the depth")
        void deepPageStopsAtTheListingDepth() throws Exception {
            when(mailProps.sync()).thenReturn(syncProperties(300));
            Folder folder = mock(Folder.class);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(250L);
            when(folder.getMessageCount()).thenReturn(1790);
            stubExecuteInFolderRunCallback(folder);
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.USER)))
                    .thenReturn(new FolderSyncStateEntity());

            // The last page of the folder: needed = 1800, capped at the depth of 300, so
            // endSeq = 1790 - 250 = 1540 and startSeq = 1790 - 300 + 1 = 1491.
            OptionalLong total = service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 35, 50);

            assertThat(total).hasValue(1790L);
            verify(messageDownloader).downloadSequenceRange(any(), eq(1491), eq(1540));
            verifyNoMoreInteractions(messageDownloader);
        }

        @Test
        @DisplayName("A mirror at the listing depth downloads nothing, however deep the page")
        void mirrorAtTheDepthDownloadsNothing() throws Exception {
            when(mailProps.sync()).thenReturn(syncProperties(300));
            Folder folder = mock(Folder.class);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(300L);
            when(folder.getMessageCount()).thenReturn(1790);
            stubExecuteInFolderRunCallback(folder);

            OptionalLong total = service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 35, 50);

            assertThat(total).hasValue(1790L);
            verify(imapFolderService, never()).executeInFolder(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), any(), anyInt(),
                    any());
        }

        @Test
        @DisplayName("A page inside the local mirror opens no second folder")
        void pageWithinMirrorSkipsTheBackgroundOpen() throws Exception {
            Folder folder = mock(Folder.class);
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, "INBOX")).thenReturn(500L);
            when(folder.getMessageCount()).thenReturn(1790);
            stubExecuteInFolderRunCallback(folder);

            service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 0, 20);

            verify(imapFolderService, never()).executeInFolder(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), any(), anyInt(),
                    any());
        }

        @Test
        @DisplayName("MessagingException during fetch -> no count, cache untouched")
        void noCountOnMessagingException() throws Exception {
            Folder folder = mock(Folder.class);
            when(folder.getMessageCount()).thenThrow(new MessagingException("server down"));
            stubExecuteInFolderRunCallback(folder);

            OptionalLong total = service.fetchServerCountAndEnsurePageLocally(account, "INBOX", 0, 20);

            assertThat(total).isEmpty();
            verify(messageDownloader, never()).downloadSequenceRange(any(), anyInt(), anyInt());
            verify(folderCountCache, never()).put(anyLong(), any(), anyLong(), anyLong());
        }
    }

    /**
     * What the cycle asks the SELECT for, and what it stops asking afterwards. No
     * integration test can cover this: GreenMail advertises neither CONDSTORE nor
     * QRESYNC, so a real SELECT here never resynchronizes anything.
     */
    @Nested
    @DisplayName("QRESYNC — the resync request and the branch it takes")
    class ResyncRequest {

        private FolderSyncStateEntity stateWith(@Nullable Long uidValidity, @Nullable Long modseq) {
            FolderSyncStateEntity state = new FolderSyncStateEntity();
            state.setUidValidity(uidValidity);
            state.setLastKnownModseq(modseq);
            return state;
        }

        private org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest captureRequest() {
            ArgumentCaptor<org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest> captor = ArgumentCaptor
                    .forClass(org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest.class);
            verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("INBOX"),
                    captor.capture(), any());
            return captor.getValue();
        }

        @Test
        @DisplayName("The request carries the mirrored UID window, so the server reports only about it")
        void requestCarriesTheMirroredWindow() {
            when(syncStateService.findState(ACCOUNT_ID, "INBOX")).thenReturn(Optional.of(stateWith(12L, 77L)));
            when(messageRepository.findMinUid(ACCOUNT_ID, "INBOX")).thenReturn(10L);
            when(messageRepository.findMaxUid(ACCOUNT_ID, "INBOX")).thenReturn(50L);

            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(captureRequest())
                    .isEqualTo(new org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest(12L,
                            77L, 10L, 50L));
        }

        @Test
        @DisplayName("A folder with no MODSEQ baseline yet is not resynchronized")
        void folderWithoutModseqBaselineIsNotResynchronized() {
            when(syncStateService.findState(ACCOUNT_ID, "INBOX")).thenReturn(Optional.of(stateWith(12L, null)));

            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(captureRequest()).isNull();
        }

        /**
         * The -1 Angus reports for "no HIGHESTMODSEQ", stored by builds before the
         * CONDSTORE open. Sent as a QRESYNC parameter it is rejected — Dovecot answers
         * "Invalid QRESYNC parameters" — so it must not be sent at all.
         */
        @Test
        @DisplayName("A stored -1 is no MODSEQ baseline, so the folder is not resynchronized")
        void storedMinusOneIsNoBaseline() {
            when(syncStateService.findState(ACCOUNT_ID, "INBOX")).thenReturn(Optional.of(stateWith(12L, -1L)));

            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(captureRequest()).isNull();
        }

        /**
         * The widest range a VANISHED (EARLIER) may be asked about: a server keeping to
         * the known-UID range can then never exceed what BoundedImapProtocol accepts.
         * One UID wider and the folder takes the CONDSTORE path instead.
         */
        @Test
        @DisplayName("A window up to the VANISHED bound is resynchronized, one UID wider is not (audit B1-3)")
        void windowWiderThanTheVanishedBoundIsNotResynchronized() {
            long bound = BoundedImapProtocol.MAX_EARLIER_VANISHED_UIDS;
            when(syncStateService.findState(ACCOUNT_ID, "INBOX")).thenReturn(Optional.of(stateWith(12L, 77L)));
            when(messageRepository.findMinUid(ACCOUNT_ID, "INBOX")).thenReturn(1L);
            when(messageRepository.findMaxUid(ACCOUNT_ID, "INBOX")).thenReturn(bound, bound + 1);

            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);
            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            ArgumentCaptor<org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest> captor = ArgumentCaptor
                    .forClass(org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest.class);
            verify(imapFolderService, times(2)).executeInFolderResynced(eq(ACCOUNT_ID), eq(Lane.BACKGROUND),
                    eq("INBOX"), captor.capture(), any());
            assertThat(captor.getAllValues()).containsExactly(
                    new org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest(12L, 77L, 1L,
                            bound),
                    null);
        }

        /**
         * The window is what the request is for, so a folder holding no rows cannot
         * describe one — and asking with a made-up range would tell the server the
         * client knows about messages it does not have.
         */
        @Test
        @DisplayName("A folder with no local rows is not resynchronized")
        void folderWithoutLocalRowsIsNotResynchronized() {
            when(syncStateService.findState(ACCOUNT_ID, "INBOX")).thenReturn(Optional.of(stateWith(12L, 77L)));
            when(messageRepository.findMinUid(ACCOUNT_ID, "INBOX")).thenReturn(null);

            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(captureRequest()).isNull();
        }

        /**
         * The point of the whole change: when the SELECT resynchronized, the cycle
         * issues neither the CHANGEDSINCE fetch nor the full UID enumeration — the
         * O(server folder) command that used to run every five minutes per folder.
         */
        @Test
        @DisplayName("A resynchronized SELECT replaces both per-cycle commands")
        void resyncEventsReplaceTheCondstoreCommands() throws Exception {
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), any(), any()))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            List<MailEvent> events = List.of();
            when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), any(), any(String.class), any(), any()))
                    .thenAnswer(inv -> {
                        org.voxrox.mailbackend.feature.mail.service.ImapResyncFolderAction<?> action = inv
                                .getArgument(4);
                        return action.apply(mock(Folder.class), mock(UIDFolder.class), events);
                    });

            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            verify(flagSyncService).applyResyncEvents(any(), eq(events));
            verify(flagSyncService).cleanupDeletedViaUidEnumerationIfDue(any());
            verify(flagSyncService, never()).syncMessageFlagsCondstore(any());
            verify(flagSyncService, never()).cleanupDeletedViaUidEnumeration(any());
            verify(flagSyncService, never()).syncMessageFlagsBatched(any());
        }

        /**
         * The negative of the previous test, and the reason the executor's contract
         * separates "not resynchronized" (null) from "resynchronized, nothing changed"
         * (empty list): a server that cannot resynchronize must still get its
         * enumeration every cycle, or deletions would stop being noticed at all.
         */
        @Test
        @DisplayName("A plain open still runs the per-cycle deletion path")
        void plainOpenStillEnumerates() throws Exception {
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), any(), any()))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            stubExecuteInFolderRunCallback(mock(Folder.class));

            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            verify(flagSyncService, never()).applyResyncEvents(any(), any());
            verify(flagSyncService, never()).cleanupDeletedViaUidEnumerationIfDue(any());
            verify(flagSyncService).cleanupDeletedInWindow(any());
        }
    }

    @Nested
    @DisplayName("performFullSyncCycle — last_error propagation")
    class LastErrorPropagation {

        @Test
        @DisplayName("Successful cycle returns true, writes lastSyncAt via UPDATE and does not touch last_error")
        void successfulCycleDoesNotClearLastError() throws Exception {
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);

            boolean result = service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(result).isTrue();
            // last_error clearing is owned by syncAllFolders (only after a fully
            // clean pass over all folders) — a single folder cycle must not clear
            // it, otherwise this folder's success would erase another folder's
            // standing error.
            verify(accountRepository, never()).clearLastError(anyLong(), any(LocalDateTime.class));
            // Regression for the optimistic-lock fix: lastSyncAt must go through
            // a dedicated UPDATE, not through save(detached entity).
            verify(syncStateService).touchLastSyncAt(any(), any(LocalDateTime.class));
        }

        @Test
        @DisplayName("Sync failure returns false and writes last_error with the folder name and exception class")
        void setsLastErrorOnFailure() throws Exception {
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenThrow(new RuntimeException("IMAP timeout"));

            boolean result = service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(result).isFalse();
            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED);
            assertThat(captor.getValue().fallbackMessage()).contains("Folder sync INBOX failed")
                    .contains("RuntimeException").doesNotContain("IMAP timeout");
        }

        @Test
        @DisplayName("OptimisticLockingFailureException is caught and writes last_error (audit has its own action)")
        void handlesOptimisticLockConflict() throws Exception {
            // After fix A this state should not occur, but we verify the catch
            // and forward-safety audit action via regression — if the optimistic
            // lock ever returns, the operator sees 'sync_optimistic_lock_conflict'
            // instead of the generic 'sync_folder' and recognizes this as a known issue.
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any()))
                    .thenThrow(new OptimisticLockingFailureException("Row was already updated"));

            service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED);
            assertThat(captor.getValue().fallbackMessage()).contains("Folder sync INBOX failed")
                    .contains("OptimisticLockingFailureException");
        }

    }

    @Nested
    @DisplayName("performFullSyncCycle — flags waiting for the server (#1063)")
    class WaitingFlags {

        @Test
        @DisplayName("Written once before the folder is opened, so the reconciliation reads them, retry or not")
        void writtenOnceBeforeTheCycleOpensTheFolder() throws Exception {
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            // The first attempt meets a blip, the retried one succeeds.
            when(messageDownloader.syncNewMessages(any()))
                    .thenThrow(new MessagingException("failed to create new store connection")).thenReturn(0);

            assertThat(service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX)).isTrue();

            InOrder order = inOrder(imapActionService, imapFolderService);
            order.verify(imapActionService).replayPendingFlags(ACCOUNT_ID, "INBOX");
            order.verify(imapFolderService, times(2)).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(),
                    any());
            verify(imapActionService, times(1)).replayPendingFlags(ACCOUNT_ID, "INBOX");
        }
    }

    @Nested
    @DisplayName("moves and deletes waiting for the server (#1063)")
    class WaitingMoves {

        @Test
        @DisplayName("Carried out once before the folder is opened, so the cycle finds the message gone, retry or not")
        void carriedOutOnceBeforeTheCycleOpensTheFolder() throws Exception {
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            // The first attempt meets a blip, the retried one succeeds.
            when(messageDownloader.syncNewMessages(any()))
                    .thenThrow(new MessagingException("failed to create new store connection")).thenReturn(0);

            assertThat(service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX)).isTrue();

            InOrder order = inOrder(imapActionService, imapFolderService);
            order.verify(imapActionService).replayPendingMoves(ACCOUNT_ID, "INBOX");
            order.verify(imapFolderService, times(2)).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(),
                    any());
            verify(imapActionService, times(1)).replayPendingMoves(ACCOUNT_ID, "INBOX");
        }

        @Test
        @DisplayName("A refused move's message is downloaded back after the holes, in the same cycle")
        void refusedMovesAreRestoredAfterTheHoles() throws Exception {
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageDownloader.reconcileServerOnlyUids(any(), any(), anyInt())).thenReturn(2);

            assertThat(service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX)).isTrue();

            InOrder order = inOrder(messageDownloader);
            order.verify(messageDownloader).reconcileServerOnlyUids(any(), any(), eq(0));
            // The holes took two of the pass's room in the window.
            order.verify(messageDownloader).restoreRefusedMoves(any(), eq(2));
        }

        @Test
        @DisplayName("The account's pass carries out every folder's waiting moves before it syncs any folder")
        void thePassCarriesOutEveryFolderFirst() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", FolderRole.INBOX)));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            InOrder order = inOrder(imapActionService, imapFolderService);
            order.verify(imapActionService).replayAllPendingMoves(ACCOUNT_ID);
            order.verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(), any());
        }
    }

    @Nested
    @DisplayName("performFullSyncCycle — transient retry (bug D)")
    class TransientRetry {

        @Test
        @DisplayName("A transient blip is retried after reconnecting and the cycle then succeeds (no last_error)")
        void transientBlipRetriedThenSucceeds() throws Exception {
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            // First cycle hits the Angus "failed to create new store connection" blip;
            // after reconnecting, the retried cycle succeeds.
            when(messageDownloader.syncNewMessages(any()))
                    .thenThrow(new MessagingException("failed to create new store connection")).thenReturn(0);

            boolean result = service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(result).isTrue();
            verify(imapFolderService).invalidateConnection(ACCOUNT_ID);
            verify(accountRepository, never()).updateLastErrorUnlessReauth(anyLong(), any(AccountLastError.class),
                    any(LocalDateTime.class));
        }

        @Test
        @DisplayName("A transient blip that never recovers is recorded once after the bounded retries are exhausted")
        void transientBlipExhaustsRetriesThenRecorded() throws Exception {
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageDownloader.syncNewMessages(any()))
                    .thenThrow(new MessagingException("failed to create new store connection"));

            boolean result = service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(result).isFalse();
            // maxAttempts=3 -> two reconnect-and-retry rounds before giving up.
            verify(imapFolderService, times(2)).invalidateConnection(ACCOUNT_ID);
            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED);
        }

        @Test
        @DisplayName("A connection the server closed while the folder was being opened is rebuilt, and the cycle succeeds")
        void connectionClosedAtTheOpenIsRetriedThenSucceeds() throws Exception {
            Folder folder = mock(Folder.class);
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(eq(ACCOUNT_ID), eq("INBOX"), eq(FolderRole.INBOX)))
                    .thenReturn(new FolderSyncStateEntity());
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            // The first open meets the BYE before the action runs; the second opens.
            when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(), any()))
                    .thenThrow(closedAtTheOpen()).thenAnswer(inv -> {
                        ImapResyncFolderAction<?> action = inv.getArgument(4);
                        return action.apply(folder, mock(UIDFolder.class), null);
                    });

            boolean result = service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(result).isTrue();
            verify(imapFolderService, times(2)).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(),
                    any());
            verify(imapFolderService).invalidateConnection(ACCOUNT_ID);
            verify(accountRepository, never()).updateLastErrorUnlessReauth(anyLong(), any(AccountLastError.class),
                    any(LocalDateTime.class));
        }

        @Test
        @DisplayName("A server that keeps closing the connection at the open is recorded as the folder's failure once")
        void connectionClosedAtEveryOpenExhaustsRetriesThenRecorded() {
            when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(), any()))
                    .thenThrow(closedAtTheOpen());

            boolean result = service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX);

            assertThat(result).isFalse();
            verify(imapFolderService, times(3)).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(),
                    any());
            verify(imapFolderService, times(2)).invalidateConnection(ACCOUNT_ID);
            ArgumentCaptor<AccountLastError> captor = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastErrorUnlessReauth(eq(ACCOUNT_ID), captor.capture(),
                    any(LocalDateTime.class));
            assertThat(captor.getValue().code()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED);
            assertThat(captor.getValue().args()).containsEntry("folder", "INBOX")
                    .containsEntry(AccountLastErrorCode.CAUSE, "CONNECTION");
        }

        @Test
        @DisplayName("A server refusing the connection with a BYE greeting is left to the connect retry, not retried here")
        void refusedConnectionIsNotRetriedByTheCycle() {
            /*
             * The same Angus shape as the open's BYE, a MessagingException around a
             * ConnectionException, met in the connect step (IMAPStore.protocolConnect)
             * rather than under a command. Connecting has a retry of its own; retrying it
             * again here would spend this budget on every refusal, which #739 took out of
             * the listing for the same reason.
             */
            ConnectionException greeting = new ConnectionException("* BYE Too many connections");
            when(imapFolderService.executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(), any()))
                    .thenThrow(new MailConnectionException("Critical IMAP error for account 7",
                            new MessagingException(greeting.getMessage(), greeting)));

            assertThatThrownBy(() -> service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX))
                    .isInstanceOf(MailConnectionException.class);

            verify(imapFolderService).executeInFolderResynced(eq(ACCOUNT_ID), any(), eq("INBOX"), any(), any());
            verify(imapFolderService, never()).invalidateConnection(anyLong());
        }
    }

    /**
     * What {@link ImapFolderExecutor} throws when the server ends the session under
     * a folder's EXAMINE: Outlook.com's line once the OAuth token had expired
     * (2026-12-16), in the StoreClosedException the executor reports it as.
     */
    private static MailOperationException closedAtTheOpen() {
        ConnectionException bye = new ConnectionException("* BYE Session invalidated - AccessTokenExpired");
        return new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "Failed to communicate with the server",
                new StoreClosedException(mock(Store.class), bye.getMessage(),
                        new MessagingException(bye.getMessage(), bye)));
    }

    /**
     * What a folder's completion may announce outside the app. Every download
     * reloads the list, but only mail that has just arrived may become a Windows
     * notification: a first sync would otherwise announce the mailbox's history,
     * and a mirror of Sent the user's own messages.
     */
    @Nested
    @DisplayName("performFullSyncCycle — mail that arrived")
    class ArrivalReporting {

        private static final long MIRRORED_UP_TO = 41L;

        @Test
        @DisplayName("A first sync downloads its window, and none of it has arrived")
        void firstSyncWindowHasNotArrived() throws Exception {
            MailSyncCompletedEvent event = runCycle(state("INBOX", FolderRole.INBOX, 0L), FolderRole.INBOX, 200, 0);

            assertThat(event.newMessagesCount()).isEqualTo(200);
            assertThat(event.arrivedMessagesCount()).isZero();
        }

        @Test
        @DisplayName("Mail downloaded above the inbox's mirror has arrived")
        void forwardDownloadIntoInboxHasArrived() throws Exception {
            MailSyncCompletedEvent event = runCycle(state("INBOX", FolderRole.INBOX, MIRRORED_UP_TO), FolderRole.INBOX,
                    3, 0);

            assertThat(event.newMessagesCount()).isEqualTo(3);
            assertThat(event.arrivedMessagesCount()).isEqualTo(3);
        }

        @Test
        @DisplayName("What the user moved into the inbox reloads the list but has not arrived")
        void mailTheUserMovedHereHasNotArrived() throws Exception {
            when(expectedArrivals.countDownloaded(ACCOUNT_ID, "INBOX", MIRRORED_UP_TO)).thenReturn(2);

            MailSyncCompletedEvent event = runCycle(state("INBOX", FolderRole.INBOX, MIRRORED_UP_TO), FolderRole.INBOX,
                    3, 0);

            assertThat(event.newMessagesCount()).isEqualTo(3);
            assertThat(event.arrivedMessagesCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("Nor does the pass a user waits for count it as new")
        void thePassDoesNotCountWhatTheUserMovedHere() throws Exception {
            FolderSyncStateEntity inbox = state("INBOX", FolderRole.INBOX, MIRRORED_UP_TO);
            when(lockManager.tryLock(ACCOUNT_ID, true)).thenReturn(true);
            when(lockManager.unlock(ACCOUNT_ID)).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", 0, FolderRole.INBOX, null)));
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(ACCOUNT_ID, "INBOX", FolderRole.INBOX)).thenReturn(inbox);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageDownloader.syncNewMessages(any())).thenReturn(1);
            when(expectedArrivals.countDownloaded(ACCOUNT_ID, "INBOX", MIRRORED_UP_TO)).thenReturn(1);

            service.syncAllFolders(account, SyncTrigger.MANUAL);

            ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
            assertThat(events.getAllValues()).filteredOn(MailSyncCycleCompletedEvent.class::isInstance).singleElement()
                    .extracting(event -> ((MailSyncCycleCompletedEvent) event).newMessagesCount()).isEqualTo(0);
        }

        @Test
        @DisplayName("Nor when an attempt that met it was abandoned for a blip")
        void anAbandonedAttemptDoesNotCountWhatTheUserMovedHere() throws Exception {
            stubPassThatFailsAfterItsDownload(new MessagingException("failed to create new store connection"));

            assertThat(newMessagesOfAManualPass()).isEqualTo(2);
        }

        @Test
        @DisplayName("Nor when the cycle that met it failed")
        void aFailedCycleDoesNotCountWhatTheUserMovedHere() throws Exception {
            stubPassThatFailsAfterItsDownload(new IllegalStateException("cleanup failed"));

            assertThat(newMessagesOfAManualPass()).isEqualTo(2);
        }

        /**
         * Three messages come down into the inbox, one of them moved there by the user,
         * and what follows the download fails once.
         */
        private void stubPassThatFailsAfterItsDownload(Exception failure) throws Exception {
            FolderSyncStateEntity inbox = state("INBOX", FolderRole.INBOX, MIRRORED_UP_TO);
            when(lockManager.tryLock(ACCOUNT_ID, true)).thenReturn(true);
            when(lockManager.unlock(ACCOUNT_ID)).thenReturn(true);
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("INBOX", "INBOX", 0, FolderRole.INBOX, null)));
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(ACCOUNT_ID, "INBOX", FolderRole.INBOX)).thenReturn(inbox);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageDownloader.syncNewMessages(any())).thenReturn(3).thenReturn(0);
            when(expectedArrivals.countDownloaded(ACCOUNT_ID, "INBOX", MIRRORED_UP_TO)).thenReturn(1).thenReturn(0);
            when(flagSyncService.cleanupDeletedInWindow(any())).thenThrow(failure).thenReturn(List.of());
        }

        private int newMessagesOfAManualPass() {
            service.syncAllFolders(account, SyncTrigger.MANUAL);

            ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
            return events.getAllValues().stream().filter(MailSyncCycleCompletedEvent.class::isInstance)
                    .map(MailSyncCycleCompletedEvent.class::cast).findFirst()
                    .orElseThrow(() -> new AssertionError("No MailSyncCycleCompletedEvent was published"))
                    .newMessagesCount();
        }

        @Test
        @DisplayName("Newsletters deliver new mail as the inbox does")
        void forwardDownloadIntoNewslettersHasArrived() throws Exception {
            MailSyncCompletedEvent event = runCycle(state("newsletters", FolderRole.NEWSLETTERS, MIRRORED_UP_TO),
                    FolderRole.NEWSLETTERS, 2, 0);

            assertThat(event.arrivedMessagesCount()).isEqualTo(2);
        }

        @Test
        @DisplayName("A mirror of Sent is the user's own mail, downloaded but not arrived")
        void sentMirrorHasNotArrived() throws Exception {
            MailSyncCompletedEvent event = runCycle(state("Sent", FolderRole.SENT, MIRRORED_UP_TO), FolderRole.SENT, 3,
                    0);

            assertThat(event.newMessagesCount()).isEqualTo(3);
            assertThat(event.arrivedMessagesCount()).isZero();
        }

        @Test
        @DisplayName("Opening a folder syncs it as USER, and the stored role still decides")
        void readPathGoesByTheStoredRole() throws Exception {
            // GET /emails runs this cycle with FolderRole.USER. Going by that, mail the
            // read path happened to download first would never be announced: the next
            // scheduled pass starts above it.
            MailSyncCompletedEvent event = runCycle(state("INBOX", FolderRole.INBOX, MIRRORED_UP_TO), FolderRole.USER,
                    3, 0);

            assertThat(event.arrivedMessagesCount()).isEqualTo(3);
        }

        @Test
        @DisplayName("An inbox mirrored empty has a mirror all the same: the first mail into it has arrived")
        void firstMailIntoAnInboxMirroredEmptyHasArrived() throws Exception {
            // A folder that has never held a message (UIDNEXT 1) records no uid at its
            // first sync; the completed cycle is what says it has been mirrored.
            FolderSyncStateEntity mirroredEmpty = state("INBOX", FolderRole.INBOX, 0L);
            mirroredEmpty.setLastSyncAt(LocalDateTime.now().minusMinutes(5));

            MailSyncCompletedEvent event = runCycle(mirroredEmpty, FolderRole.INBOX, 1, 0);

            assertThat(event.arrivedMessagesCount()).isEqualTo(1);
        }

        @Test
        @DisplayName("A pass that discards the mirror after a UIDVALIDITY change leaves the folder as never synced")
        void uidValidityResetLeavesTheFolderUnsynced() throws Exception {
            FolderSyncStateEntity state = state("INBOX", FolderRole.INBOX, MIRRORED_UP_TO);
            state.setLastSyncAt(LocalDateTime.now().minusMinutes(5));
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(ACCOUNT_ID, "INBOX", FolderRole.INBOX)).thenReturn(state);
            when(flagSyncService.handleUidValidity(any())).thenAnswer(invocation -> {
                // The reset as FlagSyncService leaves the state it was handed.
                FolderSyncStateEntity reset = invocation.<FolderSyncContext>getArgument(0).syncState();
                reset.setLastKnownUid(0L);
                reset.setLastSyncAt(null);
                return false;
            });

            assertThat(service.performFullSyncCycle(account, "INBOX", FolderRole.INBOX)).isTrue();

            verify(syncStateService, never()).touchLastSyncAt(any(), any());
            assertThat(MessageDownloader.takesInitialWindow(state)).as("the next pass rebuilds from the initial window")
                    .isTrue();
        }

        @Test
        @DisplayName("Holes refilled inside the mirror reload the list but have not arrived")
        void refilledHolesHaveNotArrived() throws Exception {
            MailSyncCompletedEvent event = runCycle(state("INBOX", FolderRole.INBOX, MIRRORED_UP_TO), FolderRole.INBOX,
                    1, 4);

            assertThat(event.newMessagesCount()).isEqualTo(5);
            assertThat(event.arrivedMessagesCount()).isEqualTo(1);
        }

        private FolderSyncStateEntity state(String folderName, FolderRole storedRole, long lastKnownUid) {
            FolderSyncStateEntity state = new FolderSyncStateEntity(account, folderName, storedRole);
            state.setLastKnownUid(lastKnownUid);
            return state;
        }

        private MailSyncCompletedEvent runCycle(FolderSyncStateEntity state, FolderRole calledWith, int forward,
                int refilledHoles) throws Exception {
            String folderName = state.getFolderName();
            stubExecuteInFolderRunCallback(mock(Folder.class));
            stubTransactionTemplateExecuteRunCallback();
            when(syncStateService.getOrCreateState(ACCOUNT_ID, folderName, calledWith)).thenReturn(state);
            when(flagSyncService.handleUidValidity(any())).thenReturn(true);
            when(messageDownloader.syncNewMessages(any())).thenReturn(forward);
            if (refilledHoles > 0) {
                when(messageDownloader.reconcileServerOnlyUids(any(), any(), anyInt())).thenReturn(refilledHoles);
            }

            assertThat(service.performFullSyncCycle(account, folderName, calledWith)).isTrue();

            ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher, org.mockito.Mockito.atLeastOnce()).publishEvent(events.capture());
            return events.getAllValues().stream().filter(MailSyncCompletedEvent.class::isInstance)
                    .map(MailSyncCompletedEvent.class::cast).findFirst()
                    .orElseThrow(() -> new AssertionError("No MailSyncCompletedEvent was published"));
        }
    }

    /**
     * The sync error state is pushed to the client edge-triggered: the scheduler
     * runs a pass every five minutes, so anything per-pass would notify the user
     * that often for as long as a mail server stays unreachable.
     */
    @Nested
    @DisplayName("sync error state transitions")
    class ErrorStateTransitions {

        @BeforeEach
        void grantAccountLock() {
            when(lockManager.tryLock(eq(ACCOUNT_ID), anyBoolean())).thenReturn(true);
            lenient().when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of());
        }

        @Test
        @DisplayName("First failure emits sync_failed; the pass after it, still failing the same way, emits nothing")
        void emitsOnceWhileTheFailurePersists() {
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(new IllegalStateException("IMAP down"));
            when(accountRepository.findLastErrorCode(ACCOUNT_ID))
                    .thenReturn(Optional.of(AccountLastErrorCode.MAIL_SYNC_ACCOUNT_FAILED.name()));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            // The second pass starts from the state the first one left behind — which is
            // what the loaded entity carries in production.
            account.setLastErrorCode(AccountLastErrorCode.MAIL_SYNC_ACCOUNT_FAILED.name());
            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher, times(1)).publishEvent(events.capture());
            MailSyncErrorStateChangedEvent event = (MailSyncErrorStateChangedEvent) events.getValue();
            assertThat(event.accountId()).isEqualTo(ACCOUNT_ID);
            assertThat(event.errorCode()).isEqualTo(AccountLastErrorCode.MAIL_SYNC_ACCOUNT_FAILED.name());
        }

        @Test
        @DisplayName("A clean pass after a standing failure emits the recovery")
        void emitsRecoveryWhenTheErrorClears() {
            account.setLastErrorCode(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED.name());
            when(accountRepository.findLastErrorCode(ACCOUNT_ID)).thenReturn(Optional.empty());

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher).publishEvent(events.capture());
            assertThat(((MailSyncErrorStateChangedEvent) events.getValue()).errorCode()).isNull();
        }

        @Test
        @DisplayName("A clean pass on a healthy account emits nothing")
        void staysSilentWhenNothingChanged() {
            when(accountRepository.findLastErrorCode(ACCOUNT_ID)).thenReturn(Optional.empty());

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(eventPublisher, never()).publishEvent(any(MailSyncErrorStateChangedEvent.class));
        }

        @Test
        @DisplayName("A failure that swaps one code for another is not a transition")
        void staysSilentWhenOneFailureCodeReplacesAnother() {
            /*
             * The shape that made the client announce the same outage twice. last_error is
             * one account-scoped slot and syncAndBackfill writes MAIL_SYNC_FOLDER_FAILED
             * into it without publishing, so while a mail server is down the code flips
             * between the folder and account variants and every scheduled cycle looked like
             * a fresh failure. The client cannot even tell them apart — it reads only
             * whether errorCode is null.
             */
            account.setLastErrorCode(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED.name());
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(new IllegalStateException("IMAP down"));
            when(accountRepository.findLastErrorCode(ACCOUNT_ID))
                    .thenReturn(Optional.of(AccountLastErrorCode.MAIL_SYNC_ACCOUNT_FAILED.name()));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(eventPublisher, never()).publishEvent(any(MailSyncErrorStateChangedEvent.class));
        }

        @Test
        @DisplayName("An account that starts failing still emits, whichever code it lands on")
        void emitsWhenAHealthyAccountStartsFailing() {
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenThrow(new IllegalStateException("IMAP down"));
            when(accountRepository.findLastErrorCode(ACCOUNT_ID))
                    .thenReturn(Optional.of(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED.name()));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
            verify(eventPublisher).publishEvent(events.capture());
            assertThat(((MailSyncErrorStateChangedEvent) events.getValue()).errorCode())
                    .isEqualTo(AccountLastErrorCode.MAIL_SYNC_FOLDER_FAILED.name());
        }

        @Test
        @DisplayName("A failing state read never turns a completed sync into a failed one")
        void readFailureIsSwallowed() {
            when(accountRepository.findLastErrorCode(ACCOUNT_ID)).thenThrow(new IllegalStateException("DB busy"));

            service.syncAllFolders(account, SyncTrigger.SCHEDULED);

            verify(lockManager).unlock(ACCOUNT_ID);
        }
    }
}
