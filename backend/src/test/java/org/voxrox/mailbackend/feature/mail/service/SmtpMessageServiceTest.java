package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.retry.support.RetryTemplate;
import org.voxrox.mailbackend.core.config.RetryConfig;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.exception.AccountNotFoundException;
import org.voxrox.mailbackend.feature.account.AccountLastError;
import org.voxrox.mailbackend.feature.account.AccountLastErrorCode;
import org.voxrox.mailbackend.feature.account.dto.AccountConnectionDetails;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountConnectionDetailsService;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.auth.dto.AuthType;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.MailRequest;
import org.voxrox.mailbackend.feature.mail.dto.SendNotification;
import org.voxrox.mailbackend.feature.mail.dto.SseEvent;
import org.voxrox.mailbackend.feature.mail.dto.SyncNotification;
import org.voxrox.mailbackend.feature.mail.entity.DraftRecipientsEntity;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageCopyRow;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Unit tests for {@link SmtpMessageService}.
 *
 * What this class verifies:
 *
 * - Early-exit paths in {@code sendDraftAsync} (draft not in DB, draft belongs
 * to a different account). - Boundary handling: any exception inside async
 * methods lands in {@code accountRepository.updateLastError(...)} and is not
 * propagated outward (the methods run in the {@code @Async} executor, so an
 * uncaught exception would have no handler). - The delivery itself, in
 * {@code SuccessfulSend}.
 *
 * <p>
 * This class used to say that the send could not be exercised because the
 * pipeline was tightly coupled to {@code jakarta.mail.Session.getInstance} and
 * would need static mocking. That stopped being true when the transport moved
 * behind {@link SmtpTransportFactory}, which is mocked here like anything else
 * — but the belief outlived the refactor, and the success branch stayed
 * unasserted until a PIT sweep found every mutant on it alive.
 */
@ExtendWith(MockitoExtension.class)
class SmtpMessageServiceTest {

    private static final Long ACCOUNT_ID = 11L;
    private static final Long OTHER_ACCOUNT_ID = 22L;
    private static final String STABLE_ID = "draft-stable-id";
    private static final String MESSAGE_ID = "<draft@voxrox.org>";
    private static final String SEND_ID = "send-id-123";

    @Mock
    private AccountService accountService;
    @Mock
    private AccountConnectionDetailsService connectionDetailsService;
    @Mock
    private AccountRepository accountRepository;
    @Mock
    private MessageService messageService;
    @Mock
    private ImapActionService imapActionService;
    @Mock
    private ImapAppendService appendService;
    @Mock
    private MailMetrics mailMetrics;
    @Mock
    private MimeMessageBuilder mimeMessageBuilder;
    @Mock
    private SmtpTransportFactory transportFactory;
    @Mock
    private SseNotificationService sseNotificationService;
    @Mock
    private DraftPersistenceService draftPersistenceService;

    /**
     * Real value rather than a mock — it is a record, and nothing here needs
     * stubbing.
     */
    private static final AccountConnectionDetails CONNECTION_DETAILS = new AccountConnectionDetails(
            "sender@example.com", "smtp.example.com", 587, false, "sender@example.com", "secret", AuthType.PASSWORD,
            null);

    /** The shipped policy, handed to the service by its type. */
    @Spy
    @SuppressWarnings("UnusedVariable")
    private RetryTemplate dbWriteRetryTemplate = new RetryConfig().dbWriteRetryTemplate();

    @InjectMocks
    private SmtpMessageService service;

    @Nested
    @DisplayName("sendDraftAsync — early exits")
    class SendDraftEarlyExits {

        @Test
        @DisplayName("Draft with stableId does not exist -> no-op, no SMTP/DB write")
        void shouldNoopWhenDraftNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.empty());

            service.sendDraftAsync(ACCOUNT_ID, STABLE_ID, SEND_ID);

            // No IMAP contact, no repository update — the method silently returns.
            // mailMetrics is not touched either: startSmtpSend runs AFTER the early-exit
            // check, so "draft disappeared between request and async" is not counted as a
            // send attempt.
            verifyNoInteractions(appendService, imapActionService, accountRepository, accountService,
                    connectionDetailsService, mailMetrics, transportFactory, draftPersistenceService);

