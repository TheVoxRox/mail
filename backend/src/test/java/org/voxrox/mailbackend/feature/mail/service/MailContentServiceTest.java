package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageIncompleteBodyRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageProtectionRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;
import org.voxrox.mailbackend.feature.mail.service.MailContentService.ShownContent;
import org.voxrox.mailbackend.util.HtmlSanitizer;

/**
 * Unit tests for {@link MailContentService}.
 *
 * Mocks: - {@link ImapFolderExecutor} — IMAP communication -
 * {@link MessageRepository} — DB access - {@link MessageContentPersister} —
 * cache writer with @Transactional(REQUIRES_NEW) - {@link MessageSource} — the
 * localized oversize placeholder.
 *
 * Covers: - Cache hit: content already in DB -> returned directly, no IMAP call
 * - Cache miss: content missing -> fetched from IMAP, saved, returned - Entity
 * not found -> ResourceNotFoundException - IMAP message null (deleted on the
 * server) -> ResourceNotFoundException - Blank content -> behaves like a cache
 * miss - Oversized body (audit B1-1): flag persisted, placeholder served, no
 * IMAP re-fetch on later opens.
 */
@ExtendWith(MockitoExtension.class)
class MailContentServiceTest {

    private static final Long MESSAGE_ID = 1L;
    private static final Long ACCOUNT_ID = 42L;
    private static final String FOLDER_NAME = "INBOX";
    private static final long UID = 500L;
    private static final String CACHED_CONTENT = "<p>Cached content</p>";
    private static final String FETCHED_CONTENT = "<p>Content fetched from IMAP</p>";

    @Mock
    private ImapFolderExecutor folderExecutor;

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private MessageContentPersister contentPersister;

    @Mock
    private MessageSource messageSource;

    @Mock
    private MessageProtectionRepository protectionRepository;

    @Mock
    private MessageIncompleteBodyRepository incompleteBodyRepository;

    /** Behind a real crash guard, which reads and writes the account through it. */
    @Mock
    private AccountRepository accountRepository;

    private final FolderListCache folderListCache = new FolderListCache();
    private MailContentService service;

    @BeforeEach
    void setUp() {
        service = new MailContentService(new MessageFolderReader(folderExecutor, messageRepository, folderListCache),
                messageRepository, contentPersister, messageSource,
                new SyncCrashGuard(accountRepository, new MockEnvironment()), protectionRepository,
                incompleteBodyRepository);
        // Most messages are neither signed nor encrypted: no row, so NONE.
        lenient().when(protectionRepository.kindOf(anyLong())).thenReturn(MessageProtection.NONE);
    }

    // ---- helpers ----

    /**
     * Creates a MessageEntity with the given parameters and optional content.
     */
    private MessageEntity createMessageEntity(String content) {
        AccountEntity account = new AccountEntity();
        account.setId(ACCOUNT_ID);

        MessageEntity entity = new MessageEntity();
        entity.setId(MESSAGE_ID);
        entity.setAccount(account);
        entity.setFolderName(FOLDER_NAME);
        entity.setUid(UID);
        entity.setContent(content);
        return entity;
    }

    @Nested
    @DisplayName("getOrFetchMessageContent")
    class GetOrFetchMessageContent {

        @Nested
        @DisplayName("Cache hit — content is already in DB")
        class CacheHit {

            @Test
            @DisplayName("Returns the cached content without calling IMAP")
            void shouldReturnCachedContentWithoutImapCall() {
                // Arrange: entity with non-empty content
                MessageEntity entity = createMessageEntity(CACHED_CONTENT);
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));

