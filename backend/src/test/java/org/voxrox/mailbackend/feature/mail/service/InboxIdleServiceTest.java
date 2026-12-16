package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.util.unit.DataSize;
import org.voxrox.mailbackend.core.config.mail.ImapIdleProperties;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.mail.dto.FolderConstants;
import org.voxrox.mailbackend.feature.mail.event.FolderCycleRequestedEvent;

/**
 * Which accounts the Inbox watch (#971) takes on, and how it turns the server's
 * reports into cycles. What the watch does on the wire is
 * {@link InboxIdleGreenMailIT}'s.
 */
class InboxIdleServiceTest {

    private static final Long ACCOUNT_ID = 3L;
    private static final Duration LONG = Duration.ofHours(1);
    private static final Duration DEBOUNCE = Duration.ofMillis(50);
    private static final Duration RECONNECT = Duration.ofMillis(100);

    private final ImapConnectionManager connections = mock(ImapConnectionManager.class);
    private final AccountRepository accountRepository = mock(AccountRepository.class);
    private final List<Object> published = new CopyOnWriteArrayList<>();
    private InboxIdleService service;

    @AfterEach
    void shutdown() {
        if (service != null) {
            service.shutdown();
        }
    }

    private InboxIdleService service(boolean enabled) {
        // No check fires and no failed connection is retried within a test.
        service = new InboxIdleService(connections, accountRepository, published::add,
                new IdleCrashGuard(accountRepository, mock(Environment.class)), new ImapIdleProperties(enabled,
                        Duration.ofMinutes(9), LONG, DEBOUNCE, LONG, LONG, DataSize.ofMegabytes(4)));
        return service;
    }

    private static AccountEntity account() {
        AccountEntity account = new AccountEntity();
        account.setId(ACCOUNT_ID);
        account.setActive(true);
        return account;
    }

    @Test
    @DisplayName("Switched off, the watch opens no connection")
    void switchedOff() {
        service(false).watch(List.of(account()));

        assertThat(service.isWatching(ACCOUNT_ID)).isFalse();
        verifyNoInteractions(connections);
    }

    @Test
    @DisplayName("An account whose sync is paused after crashes is not watched")
    void pausedAccountIsNotWatched() {
        AccountEntity paused = account();
        paused.setSyncPaused(true);

        service(true).watch(List.of(paused));

        assertThat(service.isWatching(ACCOUNT_ID)).isFalse();
        verifyNoInteractions(connections);
    }

    @Test
    @DisplayName("An account whose watch was stopped after crashes is not watched, and one short of it is")
    void stoppedAfterCrashesIsNotWatched() throws Exception {
        AccountEntity stopped = account();
        stopped.setIdleCrashes(IdleCrashGuard.CRASHES_BEFORE_STOP);

        service(true).watch(List.of(stopped));

        assertThat(service.isWatching(ACCOUNT_ID)).isFalse();
        verifyNoInteractions(connections);

        AccountEntity shortOfIt = account();
        shortOfIt.setIdleCrashes(IdleCrashGuard.CRASHES_BEFORE_STOP - 1);
        when(connections.openIdleStore(ACCOUNT_ID)).thenReturn(mock(Store.class));
        service.watch(List.of(shortOfIt));

        verify(connections, timeout(5_000)).openIdleStore(ACCOUNT_ID);
    }

    @Test
    @DisplayName("A watch is marked in the database from before its first connection until it ends")
    void aWatchIsMarkedWhileItRuns() throws Exception {
        Store store = mock(Store.class);
        when(connections.openIdleStore(ACCOUNT_ID)).thenReturn(store);

        service(true).watch(List.of(account()));
        verify(accountRepository, timeout(5_000)).clearIdleStarted(ACCOUNT_ID);

        var order = inOrder(accountRepository, connections);
        order.verify(accountRepository).markIdleStarted(eq(ACCOUNT_ID), any());
        order.verify(connections).openIdleStore(ACCOUNT_ID);
        order.verify(connections).releaseIdleStore(ACCOUNT_ID, store);
        order.verify(accountRepository).clearIdleStarted(ACCOUNT_ID);
    }

    @Test
    @DisplayName("A server that does not offer IDLE gets its connection back and is not asked again until restart")
    void serverWithoutIdle() throws Exception {
        Store store = mock(Store.class);
        when(connections.openIdleStore(ACCOUNT_ID)).thenReturn(store);
        service(true).watch(List.of(account()));

        verify(connections, timeout(5_000)).releaseIdleStore(ACCOUNT_ID, store);
        await(() -> !service.isWatching(ACCOUNT_ID), "the watch to end");
        service.watch(List.of(account()));

        assertThat(service.isWatching(ACCOUNT_ID)).isFalse();
        verify(connections, times(1)).openIdleStore(ACCOUNT_ID);
    }

