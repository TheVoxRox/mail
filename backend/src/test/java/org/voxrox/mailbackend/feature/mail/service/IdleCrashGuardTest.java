package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.env.MockEnvironment;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;

/**
 * The Inbox watch's crash guard (#971): what it counts at startup, when it
 * stops a watch, and what starts the count over.
 */
@ExtendWith(MockitoExtension.class)
class IdleCrashGuardTest {

    private static final Long ACCOUNT_ID = 7L;

    @Mock
    private AccountRepository accountRepository;

    private IdleCrashGuard guard;

    @BeforeEach
    void setUp() {
        guard = new IdleCrashGuard(accountRepository, new MockEnvironment());
    }

    private static AccountEntity account(int crashes) {
        AccountEntity account = new AccountEntity();
        account.setId(ACCOUNT_ID);
        account.setEmail("jan.novak@example.com");
        account.setIdleCrashes(crashes);
        return account;
    }

    @Test
    @DisplayName("A watch the shell restarted the backend out of counts as a crash, and the third stops it")
    void countsUpToTheStop() {
        when(accountRepository.findByIdleStartedAtIsNotNull()).thenReturn(List.of(account(0)), List.of(account(2)));

        guard.reconcileInterruptedWatches("1");
        guard.reconcileInterruptedWatches("1");

        verify(accountRepository).recordIdleCrash(ACCOUNT_ID, 1);
        verify(accountRepository).recordIdleCrash(ACCOUNT_ID, IdleCrashGuard.CRASHES_BEFORE_STOP);
        assertThat(guard.allows(account(IdleCrashGuard.CRASHES_BEFORE_STOP - 1))).isTrue();
        assertThat(guard.allows(account(IdleCrashGuard.CRASHES_BEFORE_STOP))).isFalse();
        // The account's sync is not the guard's to touch.
        verify(accountRepository, never()).recordSyncCrash(anyLong(), anyInt(), any(Boolean.class));
    }

    @Test
    @DisplayName("A start the shell did not report as a restart after a crash starts every watch afresh")
    void aStartResetsEveryWatch() {
        guard.reconcileInterruptedWatches(null);
        guard.reconcileInterruptedWatches(" ");

        verify(accountRepository, times(2)).resetIdleCrashGuard();
        verify(accountRepository, never()).findByIdleStartedAtIsNotNull();
        verify(accountRepository, never()).recordIdleCrash(anyLong(), anyInt());
    }

    @Test
    @DisplayName("A database that cannot answer at startup does not end the startup")
    void aFailedReadDoesNotEndTheStartup() {
        when(accountRepository.findByIdleStartedAtIsNotNull())
                .thenThrow(new DataAccessResourceFailureException("locked"));

        assertThatCode(() -> guard.reconcileInterruptedWatches("1")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("The marker stays while any watch of the account runs, and goes with the last")
    void theMarkerFollowsTheLastWatch() {
        guard.started(ACCOUNT_ID);
        // A watch that was stopped is still ending when the next one starts.
        guard.started(ACCOUNT_ID);
        guard.ended(ACCOUNT_ID);

        verify(accountRepository, times(1)).markIdleStarted(eq(ACCOUNT_ID), any());
        verify(accountRepository, never()).clearIdleStarted(ACCOUNT_ID);

        guard.ended(ACCOUNT_ID);
        // An end with nothing running changes nothing.
        guard.ended(ACCOUNT_ID);

        verify(accountRepository, times(1)).clearIdleStarted(ACCOUNT_ID);
    }

    @Test
    @DisplayName("A connection that answered the end of an IDLE starts the count over")
    void aWorkingConnectionStartsTheCountOver() {
        guard.proven(ACCOUNT_ID);

        verify(accountRepository).clearIdleCrashes(ACCOUNT_ID);
    }

    @Test
    @DisplayName("A write the guard cannot make does not stop the watch")
    void aFailedWriteDoesNotStopTheWatch() {
        doThrow(new DataAccessResourceFailureException("locked")).when(accountRepository)
                .markIdleStarted(eq(ACCOUNT_ID), any());

        assertThatCode(() -> guard.started(ACCOUNT_ID)).doesNotThrowAnyException();
    }
}