                // Act
                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                // Assert: returns directly from DB, IMAP not called
                assertThat(result).isEqualTo(new ShownContent(CACHED_CONTENT, false, false));
                verify(folderExecutor, never()).executeReadOnly(anyLong(), any(), anyString(), any());
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }
        }

        @Nested
        @DisplayName("Crash guard — a body is downloaded as a sync of its account")
        class CrashGuard {

            @Test
            @DisplayName("A paused account's body is not downloaded, and the error says how to resume")
            void pausedAccountDownloadsNoBody() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(accountRepository.isSyncPaused(ACCOUNT_ID)).thenReturn(Optional.of(true));

                assertThatThrownBy(() -> service.getOrFetchMessageContent(MESSAGE_ID))
                        .isInstanceOfSatisfying(MailOperationException.class, e -> {
                            assertThat(e.getCode()).isEqualTo(ErrorCode.MAIL_ACCOUNT_SYNC_PAUSED);
                            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                            assertThat(e.getMessageKey()).isEqualTo("error.mail.accountSyncPaused");
                        });
                verify(folderExecutor, never()).executeReadOnly(anyLong(), any(), anyString(), any());
                verify(accountRepository, never()).markSyncStarted(anyLong(), any());
            }

            @Test
            @DisplayName("A paused account still shows a body it already has")
            void pausedAccountServesItsCachedBody() {
                when(messageRepository.findById(MESSAGE_ID))
                        .thenReturn(Optional.of(createMessageEntity(CACHED_CONTENT)));

                assertThat(service.getOrFetchMessageContent(MESSAGE_ID))
                        .isEqualTo(new ShownContent(CACHED_CONTENT, false, false));
                verify(accountRepository, never()).isSyncPaused(anyLong());
            }

            @Test
            @DisplayName("The download is marked as a running sync and unmarked after it, also when it fails")
            void downloadIsBracketedForTheCrashGuard() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenThrow(new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR, "IMAP down"));

                assertThatThrownBy(() -> service.getOrFetchMessageContent(MESSAGE_ID))
                        .isInstanceOf(MailOperationException.class);

                InOrder order = inOrder(accountRepository, folderExecutor);
                order.verify(accountRepository).markSyncStarted(eq(ACCOUNT_ID), any());
                order.verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME),
                        any());
                order.verify(accountRepository).clearSyncStarted(ACCOUNT_ID);
            }

            @Test
            @DisplayName("Storing the body is part of it: a body can end the process there too")
            void storingIsBracketedForTheCrashGuard() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody(FETCHED_CONTENT, false, false, false,
                                MessageProtection.NONE));

                service.getOrFetchMessageContent(MESSAGE_ID);

                InOrder order = inOrder(accountRepository, contentPersister);
                order.verify(accountRepository).markSyncStarted(eq(ACCOUNT_ID), any());
                order.verify(contentPersister).updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, false);
                order.verify(accountRepository).clearSyncStarted(ACCOUNT_ID);
            }
        }

        @Nested
        @DisplayName("Cache miss — content missing, fetched from IMAP")
        class CacheMiss {

            @Test
            @DisplayName("Fetches content from IMAP, saves to cache and returns it")
            void shouldFetchFromImapSaveToCacheAndReturn() throws Exception {
                // Arrange: entity without content
                MessageEntity entity = createMessageEntity(null);
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));

                // Because MimePartExtractor and HtmlSanitizer are static utilities, we let
                // executeReadOnly return the sanitized body directly — we verify the logic
                // around the cache-miss path, not MIME parsing.
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody(FETCHED_CONTENT, false, false, false,
                                MessageProtection.NONE));
                when(contentPersister.updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, false)).thenReturn(FETCHED_CONTENT);

                // Act
                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                // Assert
                assertThat(result).isEqualTo(new ShownContent(FETCHED_CONTENT, false, false));
                verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any());
                verify(contentPersister).updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, false);
            }

            @Test
            @DisplayName("A body with a part missing is stored as one and says so")
            void incompleteBodyIsStoredAsSuch() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody(FETCHED_CONTENT, true, false, false,
                                MessageProtection.NONE));
                when(contentPersister.updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, true)).thenReturn(FETCHED_CONTENT);

                assertThat(service.getOrFetchMessageContent(MESSAGE_ID))
                        .isEqualTo(new ShownContent(FETCHED_CONTENT, false, true));
            }

            @Test
            @DisplayName("A body the server did not send whole is shown, and asked for again at the next open")
            void partNotSentIsNotStored() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody(FETCHED_CONTENT, true, true, false,
                                MessageProtection.NONE));

                assertThat(service.getOrFetchMessageContent(MESSAGE_ID))
                        .isEqualTo(new ShownContent(FETCHED_CONTENT, false, true));
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }

            @Test
            @DisplayName("A body with the sentence an older version put in place of a text is read again")
            void sentenceOfAnOlderVersionIsNotTheBody() {
                String stored = "<div style='color: red; padding: 10px; border: 1px solid red; font-family: sans-serif;'>"
                        + "Email content was blocked for security reasons.</div>";
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(stored)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody("", true, false, false, MessageProtection.NONE));

                assertThat(service.getOrFetchMessageContent(MESSAGE_ID)).isEqualTo(new ShownContent("", false, true));
            }

            @Test
            @DisplayName("A message that quotes that sentence is read from the cache like any other")
            void messageQuotingTheSentenceIsCached() {
                String stored = HtmlSanitizer.sanitize("<div style='color: red; padding: 10px; border: 1px solid red;"
                        + " font-family: sans-serif;'>Email content was blocked for security reasons.</div>");
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(stored)));

                assertThat(service.getOrFetchMessageContent(MESSAGE_ID))
                        .isEqualTo(new ShownContent(stored, false, false));
                verifyNoInteractions(folderExecutor);
            }

            /* Stored, the note would stay with the whole body a later open brings. */
            @Test
            @DisplayName("A body nothing came of is not stored, and says that it is incomplete")
            void nothingOfABodyIsNotStored() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody("", true, false, false, MessageProtection.NONE));

                assertThat(service.getOrFetchMessageContent(MESSAGE_ID)).isEqualTo(new ShownContent("", false, true));
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }

            @Test
            @DisplayName("Right after its folder was renamed, the body is read over the connection that renamed it")
            void readsARenamedFolderOverTheLaneThatRenamedIt() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), any(), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody(FETCHED_CONTENT, false, false, false,
                                MessageProtection.NONE));
                when(contentPersister.updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, false)).thenReturn(FETCHED_CONTENT);
                folderListCache.changed(ACCOUNT_ID, List.of("Old"),
                        List.of(new FolderResponse(FOLDER_NAME, FOLDER_NAME, 0, FolderRole.USER)));

                service.getOrFetchMessageContent(MESSAGE_ID);

                verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq(FOLDER_NAME), any());
            }

            @Test
            @DisplayName("Blank content behaves like a cache miss")
            void blankContentShouldBeTreatedAsCacheMiss() {
                // Arrange: entity with blank content (whitespace only)
                MessageEntity entity = createMessageEntity("   ");
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));

                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody(FETCHED_CONTENT, false, false, false,
                                MessageProtection.NONE));
                when(contentPersister.updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, false)).thenReturn(FETCHED_CONTENT);

                // Act
                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                // Assert: blank content did not pass the fast path -> IMAP is called
                assertThat(result).isEqualTo(new ShownContent(FETCHED_CONTENT, false, false));
                verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any());
                verify(contentPersister).updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, false);
            }
        }

        @Nested
        @DisplayName("Error cases")
        class ErrorCases {

            @Test
            @DisplayName("Entity not found in DB -> ResourceNotFoundException")
            void shouldThrowWhenEntityNotFound() {
                // Arrange: the message does not exist in the DB
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.empty());

                // Act & Assert
                assertThatThrownBy(() -> service.getOrFetchMessageContent(MESSAGE_ID))
                        .isInstanceOf(ResourceNotFoundException.class).hasMessageContaining(String.valueOf(MESSAGE_ID));

                verify(folderExecutor, never()).executeReadOnly(anyLong(), any(), anyString(), any());
            }

            @Test
            @DisplayName("IMAP message null (deleted on the server) -> ResourceNotFoundException")
            void shouldThrowWhenImapMessageIsNull() {
                // Arrange: entity without content; IMAP returns null (message deleted)
                MessageEntity entity = createMessageEntity(null);
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));

                // The lambda inside executeReadOnly returns null -> the message does not exist
                // on the server
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(null);

                // Act & Assert
                assertThatThrownBy(() -> service.getOrFetchMessageContent(MESSAGE_ID))
                        .isInstanceOf(ResourceNotFoundException.class).hasMessageContaining(String.valueOf(UID));

                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }
        }

        @Nested
        @DisplayName("Oversized body (audit B1-1)")
        class OversizedBody {

            private static final String PLACEHOLDER_TEXT = "Message is too large to display.";

            private void stubPlaceholderMessage() {
                when(messageSource.getMessage(eq("mail.message.bodyTooLarge"), any(), any(Locale.class)))
                        .thenReturn(PLACEHOLDER_TEXT);
            }

            @Test
            @DisplayName("An oversized fetch persists the flag and returns the placeholder, nothing is cached")
            void oversizedFetchPersistsFlagAndReturnsPlaceholder() {
                MessageEntity entity = createMessageEntity(null);
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody("", false, false, true, MessageProtection.NONE));
                stubPlaceholderMessage();

                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                // The placeholder goes through the same wrapper as a real body.
                assertThat(result.html()).contains(PLACEHOLDER_TEXT).contains("mail-content-wrapper");
                assertThat(result.bodyWithheld()).isTrue();
                verify(contentPersister).markBodyOversize(MESSAGE_ID);
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }

            @Test
            @DisplayName("A persisted oversize flag short-circuits: placeholder served, IMAP never called")
            void persistedFlagShortCircuitsImap() {
                MessageEntity entity = createMessageEntity(null);
                entity.setBodyOversize(true);
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));
                stubPlaceholderMessage();

                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                assertThat(result.html()).contains(PLACEHOLDER_TEXT);
                assertThat(result.bodyWithheld()).isTrue();
                verify(folderExecutor, never()).executeReadOnly(anyLong(), any(), anyString(), any());
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }

            @Test
            @DisplayName("A failed flag persist still serves the placeholder (flag is an optimization)")
            void failedFlagPersistStillServesPlaceholder() {
                MessageEntity entity = createMessageEntity(null);
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody("", false, false, true, MessageProtection.NONE));
                doThrow(new RuntimeException("db locked")).when(contentPersister).markBodyOversize(MESSAGE_ID);
                stubPlaceholderMessage();

                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                assertThat(result.html()).contains(PLACEHOLDER_TEXT);
                assertThat(result.bodyWithheld()).isTrue();
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }

            @Test
            @DisplayName("Quotable content is empty for an oversize-flagged message, never the placeholder")
            void quotableContentIsEmptyForFlaggedMessage() {
                MessageEntity entity = createMessageEntity(null);
                entity.setBodyOversize(true);
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));
                // Lenient: the quotable path must not ask for the placeholder at all. Without
                // the stub the mock's null renders as "", and the assertion could not fail.
                lenient().when(messageSource.getMessage(eq("mail.message.bodyTooLarge"), any(), any(Locale.class)))
                        .thenReturn(PLACEHOLDER_TEXT);

                String result = service.getOrFetchQuotableContent(MESSAGE_ID).html();

                assertThat(result).isEmpty();
                verify(folderExecutor, never()).executeReadOnly(anyLong(), any(), anyString(), any());
            }

            @Test
            @DisplayName("Quotable content is empty when the oversize is detected during the fetch")
            void quotableContentIsEmptyWhenOversizeDetectedOnFetch() {
                MessageEntity entity = createMessageEntity(null);
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(entity));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody("", false, false, true, MessageProtection.NONE));
                lenient().when(messageSource.getMessage(eq("mail.message.bodyTooLarge"), any(), any(Locale.class)))
                        .thenReturn(PLACEHOLDER_TEXT);

                String result = service.getOrFetchQuotableContent(MESSAGE_ID).html();

                assertThat(result).isEmpty();
                verify(contentPersister).markBodyOversize(MESSAGE_ID);
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }
        }

        @Nested
        @DisplayName("Signed or encrypted message (S/MIME, OpenPGP)")
        class ProtectedMessage {

            private static final String SMIME_TEXT = "This message is encrypted (S/MIME).";
            private static final String OPENPGP_TEXT = "This message is encrypted (OpenPGP).";

            @Test
            @DisplayName("A stored encrypted protection serves its sentence without IMAP, and caches nothing")
            void storedEncryptionShortCircuitsImap() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(protectionRepository.kindOf(MESSAGE_ID)).thenReturn(MessageProtection.SMIME_ENCRYPTED);
                when(messageSource.getMessage(eq("mail.message.bodyEncryptedSmime"), any(), any(Locale.class)))
                        .thenReturn(SMIME_TEXT);

                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                // The sentence goes through the same wrapper as a real body.
                assertThat(result.html()).contains(SMIME_TEXT).contains("mail-content-wrapper");
                assertThat(result.bodyWithheld()).isTrue();
                verify(folderExecutor, never()).executeReadOnly(anyLong(), any(), anyString(), any());
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }

            @Test
            @DisplayName("Encryption found on the server serves its sentence and records the protection")
            void encryptionFoundOnFetchIsRecorded() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody("", false, false, false,
                                MessageProtection.OPENPGP_ENCRYPTED));
                when(messageSource.getMessage(eq("mail.message.bodyEncryptedOpenpgp"), any(), any(Locale.class)))
                        .thenReturn(OPENPGP_TEXT);

                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                assertThat(result.html()).contains(OPENPGP_TEXT);
                assertThat(result.bodyWithheld()).isTrue();
                verify(protectionRepository).upsert(MESSAGE_ID, "OPENPGP_ENCRYPTED");
                verify(contentPersister, never()).updateLocalCache(anyLong(), anyString(), anyBoolean());
            }

            @Test
            @DisplayName("A signature found on the server is recorded, and the body is cached as usual")
            void signatureFoundOnFetchIsRecordedAndBodyCached() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody(FETCHED_CONTENT, false, false, false,
                                MessageProtection.SMIME_SIGNED));
                when(contentPersister.updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, false)).thenReturn(FETCHED_CONTENT);

                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                assertThat(result).isEqualTo(new ShownContent(FETCHED_CONTENT, false, false));
                verify(protectionRepository).upsert(MESSAGE_ID, "SMIME_SIGNED");
            }

            @Test
            @DisplayName("A protection already stored is not written again")
            void storedProtectionIsNotRewritten() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(protectionRepository.kindOf(MESSAGE_ID)).thenReturn(MessageProtection.SMIME_SIGNED);
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody(FETCHED_CONTENT, false, false, false,
                                MessageProtection.SMIME_SIGNED));
                when(contentPersister.updateLocalCache(MESSAGE_ID, FETCHED_CONTENT, false)).thenReturn(FETCHED_CONTENT);

                service.getOrFetchMessageContent(MESSAGE_ID);

                verify(protectionRepository, never()).upsert(anyLong(), anyString());
            }

            @Test
            @DisplayName("A failed record still serves the sentence (the record is an optimization)")
            void failedRecordStillServesSentence() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody("", false, false, false,
                                MessageProtection.SMIME_OPAQUE));
                doThrow(new RuntimeException("db locked")).when(protectionRepository).upsert(MESSAGE_ID,
                        "SMIME_OPAQUE");
                when(messageSource.getMessage(eq("mail.message.bodyOpaqueSmime"), any(), any(Locale.class)))
                        .thenReturn(SMIME_TEXT);

                ShownContent result = service.getOrFetchMessageContent(MESSAGE_ID);

                assertThat(result.html()).contains(SMIME_TEXT);
                assertThat(result.bodyWithheld()).isTrue();
            }

            @Test
            @DisplayName("Quotable content of an encrypted message is empty, never the sentence")
            void quotableContentIsEmptyForEncryptedMessage() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(protectionRepository.kindOf(MESSAGE_ID)).thenReturn(MessageProtection.SMIME_ENCRYPTED);
                // Lenient, as for the oversize placeholder: without it the sentence renders
                // as "" and the assertion could not fail.
                lenient()
                        .when(messageSource.getMessage(eq("mail.message.bodyEncryptedSmime"), any(), any(Locale.class)))
                        .thenReturn(SMIME_TEXT);

                assertThat(service.getOrFetchQuotableContent(MESSAGE_ID).html()).isEmpty();
                verify(folderExecutor, never()).executeReadOnly(anyLong(), any(), anyString(), any());
            }

            @Test
            @DisplayName("Quotable content is empty when the encryption is found on the server, never the sentence")
            void quotableContentIsEmptyWhenEncryptionFoundOnFetch() {
                when(messageRepository.findById(MESSAGE_ID)).thenReturn(Optional.of(createMessageEntity(null)));
                when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq(FOLDER_NAME), any()))
                        .thenReturn(new MailContentService.FetchedBody("", false, false, false,
                                MessageProtection.OPENPGP_ENCRYPTED));
                lenient().when(
                        messageSource.getMessage(eq("mail.message.bodyEncryptedOpenpgp"), any(), any(Locale.class)))
                        .thenReturn(OPENPGP_TEXT);

                assertThat(service.getOrFetchQuotableContent(MESSAGE_ID).html()).isEmpty();
                verify(protectionRepository).upsert(MESSAGE_ID, "OPENPGP_ENCRYPTED");
            }
        }
    }
}
