package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.retry.support.RetryTemplate;
import org.voxrox.mailbackend.core.config.RetryConfig;
import org.voxrox.mailbackend.core.dto.PagedResponse;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.exception.ValidationException;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.*;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.mapper.MessageMapper;
import org.voxrox.mailbackend.feature.mail.repository.MessageProtectionRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageReplyToRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;

/**
 * Unit tests for {@link MailFacade}.
 *
 * Every public method of the facade is covered in a separate @Nested block. All
 * dependencies are mocked — we test only the coordination logic.
 */
@ExtendWith(MockitoExtension.class)
class MailFacadeTest {

    @Mock
    private MessageRepository messageRepository;
    @Mock
    private MessageMapper mapper;
    @Mock
    private MailSyncService mailSyncService;
    @Mock
    private MailContentService mailContentService;
    @Mock
    private ImapActionService imapActionService;
    @Mock
    private ImapFolderService imapFolderService;
    @Mock
    private AttachmentService attachmentService;
    @Mock
    private AccountService accountService;
    @Mock
    private MessageService messageService;
    @Mock
    private MailDraftService mailDraftService;
    @Mock
    private FolderCountCache folderCountCache;
    @Mock
    private RemoteImageAllowlistService remoteImageAllowlistService;
    @Mock
    private ConversationViewService conversationViewService;
    @Mock
    private MessageProtectionRepository protectionRepository;

    @Mock
    private MessageReplyToRepository replyToRepository;
    @Mock
    private PendingServerMoveRepository pendingMoves;

    /*
     * Real (not mocked) so the wrapped write actually runs: withDbWriteRetry
     * delegates to this template, which executes the callback once on success. Uses
     * the production retry policy so only TransientDataAccessException would be
     * retried — non-transient throws from the wrapped write still propagate on the
     * first attempt, keeping the verify(...)-once assertions valid.
     */
    @SuppressWarnings("UnusedVariable") // injected, never read directly; see above
    @Spy
    private RetryTemplate dbWriteRetryTemplate = new RetryConfig().dbWriteRetryTemplate();

    /*
     * Real, so that a move out of a folder being emptied is refused as it is in the
     * app.
     */
    @Spy
    private FolderEmptyingGuard emptyingGuard = new FolderEmptyingGuard();

    @InjectMocks
    private MailFacade mailFacade;

    private static final String STABLE_ID = "abc123stable";
    private static final Long ACCOUNT_ID = 1L;
    private static final Long MESSAGE_ID = 10L;
    private static final Long UID = 42L;
    private static final String FOLDER_INBOX = "INBOX";
    private static final String FOLDER_TRASH = "[Gmail]/Trash";
    private static final String FOLDER_JUNK = "[Gmail]/Spam";
    private static final String FOLDER_DRAFTS = "[Gmail]/Drafts";

    private AccountEntity account;
    private MessageEntity entity;

    @BeforeEach
    void setUp() {
        account = new AccountEntity();
        account.setId(ACCOUNT_ID);
        account.setEmail("user@example.com");

        entity = new MessageEntity();
        entity.setId(MESSAGE_ID);
        entity.setStableId(STABLE_ID);
        entity.setAccount(account);
        entity.setFolderName(FOLDER_INBOX);
        entity.setUid(UID);
        entity.setUidValidity(1L);
        entity.setSubject("Test subject");
        entity.setSender("Alice <alice@example.com>");
        entity.setReceivedAt(LocalDateTime.of(2026, 1, 15, 10, 0));
        entity.setContent("Cached content");

        // The shipped listing depth; lenient because most tests never list a folder.
        lenient().when(mailSyncService.listingDepth()).thenReturn(10_000);
    }

    @Nested
    @DisplayName("prepareReply")
    class PrepareReply {

        @Test
        @DisplayName("Returns a reply draft when the message exists")
        void shouldReturnReplyDraftWhenMessageExists() {
            // Setup: message found, content fetched from IMAP
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchQuotableContent(MESSAGE_ID))
                    .thenReturn(new MailContentService.ShownContent("<p>Hello</p>", false, false));
            MailRequest expectedDraft = dummyMailRequest("Re: Test subject");
            when(mailDraftService.createReplyDraft(entity, null, "<p>Hello</p>", false, false))
                    .thenReturn(expectedDraft);

            MailRequest result = mailFacade.prepareReply(STABLE_ID, false);

            assertThat(result).isSameAs(expectedDraft);
            verify(mailDraftService).createReplyDraft(entity, null, "<p>Hello</p>", false, false);
        }