    @Test
    @DisplayName("An account that leaves the passes loses its watch, even one waiting to reconnect")
    void anAccountThatLeavesLosesItsWatch() throws Exception {
        when(connections.openIdleStore(ACCOUNT_ID)).thenThrow(new MessagingException("connection refused"));
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account()));
        service(true).watch(List.of(account()));
        // Asked whether to reconnect: the watcher is now in its wait.
        verify(accountRepository, timeout(5_000)).findById(ACCOUNT_ID);

        service.watch(List.of());

        assertThat(service.isWatching(ACCOUNT_ID)).isFalse();
        verify(connections).closeIdleStore(ACCOUNT_ID);
        verify(connections, times(1)).openIdleStore(ACCOUNT_ID);
    }

    @Test
    @DisplayName("A watch whose account was switched off meanwhile does not reconnect")
    void noReconnectForAnAccountSwitchedOff() throws Exception {
        AccountEntity switchedOff = account();
        switchedOff.setActive(false);
        when(connections.openIdleStore(ACCOUNT_ID)).thenThrow(new MessagingException("connection refused"));
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(switchedOff));

        service(true).watch(List.of(account()));

        await(() -> !service.isWatching(ACCOUNT_ID), "the watch to end");
        verify(connections, times(1)).openIdleStore(ACCOUNT_ID);
    }

    @Test
    @DisplayName("A burst of reports is one cycle of the Inbox, and a report after it is another")
    void aBurstIsOneCycle() throws Exception {
        service(true);

        service.mailArrived(ACCOUNT_ID);
        service.mailArrived(ACCOUNT_ID);
        service.mailArrived(ACCOUNT_ID);
        await(() -> published.size() == 1, "the first request");
        service.mailArrived(ACCOUNT_ID);
        await(() -> published.size() == 2, "the second request");
        Thread.sleep(DEBOUNCE.multipliedBy(4).toMillis());

        assertThat(published).hasSize(2).allSatisfy(
                event -> assertThat(event).isEqualTo(new FolderCycleRequestedEvent(ACCOUNT_ID, FolderConstants.INBOX)));
        verify(connections, never()).openIdleStore(ACCOUNT_ID);
    }

    @Test
    @DisplayName("A server that refuses the connection is asked again after a wait that doubles")
    void aRefusedConnectionWaitsLongerEachTime() throws Exception {
        List<Long> attempts = new CopyOnWriteArrayList<>();
        when(connections.openIdleStore(ACCOUNT_ID)).thenAnswer(_ -> {
            attempts.add(System.nanoTime());
            throw new MessagingException("connection refused");
        });
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account()));

        reconnectingService().watch(List.of(account()));

        assertWaitsDouble(attempts);
    }

    @Test
    @DisplayName("A server that drops the connection before an IDLE is answered is asked again as rarely as one that refuses it")
    void aConnectionDroppedAtOnceWaitsLongerEachTime() throws Exception {
        List<Long> attempts = new CopyOnWriteArrayList<>();
        IMAPStore store = mock(IMAPStore.class);
        IMAPFolder inbox = mock(IMAPFolder.class);
        when(store.hasCapability("IDLE")).thenReturn(true);
        when(store.getFolder(FolderConstants.INBOX)).thenReturn(inbox);
        // Signed in and the Inbox open, then the connection goes before the first
        // IDLE is answered: no better than one that was never opened.
        doThrow(new MessagingException("connection dropped")).when(inbox).idle();
        when(connections.openIdleStore(ACCOUNT_ID)).thenAnswer(_ -> {
            attempts.add(System.nanoTime());
            return store;
        });
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account()));

        reconnectingService().watch(List.of(account()));

        assertWaitsDouble(attempts);
    }

    /** A watch whose failed connection is opened again after {@link #RECONNECT}. */
    private InboxIdleService reconnectingService() {
        service = new InboxIdleService(connections, accountRepository, published::add,
                new IdleCrashGuard(accountRepository, mock(Environment.class)), new ImapIdleProperties(true,
                        Duration.ofMinutes(9), LONG, DEBOUNCE, RECONNECT, LONG, DataSize.ofMegabytes(4)));
        return service;
    }

    /**
     * The waits between the first four attempts are at least one, two and four
     * times {@link #RECONNECT}. Lower bounds only, so a slow machine cannot fail
     * it; a wait that did not grow would be about {@link #RECONNECT} each time.
     */
    private static void assertWaitsDouble(List<Long> attempts) {
        await(() -> attempts.size() >= 4, "four attempts");
        long reconnect = RECONNECT.toNanos();
        assertThat(attempts.get(1) - attempts.get(0)).as("the first wait").isGreaterThanOrEqualTo(reconnect);
        assertThat(attempts.get(2) - attempts.get(1)).as("the second wait").isGreaterThanOrEqualTo(2 * reconnect);
        assertThat(attempts.get(3) - attempts.get(2)).as("the third wait").isGreaterThanOrEqualTo(4 * reconnect);
    }

    private static void await(BooleanSupplier condition, String what) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for " + what);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted waiting for " + what, e);
            }
        }
    }
}