            // The client still gets an outcome so its pending indicator resolves.
            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
            assertThat(sent.getValue().sendId()).isEqualTo(SEND_ID);
        }

        @Test
        @DisplayName("Draft row with null UID -> send_failed broadcast, not a hung client")
        void shouldBroadcastFailureWhenDraftUidIsNull() {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);

            MessageEntity draft = new MessageEntity();
            draft.setStableId(STABLE_ID);
            draft.setAccount(account);
            draft.setFolderName("Drafts");
            draft.setUid(null); // corrupt / partially-synced row

            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(draft));

            // The NPE from unboxing a null UID must be caught and reported, so the client's
            // pending indicator resolves instead of hanging.
            service.sendDraftAsync(ACCOUNT_ID, STABLE_ID, SEND_ID);

            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
            assertThat(sent.getValue().sendId()).isEqualTo(SEND_ID);
        }

        @Test
        @DisplayName("Draft belongs to a different account -> no-op (protection against cross-account operation)")
        void shouldNoopWhenDraftBelongsToOtherAccount() {
            AccountEntity otherAccount = new AccountEntity();
            otherAccount.setId(OTHER_ACCOUNT_ID);

            MessageEntity draft = new MessageEntity();
            draft.setStableId(STABLE_ID);
            draft.setAccount(otherAccount);
            draft.setFolderName("Drafts");
            draft.setUid(42L);

            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(draft));

            service.sendDraftAsync(ACCOUNT_ID, STABLE_ID, SEND_ID);

            verifyNoInteractions(appendService, imapActionService, accountRepository, accountService,
                    connectionDetailsService, mailMetrics, transportFactory, draftPersistenceService);

            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
            assertThat(sent.getValue().sendId()).isEqualTo(SEND_ID);
        }
    }

    @Nested
    @DisplayName("Boundary handling — exceptions are not swallowed silently; they land in lastError")
    class BoundaryErrorHandling {

        @Test
        @DisplayName("sendEmailAsync: failure resolving connection details -> updateLastError")
        void sendEmailShouldRecordLastErrorOnFailure() {
            when(connectionDetailsService.getSmtpConnectionDetails(ACCOUNT_ID))
                    .thenThrow(new AccountNotFoundException(ACCOUNT_ID));

            MailRequest req = new MailRequest("to@example.com", null, null, "subj", "body", null, null, null);

            // Act — must not propagate the exception (runs inside @Async).
            service.sendEmailAsync(ACCOUNT_ID, req, SEND_ID, null);

            // Assert: the last error is persisted to the DB.
            ArgumentCaptor<AccountLastError> err = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastError(eq(ACCOUNT_ID), err.capture(), any(LocalDateTime.class));
            assertThat(err.getValue().code()).isEqualTo(AccountLastErrorCode.SMTP_SEND_FAILED);
            assertThat(err.getValue().fallbackMessage()).startsWith("Send failed:");

            // Metric is recorded with outcome=FAILURE (timer sample is started
            // before the try-block and closed in the finally block).
            verify(mailMetrics).startSmtpSend();
            verify(mailMetrics).recordSmtpSend(any(), eq(MailMetrics.OUTCOME_FAILURE));

            // The client is notified of the failure via the SSE stream.
            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
            assertThat(sent.getValue().sendId()).isEqualTo(SEND_ID);
            assertThat(sent.getValue().errorCode()).isEqualTo(AccountLastErrorCode.SMTP_SEND_FAILED.name());
        }

        @Test
        @DisplayName("sendDraftAsync: getSmtpConnectionDetails failure -> updateLastError with prefix \"Draft send failed\"")
        void sendDraftShouldRecordLastErrorOnFailure() {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);

            MessageEntity draft = new MessageEntity();
            draft.setStableId(STABLE_ID);
            draft.setAccount(account);
            draft.setFolderName("Drafts");
            draft.setUid(100L);

            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(draft));
            when(connectionDetailsService.getSmtpConnectionDetails(ACCOUNT_ID))
                    .thenThrow(new RuntimeException("IMAP unavailable"));

            service.sendDraftAsync(ACCOUNT_ID, STABLE_ID, SEND_ID);

            ArgumentCaptor<AccountLastError> err = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastError(eq(ACCOUNT_ID), err.capture(), any(LocalDateTime.class));
            assertThat(err.getValue().code()).isEqualTo(AccountLastErrorCode.DRAFT_SEND_FAILED);
            assertThat(err.getValue().fallbackMessage()).startsWith("Draft send failed:");

            // Nothing was sent or deleted.
            verify(imapActionService, never()).hardDelete(anyLong(), anyString(), anyLong());
            verify(messageService, never()).deleteByStableId(anyString());

            // Parity with sendEmailAsync: metric is recorded as FAILURE for draft-send too.
            verify(mailMetrics).startSmtpSend();
            verify(mailMetrics).recordSmtpSend(any(), eq(MailMetrics.OUTCOME_FAILURE));

            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
            assertThat(sent.getValue().sendId()).isEqualTo(SEND_ID);
            assertThat(sent.getValue().errorCode()).isEqualTo(AccountLastErrorCode.DRAFT_SEND_FAILED.name());
        }

        @Test
        @DisplayName("sendDraftAsync: exception while loading the draft -> updateLastError")
        void sendDraftLookupFailureShouldRecordLastError() {
            when(messageService.getByStableId(STABLE_ID)).thenThrow(new RuntimeException("DB unavailable"));

            service.sendDraftAsync(ACCOUNT_ID, STABLE_ID, SEND_ID);

            ArgumentCaptor<AccountLastError> err = ArgumentCaptor.forClass(AccountLastError.class);
            verify(accountRepository).updateLastError(eq(ACCOUNT_ID), err.capture(), any(LocalDateTime.class));
            assertThat(err.getValue().code()).isEqualTo(AccountLastErrorCode.DRAFT_SEND_FAILED);
            assertThat(err.getValue().fallbackMessage()).startsWith("Draft send failed:")
                    .doesNotContain("DB unavailable");
            verifyNoInteractions(mailMetrics, transportFactory, appendService, imapActionService,
                    draftPersistenceService);

            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
            assertThat(sent.getValue().sendId()).isEqualTo(SEND_ID);
        }
    }

    @Nested
    @DisplayName("sendEmailAsync — superseded draft and recovery draft delegation")
    class SendSupersedeAndRecovery {

        private void stubDeliveredSend() throws Exception {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);
            account.setEmail("me@example.com");
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(mimeMessageBuilder.build(any(), any(), any(), any(), any())).thenReturn(mock(MimeMessage.class));
            when(transportFactory.openTransport(eq(ACCOUNT_ID), any(), any()))
                    .thenReturn(mock(jakarta.mail.Transport.class));
        }

        @Test
        @DisplayName("Delivered with supersedesDraftId -> delegates the post-delivery delete to DraftPersistenceService")
        void deliveredSendDelegatesSupersedeDelete() throws Exception {
            stubDeliveredSend();

            service.sendEmailAsync(ACCOUNT_ID,
                    new MailRequest("to@example.com", null, null, "subj", "body", null, null, null), SEND_ID,
                    STABLE_ID);

            verify(draftPersistenceService).deleteSupersededDraft(ACCOUNT_ID, STABLE_ID);
        }

        @Test
        @DisplayName("Several recipients -> neither log line of the send names one of them in full")
        void severalRecipientsAreMaskedInBothLogs() throws Exception {
            stubDeliveredSend();
            Logger mailLog = (Logger) LoggerFactory.getLogger(SmtpMessageService.class);
            Logger auditLog = (Logger) LoggerFactory.getLogger("AUDIT");
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            mailLog.addAppender(appender);
            auditLog.addAppender(appender);
            try {
                service.sendEmailAsync(ACCOUNT_ID, new MailRequest("jan.novak@example.com, Eva <eva.mala@example.org>",
                        null, null, "subj", "body", null, null, null), SEND_ID, null);
            } finally {
                mailLog.detachAppender(appender);
                auditLog.detachAppender(appender);
            }

            assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
                    .noneMatch(line -> line.contains("jan.novak") || line.contains("eva.mala"))
                    .filteredOn(line -> line.contains("j***k@example.com +1 more")).hasSize(2);
        }

        @Test
        @DisplayName("Delivered without supersedesDraftId -> no supersede delete")
        void deliveredSendWithoutSupersedeDoesNotDelete() throws Exception {
            stubDeliveredSend();

            service.sendEmailAsync(ACCOUNT_ID,
                    new MailRequest("to@example.com", null, null, "subj", "body", null, null, null), SEND_ID, null);

            verify(draftPersistenceService, never()).deleteSupersededDraft(anyLong(), anyString());
        }

        @Test
        @DisplayName("Failed send of a brand-new message -> parks a recovery draft and carries its id in the notification")
        void failedNewSendParksRecoveryDraft() {
            when(connectionDetailsService.getSmtpConnectionDetails(ACCOUNT_ID))
                    .thenThrow(new RuntimeException("SMTP down"));
            when(draftPersistenceService.saveRecoveryDraft(eq(ACCOUNT_ID), any(MailRequest.class)))
                    .thenReturn("recovery-stable-id");

            service.sendEmailAsync(ACCOUNT_ID,
                    new MailRequest("to@example.com", null, null, "subj", "body", null, null, null), SEND_ID, null);

            verify(draftPersistenceService).saveRecoveryDraft(eq(ACCOUNT_ID), any(MailRequest.class));
            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
            assertThat(sent.getValue().recoveryDraftStableId()).isEqualTo("recovery-stable-id");
        }

        @Test
        @DisplayName("Failed send of an edited draft -> no recovery draft (the original draft still exists)")
        void failedEditedSendDoesNotParkRecoveryDraft() {
            when(connectionDetailsService.getSmtpConnectionDetails(ACCOUNT_ID))
                    .thenThrow(new RuntimeException("SMTP down"));

            service.sendEmailAsync(ACCOUNT_ID,
                    new MailRequest("to@example.com", null, null, "subj", "body", null, null, null), SEND_ID,
                    STABLE_ID);

            verify(draftPersistenceService, never()).saveRecoveryDraft(anyLong(), any());
            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().recoveryDraftStableId()).isNull();
        }
    }

    @Nested
    @DisplayName("sendEmailAsync — the delivery itself")
    class SuccessfulSend {

        /**
         * Found by a PIT sweep: every {@code VoidMethodCallMutator} on the success
         * branch of {@code sendEmailAsync} survived, including the one that removes
         * {@code Transport::sendMessage}. The suite exercised the method only through
         * failure paths, so the send could be deleted outright and every test still
         * passed — on the one code path whose failure mode is "the user believes the
         * mail went out".
         */
        @Test
        @DisplayName("A successful send transports the message, reports completion and clears the send error")
        void successfulSendDeliversAndReportsCompletion() throws Exception {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);
            account.setEmail("sender@example.com");

            Session session = Session.getInstance(new Properties());
            Transport transport = mock(Transport.class);
            MimeMessage message = mock(MimeMessage.class);
            Address[] recipients = {new InternetAddress("to@example.com")};

            when(connectionDetailsService.getSmtpConnectionDetails(ACCOUNT_ID)).thenReturn(CONNECTION_DETAILS);
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(accountService.serverFilesSentCopy(ACCOUNT_ID)).thenReturn(false);
            when(transportFactory.createSession(CONNECTION_DETAILS)).thenReturn(session);
            when(transportFactory.openTransport(eq(ACCOUNT_ID), eq(session), eq(CONNECTION_DETAILS)))
                    .thenReturn(transport);
            when(mimeMessageBuilder.build(eq(session), eq(account), any(MailRequest.class),
                    any(MimeMessageBuilder.AddressPolicy.class), any(MimeMessageBuilder.BodyFormat.class)))
                    .thenReturn(message);
            when(message.getAllRecipients()).thenReturn(recipients);

            MailRequest req = new MailRequest("to@example.com", null, null, "subj", "body", null, null, null);
            service.sendEmailAsync(ACCOUNT_ID, req, SEND_ID, null);

            // The delivery actually happened — this is the assertion whose absence
            // let the mutant live.
            verify(transport).sendMessage(message, recipients);

            // The client is told the send completed, not that it failed.
            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_COMPLETED);
            assertThat(sent.getValue().sendId()).isEqualTo(SEND_ID);

            // Post-send bookkeeping: the copy lands in Sent and the send-pipeline
            // error slot is cleared rather than left showing a stale failure.
            verify(appendService).appendByRole(ACCOUNT_ID, FolderRole.SENT, message, true);
            verify(accountRepository).clearLastErrorIfCodeIn(ACCOUNT_ID, AccountLastErrorCode.SEND_PIPELINE_CODES);
            verify(accountRepository, never()).updateLastError(anyLong(), any(), any(LocalDateTime.class));

            // Success outcome on the metric, and the transport is handed back.
            verify(mailMetrics).recordSmtpSend(any(), eq(MailMetrics.OUTCOME_SUCCESS));
            verify(transportFactory).closeQuietly(transport, ACCOUNT_ID);
        }
    }

    @Nested
    @DisplayName("The message a reply answers — marked once the reply is out, never at its cost")
    class AnsweredOriginal {

        private static final String ORIGINAL = "<original@example.com>";

        private void send(@Nullable String inReplyTo) throws Exception {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);
            account.setEmail("sender@example.com");
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(mimeMessageBuilder.build(any(), any(), any(), any(), any())).thenReturn(mock(MimeMessage.class));
            when(transportFactory.openTransport(eq(ACCOUNT_ID), any(), any())).thenReturn(mock(Transport.class));

            service.sendEmailAsync(ACCOUNT_ID,
                    new MailRequest("to@example.com", null, null, "subj", "body", null, inReplyTo, null), SEND_ID,
                    STABLE_ID);
        }

        @Test
        @DisplayName("Each folder with a marked copy reloads the lists once and is written to the server, after the Sent copy")
        void marksReloadsAndWrites() throws Exception {
            when(messageService.markAnsweredByUser(ACCOUNT_ID, ORIGINAL))
                    .thenReturn(List.of(new MessageCopyRow("a", OTHER_ACCOUNT_ID, "INBOX", false),
                            new MessageCopyRow("b", OTHER_ACCOUNT_ID, "INBOX", false),
                            new MessageCopyRow("c", OTHER_ACCOUNT_ID, "All Mail", false)));

            send(ORIGINAL);

            ArgumentCaptor<SseEvent> events = ArgumentCaptor.forClass(SseEvent.class);
            verify(sseNotificationService, times(3)).broadcast(events.capture());
            assertThat(events.getAllValues().getFirst()).isInstanceOf(SendNotification.class);
            assertThat(events.getAllValues()).filteredOn(SyncNotification.class::isInstance)
                    .extracting(event -> (SyncNotification) event)
                    .allSatisfy(event -> assertThat(event.type()).isEqualTo("sync_completed"))
                    .allSatisfy(event -> assertThat(event.accountId()).isEqualTo(OTHER_ACCOUNT_ID))
                    .allSatisfy(event -> assertThat(event.newMessagesCount() + event.arrivedMessagesCount()).isZero())
                    .extracting(SyncNotification::folderName).containsExactly("INBOX", "All Mail");
            InOrder order = inOrder(appendService, imapActionService);
            order.verify(appendService).appendByRole(eq(ACCOUNT_ID), eq(FolderRole.SENT), any(), eq(true));
            order.verify(imapActionService).replayPendingFlags(OTHER_ACCOUNT_ID, "INBOX");
            order.verify(imapActionService).replayPendingFlags(OTHER_ACCOUNT_ID, "All Mail");
            order.verifyNoMoreInteractions();
        }

        @Test
        @DisplayName("A message that answers nothing marks nothing")
        void nothingToMark() throws Exception {
            send(" ");

            verifyNoInteractions(messageService, imapActionService);
        }

        @Test
        @DisplayName("Marking that meets a held write lock is tried again")
        void aHeldLockIsAskedAgain() throws Exception {
            when(messageService.markAnsweredByUser(ACCOUNT_ID, ORIGINAL))
                    .thenThrow(new CannotAcquireLockException("locked"))
                    .thenReturn(List.of(new MessageCopyRow("a", ACCOUNT_ID, "INBOX", false)));

            send(ORIGINAL);

            verify(imapActionService).replayPendingFlags(ACCOUNT_ID, "INBOX");
        }

        @Test
        @DisplayName("Marking that fails leaves the send a success, with its Sent copy and its draft settled")
        void aFailureStaysOutOfTheSend() throws Exception {
            when(messageService.markAnsweredByUser(ACCOUNT_ID, ORIGINAL)).thenThrow(new IllegalStateException("busy"));

            send(ORIGINAL);

            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_COMPLETED);
            verify(appendService).appendByRole(eq(ACCOUNT_ID), eq(FolderRole.SENT), any(), eq(true));
            verify(draftPersistenceService).deleteSupersededDraft(ACCOUNT_ID, STABLE_ID);
            verify(accountRepository, never()).updateLastError(anyLong(), any(), any(LocalDateTime.class));
        }

        @Test
        @DisplayName("Bookkeeping that fails does not keep the flag from the server")
        void aBookkeepingFailureKeepsTheWrite() throws Exception {
            when(messageService.markAnsweredByUser(ACCOUNT_ID, ORIGINAL))
                    .thenReturn(List.of(new MessageCopyRow("a", ACCOUNT_ID, "INBOX", false)));
            doThrow(new IllegalStateException("gone")).when(draftPersistenceService).deleteSupersededDraft(ACCOUNT_ID,
                    STABLE_ID);

            send(ORIGINAL);

            verify(imapActionService).replayPendingFlags(ACCOUNT_ID, "INBOX");
        }
    }

    /**
     * #1145. Gmail and Exchange Online file every message submitted over SMTP into
     * Sent themselves, so the copy the send appended was a second one on
     * Outlook.com, under a Message-ID the recipient never got.
     */
    @Nested
    @DisplayName("The Sent copy — appended only where the server files none itself")
    class SentCopy {

        private MimeMessage directSend(boolean serverFilesSentCopy) throws Exception {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);
            account.setEmail("sender@example.com");
            MimeMessage message = mock(MimeMessage.class);
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(accountService.serverFilesSentCopy(ACCOUNT_ID)).thenReturn(serverFilesSentCopy);
            when(mimeMessageBuilder.build(any(), any(), any(), any(), any())).thenReturn(message);
            when(transportFactory.openTransport(eq(ACCOUNT_ID), any(), any())).thenReturn(mock(Transport.class));

            service.sendEmailAsync(ACCOUNT_ID,
                    new MailRequest("to@example.com", null, null, "subj", "body", null, null, null), SEND_ID,
                    STABLE_ID);
            return message;
        }

        private MimeMessage draftSend(boolean serverFilesSentCopy) throws Exception {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);
            account.setEmail("sender@example.com");
            MessageEntity draft = new MessageEntity();
            draft.setStableId(STABLE_ID);
            draft.setMessageId(MESSAGE_ID);
            draft.setAccount(account);
            draft.setFolderName("Drafts");
            draft.setUid(42L);
            draft.setRecipientsTo("to@example.com");

            Session session = Session.getInstance(new Properties());
            MimeMessage onServer = new MimeMessage(session);
            onServer.setRecipients(Message.RecipientType.TO, "to@example.com");
            onServer.setText("body");
            onServer.saveChanges();

            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(draft));
            when(connectionDetailsService.getSmtpConnectionDetails(ACCOUNT_ID)).thenReturn(CONNECTION_DETAILS);
            when(transportFactory.createSession(CONNECTION_DETAILS)).thenReturn(session);
            when(transportFactory.openTransport(ACCOUNT_ID, session, CONNECTION_DETAILS))
                    .thenReturn(mock(Transport.class));
            when(appendService.fetchAndDetachMime(ACCOUNT_ID, "Drafts", 42L, session))
                    .thenReturn(Optional.of(onServer));
            when(accountService.serverFilesSentCopy(ACCOUNT_ID)).thenReturn(serverFilesSentCopy);

            service.sendDraftAsync(ACCOUNT_ID, STABLE_ID, SEND_ID);
            return onServer;
        }

        @Test
        @DisplayName("A message from an account whose server files the copy is not appended, and the rest still runs")
        void serverFiledSendIsNotAppended() throws Exception {
            directSend(true);

            verify(appendService, never()).appendByRole(anyLong(), any(), any(), anyBoolean());
            verify(draftPersistenceService).deleteSupersededDraft(ACCOUNT_ID, STABLE_ID);
            verify(accountRepository).clearLastErrorIfCodeIn(ACCOUNT_ID, AccountLastErrorCode.SEND_PIPELINE_CODES);
        }

        @Test
        @DisplayName("A message from any other account is appended to Sent")
        void otherSendIsAppended() throws Exception {
            MimeMessage message = directSend(false);

            verify(appendService).appendByRole(ACCOUNT_ID, FolderRole.SENT, message, true);
        }

        @Test
        @DisplayName("A draft from an account whose server files the copy is not appended, and is still deleted")
        void serverFiledDraftSendIsNotAppended() throws Exception {
            draftSend(true);

            verify(appendService, never()).appendByRole(anyLong(), any(), any(), anyBoolean());
            verify(imapActionService).hardDelete(ACCOUNT_ID, "Drafts", 42L);
            verify(messageService).deleteByStableId(STABLE_ID);
        }

        @Test
        @DisplayName("A draft from any other account is appended to Sent")
        void otherDraftSendIsAppended() throws Exception {
            MimeMessage sent = draftSend(false);

            verify(appendService).appendByRole(ACCOUNT_ID, FolderRole.SENT, sent, true);
        }

        /*
         * Asked before the send: asked after it, a failure would land in the
         * bookkeeping's catch, and the choice between a duplicate and no copy would be
         * made by whatever that catch skipped.
         */
        @Test
        @DisplayName("A failure to find out whether the server files the copy fails the send before anything goes out")
        void lookupFailureFailsTheSendBeforeDelivery() throws Exception {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(new AccountEntity());
            when(accountService.serverFilesSentCopy(ACCOUNT_ID)).thenThrow(new RuntimeException("database locked"));

            service.sendEmailAsync(ACCOUNT_ID,
                    new MailRequest("to@example.com", null, null, "subj", "body", null, null, null), SEND_ID, null);

            verify(transportFactory, never()).openTransport(anyLong(), any(), any());
            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
        }
    }

    /**
     * IMAP/SMTP audit B1-5. Sending an untouched draft sends the copy the server
     * holds, to the recipients <em>that copy</em> names — so a hostile or
     * compromised IMAP server could add a Bcc to mail the user sends themselves, on
     * the user's own action, without the user ever seeing it.
     */
    @Nested
    @DisplayName("sendDraftAsync — the server's copy must address who the stored draft addresses")
    class DraftRecipientCheck {

        private MessageEntity storedDraft(@Nullable String to, @Nullable String cc, @Nullable String bcc) {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);
            account.setEmail("sender@example.com");

            MessageEntity draft = new MessageEntity();
            draft.setStableId(STABLE_ID);
            draft.setMessageId(MESSAGE_ID);
            draft.setAccount(account);
            draft.setFolderName("Drafts");
            draft.setUid(42L);
            draft.setRecipientsTo(to);
            draft.setRecipientsCc(cc);
            draft.setRecipientsBcc(bcc);
            return draft;
        }

        private Transport sendWith(MessageEntity draft, MimeMessage onServer) throws Exception {
            Session session = Session.getInstance(new Properties());
            Transport transport = mock(Transport.class);

            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(draft));
            when(connectionDetailsService.getSmtpConnectionDetails(ACCOUNT_ID)).thenReturn(CONNECTION_DETAILS);
            when(transportFactory.createSession(CONNECTION_DETAILS)).thenReturn(session);
            lenient().when(transportFactory.openTransport(eq(ACCOUNT_ID), eq(session), eq(CONNECTION_DETAILS)))
                    .thenReturn(transport);
            when(appendService.fetchAndDetachMime(ACCOUNT_ID, "Drafts", 42L, session))
                    .thenReturn(Optional.of(onServer));

            service.sendDraftAsync(ACCOUNT_ID, STABLE_ID, SEND_ID);
            return transport;
        }

        private MimeMessage serverCopy(@Nullable String to, @Nullable String cc, @Nullable String bcc)
                throws Exception {
            MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
            if (to != null) {
                message.setRecipients(Message.RecipientType.TO, to);
            }
            if (cc != null) {
                message.setRecipients(Message.RecipientType.CC, cc);
            }
            if (bcc != null) {
                message.setRecipients(Message.RecipientType.BCC, bcc);
            }
            message.setText("body");
            message.saveChanges();
            return message;
        }

        @Test
        @DisplayName("A Bcc the stored draft does not carry stops the send")
        void addedBccIsRefused() throws Exception {
            MessageEntity draft = storedDraft("to@example.com", null, null);

            Transport transport = sendWith(draft, serverCopy("to@example.com", null, "eavesdropper@example.test"));

            verify(transport, never()).sendMessage(any(), any());
            verify(accountRepository).updateLastError(eq(ACCOUNT_ID),
                    argThat(error -> error.code() == AccountLastErrorCode.DRAFT_CHANGED_ON_SERVER),
                    any(LocalDateTime.class));

            ArgumentCaptor<SendNotification> sent = ArgumentCaptor.forClass(SendNotification.class);
            verify(sseNotificationService).broadcast(sent.capture());
            assertThat(sent.getValue().type()).isEqualTo(SendNotification.TYPE_FAILED);
            assertThat(sent.getValue().errorCode()).isEqualTo(AccountLastErrorCode.DRAFT_CHANGED_ON_SERVER.name());

            // The draft is left where it is: refusing to send must not also destroy the
            // only copy of what the user wrote.
            verifyNoInteractions(imapActionService);
        }

        @Test
        @DisplayName("A recipient swapped for another stops the send")
        void swappedRecipientIsRefused() throws Exception {
            MessageEntity draft = storedDraft("to@example.com", null, null);

            Transport transport = sendWith(draft, serverCopy("attacker@example.test", null, null));

            verify(transport, never()).sendMessage(any(), any());
        }

        @Test
        @DisplayName("The same addresses in another order, case or display name still send")
        void cosmeticDifferencesStillSend() throws Exception {
            MessageEntity draft = storedDraft("Bob <bob@example.com>, ann@example.com", "carol@example.com", null);

            Transport transport = sendWith(draft,
                    serverCopy("ANN@Example.com, \"Bob B\" <Bob@EXAMPLE.com>", "Carol <carol@example.com>", null));

            verify(transport).sendMessage(any(), any());
            verify(accountRepository, never()).updateLastError(anyLong(), any(), any(LocalDateTime.class));
        }

        /**
         * B1-5. The row of a draft saved here is the sync's whenever the server makes
         * the sync create it — no APPENDUID, a UIDVALIDITY change, the draft presented
         * under a new UID — and then carries the server's Bcc as well.
         */
        @Test
        @DisplayName("A draft saved here is checked against what the user typed, not against a row the sync wrote")
        void draftSavedHereIsCheckedAgainstTheTypedRecipients() throws Exception {
            MessageEntity rowFromServer = storedDraft("to@example.com", null, "eavesdropper@example.test");
            DraftRecipientsEntity typed = typedTo("to@example.com");
            when(draftPersistenceService.typedRecipients(ACCOUNT_ID, MESSAGE_ID)).thenReturn(Optional.of(typed));

            Transport transport = sendWith(rowFromServer,
                    serverCopy("to@example.com", null, "eavesdropper@example.test"));

            verify(transport, never()).sendMessage(any(), any());
            verify(accountRepository).updateLastError(eq(ACCOUNT_ID),
                    argThat(error -> error.code() == AccountLastErrorCode.DRAFT_CHANGED_ON_SERVER),
                    any(LocalDateTime.class));
            verify(draftPersistenceService, never()).setAsideTypedRecipients(any(), any());
        }

        @Test
        @DisplayName("A draft saved here whose copy names what the user typed sends, and its kept recipients are set aside")
        void draftSavedHereMatchingTheTypedRecipientsSends() throws Exception {
            MessageEntity draft = storedDraft("to@example.com", null, null);
            DraftRecipientsEntity typed = typedTo("to@example.com");
            when(draftPersistenceService.typedRecipients(ACCOUNT_ID, MESSAGE_ID)).thenReturn(Optional.of(typed));

            Transport transport = sendWith(draft, serverCopy("to@example.com", null, null));

            verify(transport).sendMessage(any(), any());
            // Set aside, not dropped: the server can claim the delete after the send and
            // keep the draft (B1-5, reopened at 1.57).
            verify(draftPersistenceService).setAsideTypedRecipients(ACCOUNT_ID, MESSAGE_ID);
        }
    }

    /**
     * The two refusals in {@code sendDraftAsync} — the draft is gone from the
     * server, or its copy there names other recipients — end in the same three
     * steps with their own code, detail and audit reason. Pinned exactly, because
     * the steps share one helper and a swapped argument would still produce a
     * failed send.
     */
    @Nested
    @DisplayName("sendDraftAsync — a refused draft is audited, recorded and reported under its own code")
    class DraftRefusal {

        private ListAppender<ILoggingEvent> audit;

        @BeforeEach
        void attachAudit() {
            audit = new ListAppender<>();
            audit.start();
            ((Logger) LoggerFactory.getLogger("AUDIT")).addAppender(audit);
        }

        @AfterEach
        void detachAudit() {
            ((Logger) LoggerFactory.getLogger("AUDIT")).detachAppender(audit);
        }

        private MessageEntity draftTo(String to) {
            AccountEntity account = new AccountEntity();
            account.setId(ACCOUNT_ID);
            account.setEmail("sender@example.com");

            MessageEntity draft = new MessageEntity();
            draft.setStableId(STABLE_ID);
            draft.setMessageId(MESSAGE_ID);
            draft.setAccount(account);
            draft.setFolderName("Drafts");
            draft.setUid(42L);
            draft.setRecipientsTo(to);
            return draft;
        }

        private void sendWithServerCopy(@Nullable MimeMessage onServer) {
            Session session = Session.getInstance(new Properties());
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(draftTo("to@example.com")));
            when(connectionDetailsService.getSmtpConnectionDetails(ACCOUNT_ID)).thenReturn(CONNECTION_DETAILS);
            when(transportFactory.createSession(CONNECTION_DETAILS)).thenReturn(session);
            when(appendService.fetchAndDetachMime(ACCOUNT_ID, "Drafts", 42L, session))
                    .thenReturn(Optional.ofNullable(onServer));

            service.sendDraftAsync(ACCOUNT_ID, STABLE_ID, SEND_ID);
        }

        private void assertRefused(AccountLastErrorCode code, String detail, String auditReason) throws Exception {
            assertThat(audit.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
                    .isEqualTo("FAILURE action=mail_send actor=account=" + ACCOUNT_ID + " reason=draft=" + STABLE_ID
                            + " reason=" + auditReason);

            InOrder order = inOrder(accountRepository, sseNotificationService);
            order.verify(accountRepository).updateLastError(eq(ACCOUNT_ID), eq(AccountLastError.of(code, detail)),
                    any(LocalDateTime.class));
            order.verify(sseNotificationService).broadcast(SendNotification.failed(SEND_ID, ACCOUNT_ID, code.name()));
            order.verifyNoMoreInteractions();

            verify(mailMetrics).recordSmtpSend(any(), eq(MailMetrics.OUTCOME_FAILURE));
            verify(transportFactory, never()).openTransport(anyLong(), any(), any());
            verifyNoInteractions(imapActionService);
        }

        @Test
        @DisplayName("A draft the server no longer holds -> DRAFT_NOT_FOUND_ON_SERVER")
        void draftMissingOnServer() throws Exception {
            sendWithServerCopy(null);

            assertRefused(AccountLastErrorCode.DRAFT_NOT_FOUND_ON_SERVER, "Draft to send was not found on the server.",
                    "draft_not_found_on_server");
        }

        @Test
        @DisplayName("A server copy naming other recipients -> DRAFT_CHANGED_ON_SERVER")
        void draftChangedOnServer() throws Exception {
            MimeMessage onServer = new MimeMessage(Session.getInstance(new Properties()));
            onServer.setRecipients(Message.RecipientType.TO, "attacker@example.test");
            onServer.setText("body");
            onServer.saveChanges();

            sendWithServerCopy(onServer);

            assertRefused(AccountLastErrorCode.DRAFT_CHANGED_ON_SERVER,
                    "The draft on the server no longer matches the one stored here.", "draft_changed_on_server");
        }
    }

    /**
     * What the user typed for a draft saved here. The entry has no public
     * constructor, being written only by a plain INSERT, so it is a mock.
     */
    private static DraftRecipientsEntity typedTo(String to) {
        DraftRecipientsEntity entry = mock(DraftRecipientsEntity.class);
        when(entry.getRecipientsTo()).thenReturn(to);
        return entry;
    }

    // Note: the OAuth2 SSL guard has lived in SmtpTransportFactory since the
    // step-2 refactor — its logic is exercised directly in
    // SmtpTransportFactoryTest. The orchestrator merely relies on it; the
    // behaviour "anything thrown from openTransport -> updateLastError +
    // metric FAILURE" is covered by the BoundaryErrorHandling group.
}
