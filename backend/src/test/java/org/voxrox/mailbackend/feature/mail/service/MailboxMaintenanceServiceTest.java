package org.voxrox.mailbackend.feature.mail.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.config.mail.SyncProperties;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;

@ExtendWith(MockitoExtension.class)
class MailboxMaintenanceServiceTest {

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private MailClientProperties mailProps;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void enforceLocalWindowLimitAsyncShouldDeleteOlderMessagesWhenLimitReached() {
        MailboxMaintenanceService service = new MailboxMaintenanceService(messageRepository, mailProps,
                transactionTemplate);
        when(mailProps.sync()).thenReturn(syncProperties(3));
        when(messageRepository.countByAccountIdAndFolderName(7L, "INBOX")).thenReturn(4L);
        when(messageRepository.findLatestUids(7L, "INBOX", 3)).thenReturn(List.of(30L, 20L, 10L));
        when(messageRepository.deleteOlderThan(7L, "INBOX", 10L)).thenReturn(5);
        when(transactionTemplate.execute(any()))
                .thenAnswer(invocation -> invocation.<TransactionCallback<?>>getArgument(0).doInTransaction(null));

        service.enforceLocalWindowLimitAsync(7L, "INBOX");

        verify(messageRepository).deleteOlderThan(7L, "INBOX", 10L);
    }

    /**
     * The common case: the folder holds fewer rows than the limit, so there is
     * nothing to prune. Reading up to {@code local-window-limit} UIDs to find that
     * out is the cost this guard removes — the method runs after every folder
     * cycle.
     */
    @Test
    void enforceLocalWindowLimitAsyncShouldNotReadUidsBelowTheLimit() {
        MailboxMaintenanceService service = new MailboxMaintenanceService(messageRepository, mailProps,
                transactionTemplate);
        when(mailProps.sync()).thenReturn(syncProperties(3));
        when(messageRepository.countByAccountIdAndFolderName(7L, "INBOX")).thenReturn(2L);

        service.enforceLocalWindowLimitAsync(7L, "INBOX");

        verify(messageRepository, never()).findLatestUids(eq(7L), eq("INBOX"), anyInt());
        verify(messageRepository, never()).deleteOlderThan(eq(7L), eq("INBOX"), anyLong());
    }

    /**
     * Exactly on the limit is a no-op as well, which is why the guard may use
     * {@code <=}: the threshold would be the folder's oldest UID and
     * {@code uid < threshold} matches no row.
     */
    @Test
    void enforceLocalWindowLimitAsyncShouldNotReadUidsExactlyOnTheLimit() {
        MailboxMaintenanceService service = new MailboxMaintenanceService(messageRepository, mailProps,
                transactionTemplate);
        when(mailProps.sync()).thenReturn(syncProperties(3));
        when(messageRepository.countByAccountIdAndFolderName(7L, "INBOX")).thenReturn(3L);

        service.enforceLocalWindowLimitAsync(7L, "INBOX");

        verify(messageRepository, never()).findLatestUids(eq(7L), eq("INBOX"), anyInt());
        verify(messageRepository, never()).deleteOlderThan(eq(7L), eq("INBOX"), anyLong());
    }

    @Test
    void enforceLocalWindowLimitAsyncShouldSwallowRepositoryFailure() {
        MailboxMaintenanceService service = new MailboxMaintenanceService(messageRepository, mailProps,
                transactionTemplate);
        when(mailProps.sync()).thenReturn(syncProperties(3));
        when(messageRepository.countByAccountIdAndFolderName(7L, "INBOX")).thenThrow(new RuntimeException("db busy"));

        service.enforceLocalWindowLimitAsync(7L, "INBOX");

        verify(messageRepository, never()).findLatestUids(eq(7L), eq("INBOX"), anyInt());
        verify(messageRepository, never()).deleteOlderThan(eq(7L), eq("INBOX"), anyLong());
    }

    @Test
    void enforceLocalWindowLimitAsyncShouldSwallowALostLock() {
        MailboxMaintenanceService service = new MailboxMaintenanceService(messageRepository, mailProps,
                transactionTemplate);
        when(mailProps.sync()).thenReturn(syncProperties(3));
        when(messageRepository.countByAccountIdAndFolderName(7L, "INBOX")).thenReturn(4L);
        when(transactionTemplate.execute(any())).thenThrow(new CannotAcquireLockException("database is locked"));

        service.enforceLocalWindowLimitAsync(7L, "INBOX");

        verify(messageRepository, never()).deleteOlderThan(eq(7L), eq("INBOX"), anyLong());
    }

    private static SyncProperties syncProperties(int localWindowLimit) {
        return new SyncProperties(100, 200, Duration.ofMinutes(5), Duration.ofSeconds(10), 50, 30, localWindowLimit, 4,
                256, 200, Duration.ofMinutes(30), Duration.ofSeconds(30), java.time.Duration.ofHours(1), 500);
    }
}