        @Test
        @DisplayName("Hands the stored Reply-To of the message to createReplyDraft")
        void shouldPassTheStoredReplyTo() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchQuotableContent(MESSAGE_ID))
                    .thenReturn(new MailContentService.ShownContent("content", false, false));
            when(replyToRepository.addressesOf(MESSAGE_ID)).thenReturn("desk@example.com");
            MailRequest expectedDraft = dummyMailRequest("Re: Test subject");
            when(mailDraftService.createReplyDraft(entity, "desk@example.com", "content", false, false))
                    .thenReturn(expectedDraft);

            assertThat(mailFacade.prepareReply(STABLE_ID, false)).isSameAs(expectedDraft);
        }

        @Test
        @DisplayName("A reply and a forward of a body with a part missing are told so")
        void shouldPassThatAPartIsMissing() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchQuotableContent(MESSAGE_ID))
                    .thenReturn(new MailContentService.ShownContent("part", false, true));
            MailRequest reply = dummyMailRequest("Re: Test subject");
            MailRequest forward = dummyMailRequest("Fwd: Test subject");
            when(mailDraftService.createReplyDraft(entity, null, "part", true, false)).thenReturn(reply);
            when(mailDraftService.createForwardDraft(entity, "part", true)).thenReturn(forward);

            assertThat(mailFacade.prepareReply(STABLE_ID, false)).isSameAs(reply);
            assertThat(mailFacade.prepareForward(STABLE_ID)).isSameAs(forward);
        }

        @Test
        @DisplayName("replyAll=true is forwarded into createReplyDraft")
        void shouldPassReplyAllFlag() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchQuotableContent(MESSAGE_ID))
                    .thenReturn(new MailContentService.ShownContent("content", false, false));
            MailRequest expectedDraft = dummyMailRequest("Re: Test subject");
            when(mailDraftService.createReplyDraft(entity, null, "content", false, true)).thenReturn(expectedDraft);

            mailFacade.prepareReply(STABLE_ID, true);

            verify(mailDraftService).createReplyDraft(entity, null, "content", false, true);
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the message does not exist")
        void shouldThrowWhenMessageNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> mailFacade.prepareReply(STABLE_ID, false))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("On content-fetch failure, falls back to cached content")
        void shouldFallbackToCachedContentOnMailOperationException() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchQuotableContent(MESSAGE_ID))
                    .thenThrow(new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "IMAP down"));
            MailRequest expectedDraft = dummyMailRequest("Re: Test subject");
            when(mailDraftService.createReplyDraft(entity, null, "Cached content", false, false))
                    .thenReturn(expectedDraft);

            MailRequest result = mailFacade.prepareReply(STABLE_ID, false);

            assertThat(result).isSameAs(expectedDraft);
            // Uses cached content from the entity.
            verify(mailDraftService).createReplyDraft(entity, null, "Cached content", false, false);
        }

        @Test
        @DisplayName("On content-fetch failure with null cache, uses an empty string")
        void shouldFallbackToEmptyStringWhenCachedContentIsNull() {
            entity.setContent(null);
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchQuotableContent(MESSAGE_ID))
                    .thenThrow(new ResourceNotFoundException("Content not found", "error.message.notFound"));
            MailRequest expectedDraft = dummyMailRequest("Re: Test subject");
            when(mailDraftService.createReplyDraft(entity, null, "", false, false)).thenReturn(expectedDraft);

            MailRequest result = mailFacade.prepareReply(STABLE_ID, false);

            assertThat(result).isSameAs(expectedDraft);
            verify(mailDraftService).createReplyDraft(entity, null, "", false, false);
        }
    }

    @Nested
    @DisplayName("prepareForward")
    class PrepareForward {

        @Test
        @DisplayName("Returns a forward draft when the message exists")
        void shouldReturnForwardDraftWhenMessageExists() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchQuotableContent(MESSAGE_ID))
                    .thenReturn(new MailContentService.ShownContent("<p>Original</p>", false, false));
            MailRequest expectedDraft = dummyMailRequest("Fwd: Test subject");
            when(mailDraftService.createForwardDraft(entity, "<p>Original</p>", false)).thenReturn(expectedDraft);

            MailRequest result = mailFacade.prepareForward(STABLE_ID);

            assertThat(result).isSameAs(expectedDraft);
            verify(mailDraftService).createForwardDraft(entity, "<p>Original</p>", false);
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the message does not exist")
        void shouldThrowWhenMessageNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> mailFacade.prepareForward(STABLE_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("On IMAP failure, falls back to cached content")
        void shouldFallbackToCachedContentOnError() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchQuotableContent(MESSAGE_ID))
                    .thenThrow(new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "timeout"));
            MailRequest expectedDraft = dummyMailRequest("Fwd: Test subject");
            when(mailDraftService.createForwardDraft(entity, "Cached content", false)).thenReturn(expectedDraft);

            MailRequest result = mailFacade.prepareForward(STABLE_ID);

            assertThat(result).isSameAs(expectedDraft);
        }
    }

    @Nested
    @DisplayName("getFolders")
    class GetFolders {

        @Test
        @DisplayName("Returns imapFolderService's folders in display order")
        void shouldReturnFoldersInDisplayOrder() {
            FolderResponse inbox = new FolderResponse("Inbox", "INBOX", 5, FolderRole.INBOX);
            FolderResponse sent = new FolderResponse("Sent", "Sent", 0, FolderRole.SENT);
            FolderResponse projects = new FolderResponse("Projects", "Projects", 0, FolderRole.USER);
            when(imapFolderService.getFolders(ACCOUNT_ID)).thenReturn(List.of(projects, sent, inbox));

            List<FolderResponse> result = mailFacade.getFolders(ACCOUNT_ID);

            assertThat(result).containsExactly(inbox, sent, projects);
            verify(imapFolderService).getFolders(ACCOUNT_ID);
        }
    }

    @Nested
    @DisplayName("getEmails")
    class GetEmails {

        @Test
        @DisplayName("Cache miss -> lazy-fetches/reads server count, returns page with server total")
        void cacheMissFallsThroughToImapAndReturnsServerCount() {
            Page<MailSummaryResponse> localPage = new PageImpl<>(List.of());
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class))).thenReturn(localPage);
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(OptionalLong.empty());
            when(mailSyncService.fetchServerCountAndEnsurePageLocally(account, FOLDER_INBOX, 0, 20))
                    .thenReturn(OptionalLong.of(1790L));

            Page<MailSummaryResponse> result = mailFacade.getEmails(ACCOUNT_ID, FOLDER_INBOX, 0, 20);

            assertThat(result.getContent()).isEmpty();
            assertThat(result.getTotalElements()).isEqualTo(1790L);
            verify(accountService).getAccountOrThrow(ACCOUNT_ID);
            verify(mailSyncService).syncAndBackfillAsync(account, FOLDER_INBOX, 0);
            verify(mailSyncService).fetchServerCountAndEnsurePageLocally(account, FOLDER_INBOX, 0, 20);
            verify(messageRepository).findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class));
        }

        @Test
        @DisplayName("Cache hit + page fits locally -> skips IMAP roundtrip, returns cached server count")
        void cacheHitWithLocalCoverageSkipsImap() {
            Page<MailSummaryResponse> localPage = new PageImpl<>(List.of());
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class))).thenReturn(localPage);
            // localCount=50 covers page 0 of size 20 (needed=20 <= 50), so the cache
            // short-circuit fires.
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(50L);
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(OptionalLong.of(1790L));

            Page<MailSummaryResponse> result = mailFacade.getEmails(ACCOUNT_ID, FOLDER_INBOX, 0, 20);

            assertThat(result.getTotalElements()).isEqualTo(1790L);
            verify(mailSyncService, never()).fetchServerCountAndEnsurePageLocally(any(), any(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("Server count unavailable (IMAP down) -> falls back to local count, still returns local page")
        void fallsBackToLocalCountOnImapError() {
            Page<MailSummaryResponse> localPage = new PageImpl<>(List.of());
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class))).thenReturn(localPage);
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(OptionalLong.empty());
            when(mailSyncService.fetchServerCountAndEnsurePageLocally(account, FOLDER_INBOX, 0, 20))
                    .thenThrow(new RuntimeException("IMAP unreachable"));
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(42L);

            Page<MailSummaryResponse> result = mailFacade.getEmails(ACCOUNT_ID, FOLDER_INBOX, 0, 20);

            assertThat(result.getTotalElements()).isEqualTo(42L);
        }

        private long totalWith(long serverCount, long localCount, long waiting) {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(localCount);
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(OptionalLong.of(serverCount));
            when(pendingMoves.countWaiting(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(waiting);
            return mailFacade.getEmails(ACCOUNT_ID, FOLDER_INBOX, 0, 20).getTotalElements();
        }

        @Test
        @DisplayName("A message the server still holds after the user moved it away is not counted")
        void messagesWaitingForTheirMoveAreNotCounted() {
            assertThat(totalWith(1790L, 300L, 2L)).isEqualTo(1788L);
        }

        @Test
        @DisplayName("A move the count already reflects is not taken off it twice")
        void moveTheCountAlreadyReflectsIsNotTakenOffTwice() {
            assertThat(totalWith(40L, 40L, 1L)).isEqualTo(40L);
        }

        @Test
        @DisplayName("Without the server's count the local one is used as it is, with moves waiting too")
        void localCountIsUsedAsItIsWithMovesWaiting() {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(42L);
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(OptionalLong.empty());
            when(mailSyncService.fetchServerCountAndEnsurePageLocally(account, FOLDER_INBOX, 0, 20))
                    .thenReturn(OptionalLong.empty());

            assertThat(mailFacade.getEmails(ACCOUNT_ID, FOLDER_INBOX, 0, 20).getTotalElements()).isEqualTo(42L);
        }

        /** The server carries the move out while the listing waits for its count. */
        @Test
        @DisplayName("A move settled while the server's count is on its way is still taken off it")
        void moveSettledDuringTheCountIsTakenOffIt() {
            AtomicLong waiting = new AtomicLong(1);
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
            when(messageRepository.countByAccountIdAndFolderName(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(2L);
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(OptionalLong.empty());
            when(pendingMoves.countWaiting(ACCOUNT_ID, FOLDER_INBOX)).thenAnswer(call -> waiting.get());
            when(mailSyncService.fetchServerCountAndEnsurePageLocally(account, FOLDER_INBOX, 0, 20))
                    .thenAnswer(call -> {
                        waiting.set(0);
                        return OptionalLong.of(3);
                    });

            assertThat(mailFacade.getEmails(ACCOUNT_ID, FOLDER_INBOX, 0, 20).getTotalElements()).isEqualTo(2L);
        }

        /**
         * B1-9. The count says how much mail the folder holds; the pager ends where the
         * lazy fetch stops extending the mirror, so a last-page click no longer asks
         * for every message down to the oldest.
         */
        @Test
        @DisplayName("A folder larger than the listing depth keeps the server's count and pages only that deep")
        void folderLargerThanTheDepthPagesOnlyThatDeep() {
            when(mailSyncService.listingDepth()).thenReturn(300);
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(OptionalLong.empty());
            when(mailSyncService.fetchServerCountAndEnsurePageLocally(account, FOLDER_INBOX, 14, 20))
                    .thenReturn(OptionalLong.of(1790L));

            Page<MailSummaryResponse> result = mailFacade.getEmails(ACCOUNT_ID, FOLDER_INBOX, 14, 20);

            assertThat(result.getTotalElements()).isEqualTo(1790L);
            assertThat(result.getTotalPages()).isEqualTo(15);
            assertThat(result.isLast()).isTrue();
            assertThat(PagedResponse.from(result).olderOnServer()).isTrue();
        }

        @Test
        @DisplayName("A folder within the listing depth pages to its end and has nothing only on the server")
        void folderWithinTheDepthPagesToItsEnd() {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_INBOX),
                    any(Pageable.class))).thenReturn(new PageImpl<>(List.of()));
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_INBOX)).thenReturn(OptionalLong.empty());
            when(mailSyncService.fetchServerCountAndEnsurePageLocally(account, FOLDER_INBOX, 0, 20))
                    .thenReturn(OptionalLong.of(1790L));

            Page<MailSummaryResponse> result = mailFacade.getEmails(ACCOUNT_ID, FOLDER_INBOX, 0, 20);

            assertThat(result.getTotalPages()).isEqualTo(90);
            assertThat(PagedResponse.from(result).olderOnServer()).isFalse();
        }
    }

    /**
     * The conversation view lives in {@link ConversationViewService}, which has its
     * own tests; the facade only has to hand the arguments over and the answer
     * back.
     */
    @Nested
    @DisplayName("getConversations / getThread (delegated to ConversationViewService)")
    class ConversationView {

        @Test
        @DisplayName("getConversations returns the service's page for the same account, folder and page")
        void getConversationsDelegates() {
            Page<ConversationSummaryResponse> page = new PageImpl<>(List.of());
            when(conversationViewService.getConversations(ACCOUNT_ID, FOLDER_INBOX, 2, 50)).thenReturn(page);

            assertThat(mailFacade.getConversations(ACCOUNT_ID, FOLDER_INBOX, 2, 50)).isSameAs(page);
        }

        @Test
        @DisplayName("getThread returns the service's thread, the folderRef passed through")
        void getThreadDelegates() {
            ThreadResponse thread = new ThreadResponse("thread-1", null, 0, 0, List.of());
            when(conversationViewService.getThread(ACCOUNT_ID, "thread-1", FOLDER_INBOX)).thenReturn(thread);

            assertThat(mailFacade.getThread(ACCOUNT_ID, "thread-1", FOLDER_INBOX)).isSameAs(thread);
        }
    }

    @Nested
    @DisplayName("searchEmails")
    class SearchEmails {

        @Test
        @DisplayName("Delegates to messageService.search and applies display fallbacks via the mapper")
        void shouldDelegateToMessageServiceAndMap() {
            MailSummaryResponse raw = new MailSummaryResponse(1L, "s1", "INBOX", null, null, "c@d.com",
                    LocalDateTime.now(), false, false, false, false, null, null, 1L);
            when(messageService.search(ACCOUNT_ID, "query", 0, 20)).thenReturn(new PageImpl<>(List.of(raw)));

            MailSummaryResponse display = new MailSummaryResponse(1L, "s1", "INBOX", "(no subject)", "(unknown sender)",
                    "c@d.com", raw.receivedAt(), false, false, false, false, null, null, 1L);
            when(mapper.withDisplayFallbacks(raw)).thenReturn(display);

            Page<MailSummaryResponse> result = mailFacade.searchEmails(ACCOUNT_ID, "query", 0, 20);

            assertThat(result.getContent()).containsExactly(display);
            verify(messageService).search(ACCOUNT_ID, "query", 0, 20);
        }
    }

    @Nested
    @DisplayName("getEmailDetailByStableId")
    class GetEmailDetail {

        @Test
        @DisplayName("Returns the mapped detail, with the stored protection and where a reply goes, without fetching the body")
        void shouldReturnDetailWithoutFetchingBody() {
            when(messageRepository.findByStableIdWithAttachments(STABLE_ID)).thenReturn(Optional.of(entity));
            when(protectionRepository.kindOf(MESSAGE_ID)).thenReturn(MessageProtection.SMIME_SIGNED);
            MailDetailResponse expectedDetail = dummyDetailResponse();
            when(replyToRepository.addressesOf(MESSAGE_ID)).thenReturn("user@example.com, desk@example.com");
            when(mailDraftService.replyToOtherThanSender(entity, "user@example.com, desk@example.com"))
                    .thenReturn("desk@example.com");
            when(mapper.toDto(entity, MessageProtection.SMIME_SIGNED, "desk@example.com")).thenReturn(expectedDetail);

            MailDetailResponse result = mailFacade.getEmailDetailByStableId(STABLE_ID);

            assertThat(result).isSameAs(expectedDetail);
            // The body is the content endpoint's: a client that asks for both at
            // once must not send one uncached body to the mail server twice.
            verifyNoInteractions(mailContentService);
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the message does not exist")
        void shouldThrowWhenMessageNotFound() {
            when(messageRepository.findByStableIdWithAttachments(STABLE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> mailFacade.getEmailDetailByStableId(STABLE_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("moveToTrash")
    class MoveToTrash {

        @Test
        @DisplayName("Moves the message to trash — IMAP action + local delete")
        void shouldMoveToTrashSuccessfully() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenReturn(FOLDER_TRASH);

            mailFacade.moveToTrash(STABLE_ID);

            verify(imapActionService).moveOnServerAsync(ACCOUNT_ID, FOLDER_INBOX, UID);
            verify(messageService).deleteByUser(STABLE_ID, FOLDER_TRASH);
        }

        @Test
        @DisplayName("A message already in the trash is purged — server expunge instead of a trash-to-trash move")
        void shouldPurgeWhenMessageAlreadyInTrash() {
            entity.setFolderName(FOLDER_TRASH);
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenReturn(FOLDER_TRASH);

            mailFacade.moveToTrash(STABLE_ID);

            verify(messageService).deleteByUser(STABLE_ID, null);
            verify(imapActionService).hardDeleteAsync(ACCOUNT_ID, FOLDER_TRASH, UID);
            // A trash-to-trash move is a server no-op that resurrects the row on
            // the next sync — it must never be dispatched.
            verify(imapActionService, never()).moveOnServerAsync(anyLong(), anyString(), anyLong());
        }

        @Test
        @DisplayName("A message gone while its move was being accepted is a failure, and nothing is sent to the server")
        void shouldFailWhenTheRowWentMeanwhile() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenReturn(FOLDER_TRASH);
            doThrow(new ResourceNotFoundException("gone", "error.message.notFound")).when(messageService)
                    .deleteByUser(STABLE_ID, FOLDER_TRASH);

            assertThatThrownBy(() -> mailFacade.moveToTrash(STABLE_ID)).isInstanceOf(ResourceNotFoundException.class);

            verify(messageService, times(1)).deleteByUser(STABLE_ID, FOLDER_TRASH);
            verify(imapActionService, never()).moveOnServerAsync(anyLong(), anyString(), anyLong());
        }

        @Test
        @DisplayName("Purge dispatches the server expunge only after the local delete succeeds")
        void shouldNotDispatchPurgeWhenLocalDeleteFails() {
            entity.setFolderName(FOLDER_TRASH);
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenReturn(FOLDER_TRASH);
            doThrow(new DataIntegrityViolationException("constraint")).when(messageService).deleteByUser(STABLE_ID,
                    null);

            assertThatThrownBy(() -> mailFacade.moveToTrash(STABLE_ID))
                    .isInstanceOf(DataIntegrityViolationException.class);

            verify(imapActionService, never()).hardDeleteAsync(anyLong(), anyString(), anyLong());
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the message does not exist")
        void shouldThrowWhenMessageNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> mailFacade.moveToTrash(STABLE_ID)).isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("Throws MailOperationException when the trash folder is missing")
        void shouldThrowWhenTrashFolderNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenThrow(
                    new MailOperationException(ErrorCode.FOLDER_ROLE_NOT_FOUND, "No TRASH folder for account"));

            assertThatThrownBy(() -> mailFacade.moveToTrash(STABLE_ID)).isInstanceOf(MailOperationException.class)
                    .extracting(e -> ((MailOperationException) e).getCode()).isEqualTo(ErrorCode.FOLDER_ROLE_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("moveToFolder")
    class MoveToFolder {

        private static final String TARGET = "[Gmail]/Archive";

        @Test
        @DisplayName("Moves the message — IMAP action + local delete + audit")
        void shouldMoveSuccessfully() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("Inbox", FOLDER_INBOX, 0, FolderRole.INBOX),
                            new FolderResponse("Archive", TARGET, 0, FolderRole.ARCHIVE)));

            mailFacade.moveToFolder(STABLE_ID, TARGET);

            verify(imapActionService).moveOnServerAsync(ACCOUNT_ID, FOLDER_INBOX, UID);
            verify(messageService).deleteByUser(STABLE_ID, TARGET);
        }

        @Test
        @DisplayName("Throws ValidationException when target is blank")
        void shouldThrowOnBlankTarget() {
            assertThatThrownBy(() -> mailFacade.moveToFolder(STABLE_ID, "  ")).isInstanceOf(ValidationException.class);
            verifyNoInteractions(imapActionService, messageService);
        }

        @Test
        @DisplayName("Throws ValidationException when target is null")
        void shouldThrowOnNullTarget() {
            assertThatThrownBy(() -> mailFacade.moveToFolder(STABLE_ID, null)).isInstanceOf(ValidationException.class);
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the message does not exist")
        void shouldThrowWhenMessageNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> mailFacade.moveToFolder(STABLE_ID, TARGET))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .extracting(e -> ((ResourceNotFoundException) e).getMessageKey())
                    .isEqualTo("error.message.notFound");
            verifyNoInteractions(imapActionService);
        }

        @Test
        @DisplayName("Throws ValidationException when source == target")
        void shouldThrowWhenSourceEqualsTarget() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));

            assertThatThrownBy(() -> mailFacade.moveToFolder(STABLE_ID, FOLDER_INBOX))
                    .isInstanceOf(ValidationException.class);
            verifyNoInteractions(imapActionService);
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the target folder is missing on the server")
        void shouldThrowWhenTargetFolderNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.getFolders(ACCOUNT_ID))
                    .thenReturn(List.of(new FolderResponse("Inbox", FOLDER_INBOX, 0, FolderRole.INBOX)));

            assertThatThrownBy(() -> mailFacade.moveToFolder(STABLE_ID, TARGET))
                    .isInstanceOf(ResourceNotFoundException.class)
                    .extracting(e -> ((ResourceNotFoundException) e).getMessageKey())
                    .isEqualTo("error.folder.notFoundOnServer");
            verify(imapActionService, never()).moveOnServerAsync(anyLong(), anyString(), anyLong());
            verify(messageService, never()).deleteByUser(anyString(), any());
        }
    }

    @Nested
    @DisplayName("updateMessageFlag")
    class UpdateMessageFlag {

        @Test
        @DisplayName("Sets the SEEN flag in the DB and pushes it to IMAP")
        void shouldUpdateSeenFlag() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));

            mailFacade.updateMessageFlag(STABLE_ID, MessageFlag.SEEN, true);

            verify(messageService).updateFlagByUser(STABLE_ID, MessageFlag.SEEN, true);
            verify(imapActionService).writePendingFlagsAsync(ACCOUNT_ID, FOLDER_INBOX, UID);
        }

        @Test
        @DisplayName("Sets the FLAGGED flag in the DB and pushes it to IMAP")
        void shouldUpdateFlaggedFlag() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));

            mailFacade.updateMessageFlag(STABLE_ID, MessageFlag.FLAGGED, true);

            verify(messageService).updateFlagByUser(STABLE_ID, MessageFlag.FLAGGED, true);
            verify(imapActionService).writePendingFlagsAsync(ACCOUNT_ID, FOLDER_INBOX, UID);
        }

        @Test
        @DisplayName("Sets the ANSWERED flag in the DB and pushes it to IMAP")
        void shouldUpdateAnsweredFlag() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));

            mailFacade.updateMessageFlag(STABLE_ID, MessageFlag.ANSWERED, false);

            verify(messageService).updateFlagByUser(STABLE_ID, MessageFlag.ANSWERED, false);
            verify(imapActionService).writePendingFlagsAsync(ACCOUNT_ID, FOLDER_INBOX, UID);
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the message does not exist")
        void shouldThrowWhenMessageNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> mailFacade.updateMessageFlag(STABLE_ID, MessageFlag.SEEN, true))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("getAttachment")
    class GetAttachment {

        @Test
        @DisplayName("Delegates to attachmentService and returns the stream")
        void shouldDelegateToAttachmentService() {
            InputStream expectedStream = new ByteArrayInputStream(
                    "data".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            when(attachmentService.getAttachmentStreamByStableId(STABLE_ID, "1.2")).thenReturn(expectedStream);

            InputStream result = mailFacade.getAttachment(STABLE_ID, "1.2");

            assertThat(result).isSameAs(expectedStream);
            verify(attachmentService).getAttachmentStreamByStableId(STABLE_ID, "1.2");
        }
    }

    @Nested
    @DisplayName("getMessageContentOnly")
    class GetMessageContentOnly {

        private static final MailContentService.ShownContent BODY = new MailContentService.ShownContent("<p>Body</p>",
                false, false);

        @Test
        @DisplayName("Returns the message content with no fallback")
        void shouldReturnContentResponse() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchMessageContent(MESSAGE_ID)).thenReturn(BODY);

            MailContentResponse result = mailFacade.getMessageContentOnly(STABLE_ID);

            assertThat(result.content()).isEqualTo("<p>Body</p>");
            assertThat(result.bodyWithheld()).isFalse();
            assertThat(result.bodyIncomplete()).isFalse();
        }

        @Test
        @DisplayName("A body with a part missing comes out marked as incomplete")
        void shouldMarkAnIncompleteBody() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchMessageContent(MESSAGE_ID))
                    .thenReturn(new MailContentService.ShownContent("<p>Body</p>", false, true));

            MailContentResponse result = mailFacade.getMessageContentOnly(STABLE_ID);

            assertThat(result.bodyWithheld()).isFalse();
            assertThat(result.bodyIncomplete()).isTrue();
        }

        /*
         * F6: the composer tells a draft it must not open for editing by this flag
         * alone. Lost on the way out, an encrypted or oversize draft opens with the
         * sentence as its body again.
         */
        @Test
        @DisplayName("A sentence in place of a body it cannot show comes out marked as withheld")
        void shouldMarkAWithheldBody() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchMessageContent(MESSAGE_ID))
                    .thenReturn(new MailContentService.ShownContent("<p>This message is encrypted.</p>", true, false));

            MailContentResponse result = mailFacade.getMessageContentOnly(STABLE_ID);

            assertThat(result.content()).isEqualTo("<p>This message is encrypted.</p>");
            assertThat(result.bodyWithheld()).isTrue();
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the message does not exist")
        void shouldThrowWhenMessageNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> mailFacade.getMessageContentOnly(STABLE_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("Propagates MailOperationException — no fallback")
        void shouldPropagateMailOperationException() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchMessageContent(MESSAGE_ID))
                    .thenThrow(new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "IMAP error"));

            assertThatThrownBy(() -> mailFacade.getMessageContentOnly(STABLE_ID))
                    .isInstanceOf(MailOperationException.class);
        }

        @Test
        @DisplayName("A trusted sender's message outside junk loads its remote images and may extend the list")
        void shouldApplyTheAllowListOutsideJunk() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchMessageContent(MESSAGE_ID)).thenReturn(BODY);
            when(remoteImageAllowlistService.isAllowed(ACCOUNT_ID, "alice@example.com")).thenReturn(true);

            MailContentResponse result = mailFacade.getMessageContentOnly(STABLE_ID);

            assertThat(result.senderEmail()).isEqualTo("alice@example.com");
            assertThat(result.remoteImagesAllowedForSender()).isTrue();
            assertThat(result.remoteImageTrustOffered()).isTrue();
        }

        /*
         * The allow-list is keyed on From, which anyone can write. A message forged in
         * a trusted sender's name is what a server files under junk, and loading its
         * images on open would tell the forger the address is read.
         */
        @Test
        @DisplayName("In a junk folder the allow-list is neither applied nor offered, even for a trusted sender")
        void shouldNotApplyTheAllowListInJunk() {
            entity.setFolderName(FOLDER_JUNK);
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(mailContentService.getOrFetchMessageContent(MESSAGE_ID)).thenReturn(BODY);
            when(imapFolderService.isRecordedWithRole(ACCOUNT_ID, FOLDER_JUNK, FolderRole.JUNK)).thenReturn(true);
            lenient().when(remoteImageAllowlistService.isAllowed(ACCOUNT_ID, "alice@example.com")).thenReturn(true);

            MailContentResponse result = mailFacade.getMessageContentOnly(STABLE_ID);

            assertThat(result.remoteImagesAllowedForSender()).isFalse();
            assertThat(result.remoteImageTrustOffered()).isFalse();
        }
    }

    @Nested
    @DisplayName("listDrafts")
    class ListDrafts {

        @Test
        @DisplayName("Resolves the Drafts folder by role and delegates to getEmails")
        void shouldFindDraftsFolderAndDelegateToGetEmails() {
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS))
                    .thenReturn(FOLDER_DRAFTS);
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            Page<MailSummaryResponse> localPage = new PageImpl<>(List.of());
            when(messageRepository.findSummariesByAccountAndFolder(eq(ACCOUNT_ID), eq(FOLDER_DRAFTS),
                    any(Pageable.class))).thenReturn(localPage);
            when(folderCountCache.get(ACCOUNT_ID, FOLDER_DRAFTS)).thenReturn(OptionalLong.empty());
            when(mailSyncService.fetchServerCountAndEnsurePageLocally(account, FOLDER_DRAFTS, 0, 20))
                    .thenReturn(OptionalLong.of(7L));

            Page<MailSummaryResponse> result = mailFacade.listDrafts(ACCOUNT_ID, 0, 20);

            assertThat(result.getContent()).isEmpty();
            assertThat(result.getTotalElements()).isEqualTo(7L);
            verify(imapFolderService).findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS);
        }

        @Test
        @DisplayName("Throws MailOperationException when the Drafts folder is missing")
        void shouldThrowWhenDraftsFolderNotFound() {
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS)).thenThrow(
                    new MailOperationException(ErrorCode.FOLDER_ROLE_NOT_FOUND, "No DRAFTS folder for account"));

            assertThatThrownBy(() -> mailFacade.listDrafts(ACCOUNT_ID, 0, 20))
                    .isInstanceOf(MailOperationException.class).extracting(e -> ((MailOperationException) e).getCode())
                    .isEqualTo(ErrorCode.FOLDER_ROLE_NOT_FOUND);
        }
    }

    @Nested
    @DisplayName("verifyDraftForSend")
    class VerifyDraftForSend {

        @BeforeEach
        void setUpDraftEntity() {
            entity.setFolderName(FOLDER_DRAFTS);
        }

        @Test
        @DisplayName("Returns the entity when the draft exists, belongs to the account, and is in the right folder")
        void shouldReturnEntityWhenValid() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS))
                    .thenReturn(FOLDER_DRAFTS);

            MessageEntity result = mailFacade.verifyDraftForSend(ACCOUNT_ID, STABLE_ID);

            assertThat(result).isSameAs(entity);
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the draft does not exist")
        void shouldThrowWhenDraftNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> mailFacade.verifyDraftForSend(ACCOUNT_ID, STABLE_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("Throws ResourceNotFoundException when the draft belongs to a different account (security-driven 404)")
        void shouldThrowWhenDraftBelongsToDifferentAccount() {
            // Message belongs to account 1, but we are calling with accountId 999.
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));

            assertThatThrownBy(() -> mailFacade.verifyDraftForSend(999L, STABLE_ID))
                    .isInstanceOf(ResourceNotFoundException.class);
        }

        @Test
        @DisplayName("Throws MailOperationException when the Drafts folder is missing on the server")
        void shouldThrowWhenDraftsFolderRoleNotFound() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS)).thenThrow(
                    new MailOperationException(ErrorCode.FOLDER_ROLE_NOT_FOUND, "No DRAFTS folder for account"));

            assertThatThrownBy(() -> mailFacade.verifyDraftForSend(ACCOUNT_ID, STABLE_ID))
                    .isInstanceOf(MailOperationException.class).extracting(e -> ((MailOperationException) e).getCode())
                    .isEqualTo(ErrorCode.FOLDER_ROLE_NOT_FOUND);
        }

        @Test
        @DisplayName("Throws ValidationException when the message is not in the Drafts folder")
        void shouldThrowWhenMessageNotInDraftsFolder() {
            entity.setFolderName(FOLDER_INBOX); // message lives in INBOX, not Drafts
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS))
                    .thenReturn(FOLDER_DRAFTS);

            assertThatThrownBy(() -> mailFacade.verifyDraftForSend(ACCOUNT_ID, STABLE_ID))
                    .isInstanceOf(ValidationException.class);
        }
    }

    /**
     * Exercises the {@code withDbWriteRetry} wrapper directly through both wrapped
     * paths: a transient SQLITE_BUSY (modelled as
     * {@link CannotAcquireLockException}, the exact type the SQLiteDialect→Spring
     * chain produces) must be retried until it succeeds, while a non-transient
     * failure must propagate on the first attempt. The {@code @Spy} real
     * {@link RetryTemplate} runs the production policy, so these assertions reflect
     * the actual runtime behaviour, not a stub.
     */
    @Nested
    @DisplayName("withDbWriteRetry (transient SQLite write contention)")
    class DbWriteRetry {

        @Test
        @DisplayName("Transient lock failure on the local delete is retried, then succeeds")
        void retriesTransientLockFailureOnDelete() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenReturn(FOLDER_TRASH);
            // First attempt loses the SQLite write lock; the retry wins.
            doThrow(new CannotAcquireLockException("SQLITE_BUSY")).doNothing().when(messageService)
                    .deleteByUser(STABLE_ID, FOLDER_TRASH);

            mailFacade.moveToTrash(STABLE_ID);

            verify(messageService, times(2)).deleteByUser(STABLE_ID, FOLDER_TRASH);
            // The async provider move is dispatched only once the local write finally
            // lands.
            verify(imapActionService).moveOnServerAsync(ACCOUNT_ID, FOLDER_INBOX, UID);
        }

        @Test
        @DisplayName("Non-transient failure on the local delete is not retried and propagates")
        void doesNotRetryNonTransientFailureOnDelete() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenReturn(FOLDER_TRASH);
            doThrow(new DataIntegrityViolationException("constraint")).when(messageService).deleteByUser(STABLE_ID,
                    FOLDER_TRASH);

            assertThatThrownBy(() -> mailFacade.moveToTrash(STABLE_ID))
                    .isInstanceOf(DataIntegrityViolationException.class);

            verify(messageService, times(1)).deleteByUser(STABLE_ID, FOLDER_TRASH);
            // The local write never succeeded, so the provider action must not fire.
            verify(imapActionService, never()).moveOnServerAsync(anyLong(), anyString(), anyLong());
        }

        @Test
        @DisplayName("Transient lock failure on a flag update is retried, then succeeds")
        void retriesTransientLockFailureOnFlagUpdate() {
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            doThrow(new CannotAcquireLockException("SQLITE_BUSY")).doNothing().when(messageService)
                    .updateFlagByUser(STABLE_ID, MessageFlag.SEEN, true);

            mailFacade.updateMessageFlag(STABLE_ID, MessageFlag.SEEN, true);

            verify(messageService, times(2)).updateFlagByUser(STABLE_ID, MessageFlag.SEEN, true);
            verify(imapActionService).writePendingFlagsAsync(ACCOUNT_ID, FOLDER_INBOX, UID);
        }
    }

    @Nested
    @DisplayName("emptyFolder / previewEmptyFolder")
    class EmptyFolder {

        private static final long UID_VALIDITY = 7L;
        private static final long UID_NEXT = 120L;

        @Test
        @DisplayName("Empties the trash and says how many messages went")
        void emptiesTheTrash() {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            recordedAs(FOLDER_TRASH, FolderRole.TRASH);
            when(imapActionService.emptyFolder(ACCOUNT_ID, FOLDER_TRASH, UID_VALIDITY, UID_NEXT))
                    .thenReturn(new ImapActionService.EmptiedFolder(3, "UID EXPUNGE", 1, 2));

            EmptyFolderResponse response = mailFacade.emptyFolder(ACCOUNT_ID,
                    new EmptyFolderRequest(FOLDER_TRASH, UID_VALIDITY, UID_NEXT));

            assertThat(response.removed()).isEqualTo(3);
            assertThat(response.unreadCount()).as("the unread left, as the emptying counted it").isEqualTo(1);
            assertThat(response.refusedLeft()).isEqualTo(2);
            verify(folderCountCache).invalidate(ACCOUNT_ID, FOLDER_TRASH);
            // A refused move left a message, which only a sync puts on screen.
            verify(mailSyncService).syncAndBackfillAsync(account, FOLDER_TRASH, 0);
        }

        @Test
        @DisplayName("Empties the junk folder")
        void emptiesTheJunkFolder() {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            recordedAs(FOLDER_JUNK, FolderRole.JUNK);
            when(imapActionService.emptyFolder(ACCOUNT_ID, FOLDER_JUNK, UID_VALIDITY, UID_NEXT))
                    .thenReturn(new ImapActionService.EmptiedFolder(1, "UID EXPUNGE", 0, 0));

            EmptyFolderResponse response = mailFacade.emptyFolder(ACCOUNT_ID,
                    new EmptyFolderRequest(FOLDER_JUNK, UID_VALIDITY, UID_NEXT));

            assertThat(response.removed()).isEqualTo(1);
            verify(mailSyncService, never()).syncAndBackfillAsync(any(), any(), anyInt());
        }

        /*
         * The newsletters folder is the case that matters: Seznam tags it \Junk, and
         * the sync records it as NEWSLETTERS, never as JUNK, so it is refused.
         */
        @Test
        @DisplayName("Refuses the inbox, a user folder and the newsletters folder, and sends nothing")
        void refusesEveryOtherFolder() {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);

            for (String folder : List.of(FOLDER_INBOX, "Projects", "newsletters")) {
                assertThatThrownBy(() -> mailFacade.emptyFolder(ACCOUNT_ID,
                        new EmptyFolderRequest(folder, UID_VALIDITY, UID_NEXT)))
                        .isInstanceOfSatisfying(ValidationException.class,
                                e -> assertThat(e.getMessageKey()).isEqualTo("validation.folder.notEmptiable"));
                assertThatThrownBy(() -> mailFacade.previewEmptyFolder(ACCOUNT_ID, folder))
                        .isInstanceOf(ValidationException.class);
            }

            verify(imapActionService, never()).emptyFolder(anyLong(), anyString(), anyLong(), anyLong());
            verify(imapActionService, never()).previewEmptyFolder(anyLong(), anyString());
        }

        @Test
        @DisplayName("A failure on the server propagates, and the cached count goes all the same")
        void aServerFailurePropagates() {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            recordedAs(FOLDER_TRASH, FolderRole.TRASH);
            MailOperationException failure = new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "Failed");
            when(imapActionService.emptyFolder(ACCOUNT_ID, FOLDER_TRASH, UID_VALIDITY, UID_NEXT)).thenThrow(failure);

            assertThatThrownBy(() -> mailFacade.emptyFolder(ACCOUNT_ID,
                    new EmptyFolderRequest(FOLDER_TRASH, UID_VALIDITY, UID_NEXT))).isSameAs(failure);

            // Part of the folder may be gone by then.
            verify(folderCountCache).invalidate(ACCOUNT_ID, FOLDER_TRASH);
        }

        @Test
        @DisplayName("The preview is the server's count and bounds")
        void previewIsTheServers() {
            when(accountService.getAccountOrThrow(ACCOUNT_ID)).thenReturn(account);
            recordedAs(FOLDER_TRASH, FolderRole.TRASH);
            FolderEmptyPreviewResponse preview = new FolderEmptyPreviewResponse(42, UID_VALIDITY, UID_NEXT);
            when(imapActionService.previewEmptyFolder(ACCOUNT_ID, FOLDER_TRASH)).thenReturn(preview);

            assertThat(mailFacade.previewEmptyFolder(ACCOUNT_ID, FOLDER_TRASH)).isEqualTo(preview);
        }

        /*
         * Found by the audit pass of 2026-12-07: a move recorded while a share ran was
         * expunged with the folder, and its dispatch settled it as carried out.
         */
        @Test
        @DisplayName("A move out of a folder being emptied is refused before anything is recorded or sent")
        void refusesAMoveOutOfAFolderBeingEmptied() {
            entity.setFolderName(FOLDER_JUNK);
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenReturn(FOLDER_TRASH);
            emptyingGuard.begin(ACCOUNT_ID, FOLDER_JUNK);

            assertThatThrownBy(() -> mailFacade.moveToTrash(STABLE_ID)).isInstanceOfSatisfying(
                    MailOperationException.class,
                    e -> assertThat(e.getCode()).isEqualTo(ErrorCode.FOLDER_BEING_EMPTIED));

            verify(messageService, never()).deleteByUser(anyString(), any());
            verify(imapActionService, never()).moveOnServerAsync(anyLong(), anyString(), anyLong());

            emptyingGuard.end(ACCOUNT_ID, FOLDER_JUNK);
            mailFacade.moveToTrash(STABLE_ID);
            verify(messageService).deleteByUser(STABLE_ID, FOLDER_TRASH);
        }

        @Test
        @DisplayName("A delete inside the trash while it empties still goes through: the emptying does the same")
        void letsADeleteInsideTheTrashThrough() {
            entity.setFolderName(FOLDER_TRASH);
            when(messageService.getByStableId(STABLE_ID)).thenReturn(Optional.of(entity));
            when(imapFolderService.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.TRASH)).thenReturn(FOLDER_TRASH);
            emptyingGuard.begin(ACCOUNT_ID, FOLDER_TRASH);

            mailFacade.moveToTrash(STABLE_ID);

            verify(messageService).deleteByUser(STABLE_ID, null);
        }

        private void recordedAs(String folder, FolderRole role) {
            lenient().when(imapFolderService.isRecordedWithRole(ACCOUNT_ID, folder, role)).thenReturn(true);
        }
    }

    private MailRequest dummyMailRequest(String subject) {
        return new MailRequest("to@example.com", "", "", subject, "body", null, null, null);
    }

    private MailDetailResponse dummyDetailResponse() {
        return new MailDetailResponse(STABLE_ID, FOLDER_INBOX, "Test subject", "Alice <alice@example.com>", null, null,
                null, null, LocalDateTime.of(2026, 1, 15, 10, 0), false, false, false, null, null, null, false,
                List.of(), null, MessageProtection.NONE);
    }
}
