package org.voxrox.mailbackend.feature.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.exception.AccountAlreadyExistsException;
import org.voxrox.mailbackend.exception.AccountNotFoundException;
import org.voxrox.mailbackend.exception.ProviderNotFoundException;
import org.voxrox.mailbackend.exception.ValidationException;
import org.voxrox.mailbackend.feature.account.dto.*;
import org.voxrox.mailbackend.feature.account.entity.*;
import org.voxrox.mailbackend.feature.account.mapper.AccountMapper;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.auth.dto.AuthType;
import org.voxrox.mailbackend.feature.auth.service.GoogleTokenService;
import org.voxrox.mailbackend.feature.auth.service.OAuth2TokenService;
import org.voxrox.mailbackend.feature.auth.service.OAuth2TokenServiceRegistry;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Unit tests for {@link AccountService}.
 *
 * With server-config denormalization onto the account we test two paths:
 * template (provider != null) — applyServerConfig copies host/port/SSL from
 * {@code mail_providers} into the account's embedded columns; custom (provider
 * == null) — embedded columns are populated directly from the request.
 *
 * Coverage: - listAllAccounts: empty list, multiple accounts - getAccountById:
 * found, missing - createAccount: provider, custom, non-existing providerId,
 * duplicate email - updateAccount: PUT from provider -> custom and back,
 * ProviderNotFound, missing account, duplicate email, password=null/blank
 * guard, username change without a password, OAuth2 credentials guard -
 * deleteAccount. The OAuth2 provider-login provisioning
 * (markRequiresReauthIfExists, processExternalProviderLogin) lives in
 * {@link ExternalProviderLoginService} and is covered by its own test.
 */
@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    private static final Long ACCOUNT_ID = 1L;
    private static final String EMAIL = "test@example.com";
    private static final String ACCOUNT_NAME = "Test Account";
    private static final String DISPLAY_NAME = "Test User";

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private AccountProviderService providerService;

    @Mock
    private AccountCredentialService credentialService;

    @Mock
    private ImapConnectionManager imapConnectionManager;

    @Mock
    private AccountMapper accountMapper;

    @Mock
    private OAuth2TokenServiceRegistry oauth2TokenServiceRegistry;

    @Mock
    private OAuth2TokenService googleTokenService;

    /*
     * Real TransactionTemplate over a mocked manager: the callback runs inline and
     * no transaction synchronization is active, so the after-commit helpers fall
     * back to their inline path — the same execution shape the plain-invocation
     * tests had before deleteAccount switched to TransactionTemplate.
     */
    @Mock
    private PlatformTransactionManager transactionManager;

    private AccountService service;

    private ListAppender<ILoggingEvent> auditAppender;
    private Logger auditLogger;

    @BeforeEach
    void setUp() {
        service = new AccountService(accountRepository, providerService, credentialService, imapConnectionManager,
                accountMapper, oauth2TokenServiceRegistry, new TransactionTemplate(transactionManager),
                new org.voxrox.mailbackend.feature.mail.service.FolderListCache());

        auditLogger = (Logger) LoggerFactory.getLogger("AUDIT");
        auditAppender = new ListAppender<>();
        auditAppender.start();
        auditLogger.addAppender(auditAppender);
    }

    @AfterEach
    void tearDown() {
        auditLogger.detachAppender(auditAppender);
    }

    // ---- helpers ----

    private AccountEntity createAccountEntity() {
        AccountEntity account = new AccountEntity();
        account.setId(ACCOUNT_ID);
        account.setAccountName(ACCOUNT_NAME);
        account.setEmail(EMAIL);
        account.setDisplayName(DISPLAY_NAME);
        account.setActive(true);
        account.setImapConfig(new MailServerConfig("imap.original.cz", 993, true));
        account.setSmtpConfig(new MailServerConfig("smtp.original.cz", 465, true));
        return account;
    }

    private MailProviderEntity createProvider() {
        MailProviderEntity provider = new MailProviderEntity();
        provider.setId(10L);
        provider.setName("Gmail");
        provider.setImapConfig(new MailServerConfig("imap.gmail.com", 993, true));
        provider.setSmtpConfig(new MailServerConfig("smtp.gmail.com", 465, true));
        return provider;
    }

    private MailServerSettings imapCustom() {
        return new MailServerSettings("imap.custom.cz", 143, false);
    }

    private MailServerSettings smtpCustom() {
        return new MailServerSettings("smtp.custom.cz", 587, false);
    }

    /** Stored credentials whose username is the "user" most requests here send. */
    private void stubExistingCredentials(AuthType authType) {
        stubExistingCredentials(authType, "user");
    }

    private void stubExistingCredentials(AuthType authType, String username) {
        AccountCredentialEntity creds = new AccountCredentialEntity();
        creds.setAuthType(authType);
        creds.setUsername(username);
        when(credentialService.getCredentials(ACCOUNT_ID)).thenReturn(creds);
    }

    private void assertAuditFailure(String action, String detailFragment) {
        var matches = auditAppender.list.stream().filter(e -> e.getLevel() == Level.WARN)
                .filter(e -> e.getFormattedMessage().contains("action=" + action))
                .filter(e -> e.getFormattedMessage().contains(detailFragment)).toList();
        assertThat(matches)
                .as("Expected exactly one audit FAILURE record for action=%s with '%s'", action, detailFragment)
                .hasSize(1);
    }

    private AccountResponse dummyResponse() {
        return new AccountResponse(ACCOUNT_ID, ACCOUNT_NAME, EMAIL, DISPLAY_NAME, 10L, "Gmail", "imap.gmail.com", 993,
                true, "smtp.gmail.com", 465, true, EMAIL, AuthType.PASSWORD, null, true, false, null, null);
    }

    @Nested
    @DisplayName("listAllAccounts")
    class ListAllAccounts {

        @Test
        void shouldReturnEmptyListWhenNoAccountsExist() {
            when(accountRepository.findAllWithDetails()).thenReturn(List.of());

            List<AccountResponse> result = service.listAllAccounts();

            assertThat(result).isEmpty();
        }

        @Test
        void shouldMapAllAccountsToResponse() {
            AccountEntity acc1 = createAccountEntity();
            AccountEntity acc2 = createAccountEntity();
            acc2.setId(2L);
            acc2.setEmail("other@example.com");

            AccountResponse resp1 = dummyResponse();
            AccountResponse resp2 = new AccountResponse(2L, ACCOUNT_NAME, "other@example.com", DISPLAY_NAME, 10L,
                    "Gmail", "imap.gmail.com", 993, true, "smtp.gmail.com", 465, true, "other@example.com",
                    AuthType.PASSWORD, null, true, false, null, null);

            when(accountRepository.findAllWithDetails()).thenReturn(List.of(acc1, acc2));
            when(accountMapper.toResponse(acc1)).thenReturn(resp1);
            when(accountMapper.toResponse(acc2)).thenReturn(resp2);

            List<AccountResponse> result = service.listAllAccounts();

            assertThat(result).containsExactly(resp1, resp2);
        }
    }

    @Nested
    @DisplayName("getAccountById")
    class GetAccountById {

        @Test
        void shouldReturnMappedResponseForExistingAccount() {
            AccountEntity account = createAccountEntity();
            AccountResponse expected = dummyResponse();

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));
            when(accountMapper.toResponse(account)).thenReturn(expected);

            AccountResponse result = service.getAccountById(ACCOUNT_ID);

            assertThat(result).isEqualTo(expected);
        }

        @Test
        void shouldThrowAccountNotFoundExceptionForMissingId() {
            when(accountRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.getAccountById(999L)).isInstanceOf(AccountNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("createAccount")
    class CreateAccount {

        @Test
        @DisplayName("with providerId — copies server config from the template into the account")
        void shouldCopyServerConfigFromProviderTemplate() {
            AccountCreateRequest request = new AccountCreateRequest(ACCOUNT_NAME, DISPLAY_NAME, EMAIL, 10L, null, null,
                    EMAIL, "secret123");

            MailProviderEntity provider = createProvider();

            when(providerService.loadProviderById(10L)).thenReturn(provider);
            when(accountRepository.save(any(AccountEntity.class))).thenAnswer(inv -> {
                AccountEntity saved = inv.getArgument(0);
                saved.setId(ACCOUNT_ID);
                return saved;
            });
            when(accountMapper.toResponse(any(AccountEntity.class))).thenReturn(dummyResponse());

            service.createAccount(request);

            ArgumentCaptor<AccountEntity> captor = ArgumentCaptor.forClass(AccountEntity.class);
            verify(accountRepository).save(captor.capture());
            AccountEntity saved = captor.getValue();
            assertThat(saved.getProvider()).isEqualTo(provider);
            // Denormalization: embedded config is a copy, not the same identity.
            assertThat(saved.getImapConfig().getHost()).isEqualTo("imap.gmail.com");
            assertThat(saved.getImapConfig().getPort()).isEqualTo(993);
            assertThat(saved.getSmtpConfig().getHost()).isEqualTo("smtp.gmail.com");
            assertThat(saved.getSmtpConfig().getPort()).isEqualTo(465);
            // It is really a copy and not a shared reference: a change on the
            // account must not affect the template.
            saved.getImapConfig().setHost("changed");
            assertThat(provider.getImapConfig().getHost()).isEqualTo("imap.gmail.com");

            verify(credentialService).saveCredentials(any(AccountEntity.class), eq(EMAIL), eq("secret123"),
                    eq(AuthType.PASSWORD));
        }

        @Test
        @DisplayName("with custom imap+smtp (no providerId) — provider stays null, config from the request")
        void shouldUseCustomConfigWhenNoProviderId() {
            AccountCreateRequest request = new AccountCreateRequest(ACCOUNT_NAME, DISPLAY_NAME, EMAIL, null,
                    imapCustom(), smtpCustom(), EMAIL, "secret123");

            when(accountRepository.save(any(AccountEntity.class))).thenAnswer(inv -> {
                AccountEntity saved = inv.getArgument(0);
                saved.setId(ACCOUNT_ID);
                return saved;
            });
            when(accountMapper.toResponse(any(AccountEntity.class))).thenReturn(dummyResponse());

            service.createAccount(request);

            ArgumentCaptor<AccountEntity> captor = ArgumentCaptor.forClass(AccountEntity.class);
            verify(accountRepository).save(captor.capture());
            AccountEntity saved = captor.getValue();
            assertThat(saved.getProvider()).isNull();
            assertThat(saved.getImapConfig().getHost()).isEqualTo("imap.custom.cz");
            assertThat(saved.getImapConfig().getPort()).isEqualTo(143);
            assertThat(saved.getImapConfig().isUseSsl()).isFalse();
            assertThat(saved.getSmtpConfig().getHost()).isEqualTo("smtp.custom.cz");
            assertThat(saved.getSmtpConfig().getPort()).isEqualTo(587);

            verify(providerService, never()).loadProviderById(anyLong());
        }

        @Test
        @DisplayName("non-existing providerId -> ProviderNotFoundException, no save")
        void shouldThrowWhenProviderIdMissing() {
            AccountCreateRequest request = new AccountCreateRequest(ACCOUNT_NAME, DISPLAY_NAME, EMAIL, 999L, null, null,
                    EMAIL, "secret");

            when(providerService.loadProviderById(999L)).thenThrow(ProviderNotFoundException.byId(999L));

            assertThatThrownBy(() -> service.createAccount(request)).isInstanceOf(ProviderNotFoundException.class);

            verify(accountRepository, never()).save(any());
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
        }

        @Test
        void shouldThrowAccountAlreadyExistsWhenEmailDuplicate() {
            AccountCreateRequest request = new AccountCreateRequest(ACCOUNT_NAME, DISPLAY_NAME, EMAIL, 10L, null, null,
                    EMAIL, "secret");

            when(accountRepository.existsByEmail(EMAIL)).thenReturn(true);

            assertThatThrownBy(() -> service.createAccount(request)).isInstanceOf(AccountAlreadyExistsException.class);

            verify(accountRepository, never()).save(any(AccountEntity.class));
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
        }

        @Test
        void shouldSetActiveToTrueByDefault() {
            AccountCreateRequest request = new AccountCreateRequest(ACCOUNT_NAME, null, EMAIL, 10L, null, null, EMAIL,
                    "pass");

            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(any(AccountEntity.class))).thenAnswer(inv -> {
                AccountEntity a = inv.getArgument(0);
                a.setId(ACCOUNT_ID);
                return a;
            });
            when(accountMapper.toResponse(any(AccountEntity.class))).thenReturn(dummyResponse());

            service.createAccount(request);

            ArgumentCaptor<AccountEntity> captor = ArgumentCaptor.forClass(AccountEntity.class);
            verify(accountRepository).save(captor.capture());
            assertThat(captor.getValue().isActive()).isTrue();
        }
    }

    @Nested
    @DisplayName("updateAccount")
    class UpdateAccount {

        @Test
        @DisplayName("PUT custom -> providerId: provider is set, config overwritten by a template copy")
        void putSwitchesFromCustomToProvider() {
            AccountEntity existing = createAccountEntity();
            existing.setProvider(null);
            existing.setImapConfig(new MailServerConfig("imap.old.cz", 143, false));
            existing.setSmtpConfig(new MailServerConfig("smtp.old.cz", 587, false));

            MailProviderEntity gmail = createProvider();

            AccountUpdateRequest request = new AccountUpdateRequest("Updated Name", "new@example.com", "New Display",
                    null, true, 10L, null, null, "newuser", "newpass", false);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(gmail);
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            assertThat(existing.getAccountName()).isEqualTo("Updated Name");
            assertThat(existing.getEmail()).isEqualTo("new@example.com");
            assertThat(existing.isActive()).isFalse();
            assertThat(existing.getProvider()).isEqualTo(gmail);
            assertThat(existing.getImapConfig().getHost()).isEqualTo("imap.gmail.com");
            assertThat(existing.getSmtpConfig().getHost()).isEqualTo("smtp.gmail.com");

            verify(credentialService).saveCredentials(existing, "newuser", "newpass", AuthType.PASSWORD);
        }

        @Test
        @DisplayName("PUT providerId -> custom: provider is cleared, config overwritten from the request")
        void putSwitchesFromProviderToCustom() {
            AccountEntity existing = createAccountEntity();
            existing.setProvider(createProvider());

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, null,
                    imapCustom(), smtpCustom(), "user", "pass", true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            assertThat(existing.getProvider()).isNull();
            assertThat(existing.getImapConfig().getHost()).isEqualTo("imap.custom.cz");
            assertThat(existing.getSmtpConfig().getHost()).isEqualTo("smtp.custom.cz");

            verify(providerService, never()).loadProviderById(anyLong());
        }

        @Test
        void shouldThrowProviderNotFoundExceptionForInvalidProviderId() {
            AccountEntity existing = createAccountEntity();

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 999L,
                    null, null, "user", "pass", true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(999L)).thenThrow(ProviderNotFoundException.byId(999L));

            assertThatThrownBy(() -> service.updateAccount(ACCOUNT_ID, request))
                    .isInstanceOf(ProviderNotFoundException.class);
        }

        @Test
        void shouldThrowAccountNotFoundExceptionForMissingAccount() {
            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, "user", "pass", true);

            when(accountRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.updateAccount(999L, request)).isInstanceOf(AccountNotFoundException.class);
        }

        @Test
        void shouldThrowAccountAlreadyExistsWhenEmailChangedToDuplicate() {
            AccountEntity existing = createAccountEntity();

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, "other@example.com", DISPLAY_NAME,
                    null, true, 10L, null, null, "user", "pass", true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            when(accountRepository.existsByEmailAndIdNot("other@example.com", ACCOUNT_ID)).thenReturn(true);

            assertThatThrownBy(() -> service.updateAccount(ACCOUNT_ID, request))
                    .isInstanceOf(AccountAlreadyExistsException.class);

            verify(accountRepository, never()).save(any(AccountEntity.class));
        }

        @Test
        void shouldNotCheckDuplicateWhenEmailUnchanged() {
            AccountEntity existing = createAccountEntity();

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME,
                    EMAIL.toUpperCase(java.util.Locale.ROOT), DISPLAY_NAME, null, true, 10L, null, null, "user", "pass",
                    true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            verify(accountRepository, never()).existsByEmailAndIdNot(any(), anyLong());
        }

        @Test
        @DisplayName("PUT with null password -> metadata updated, credentials untouched")
        void shouldNotSaveCredentialsWhenPasswordIsNull() {
            AccountEntity existing = createAccountEntity();

            AccountUpdateRequest request = new AccountUpdateRequest("Updated Name", "new@example.com", "New Display",
                    null, true, 10L, null, null, "user", null, false);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            assertThat(existing.getAccountName()).isEqualTo("Updated Name");
            assertThat(existing.getEmail()).isEqualTo("new@example.com");
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
            verify(credentialService, never()).changeUsername(any(), any());
        }

        @Test
        void shouldNotSaveCredentialsWhenPasswordIsBlank() {
            AccountEntity existing = createAccountEntity();

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, "user", "   ", true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
            verify(credentialService, never()).changeUsername(any(), any());
        }

        /*
         * The username lives on the credentials row. Before changeUsername existed,
         * this request answered 200 and stored nothing: saveCredentials, the only
         * writer of that row, ran only with a new password.
         */
        @Test
        @DisplayName("PUT with a changed username and no password -> username changed, secret left alone")
        void changedUsernameWithoutPasswordGoesToChangeUsername() {
            AccountEntity existing = createAccountEntity();

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, "jan.novak", null, true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD, "user");
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            verify(credentialService).changeUsername(existing, "jan.novak");
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
        }

        @Test
        @DisplayName("PUT persists the account signature (full replacement)")
        void shouldPersistSignatureOnUpdate() {
            AccountEntity existing = createAccountEntity();

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, "-- \nJan Novák",
                    true, 10L, null, null, "user", null, true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            assertThat(existing.getSignature()).isEqualTo("-- \nJan Novák");
        }

        @Test
        @DisplayName("PUT persists the signature auto-insert flag (full replacement)")
        void shouldPersistSignatureAutoInsertOnUpdate() {
            AccountEntity existing = createAccountEntity();

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, "-- \nJan",
                    false, 10L, null, null, "user", null, true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            assertThat(existing.isSignatureAutoInsert()).isFalse();
        }

        /*
         * Deactivation is the only way a pooled IMAP connection goes genuinely idle:
         * the scheduler reads findByActiveTrueAndRequiresReauthFalse, so nothing
         * touches that Store again while the process lives.
         */
        @Test
        @DisplayName("PUT that deactivates the account purges its pooled IMAP connections")
        void deactivationPurgesPooledConnections() {
            AccountEntity existing = createAccountEntity();
            existing.setActive(true);

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, "user", null, false);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            verify(imapConnectionManager).purgeAccount(ACCOUNT_ID);
        }

        @Test
        @DisplayName("PUT that leaves the account active keeps its connections pooled")
        void activeUpdateKeepsConnectionsPooled() {
            AccountEntity existing = createAccountEntity();
            existing.setActive(true);

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, "user", null, true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            verify(imapConnectionManager, never()).purgeAccount(anyLong());
        }

        /*
         * The guard is on the transition, not on the resulting state. An already
         * inactive account has no pooled connection left to purge — it was closed when
         * it was deactivated — and purging on every save of it would take the
         * per-account IMAP lock for nothing.
         */
        @Test
        @DisplayName("PUT on an already inactive account does not purge again")
        void repeatedInactiveUpdateDoesNotPurgeAgain() {
            AccountEntity existing = createAccountEntity();
            existing.setActive(false);

            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, "user", null, false);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            verify(imapConnectionManager, never()).purgeAccount(anyLong());
        }
    }

    @Nested
    @DisplayName("OAuth2CredentialsGuard")
    class OAuth2CredentialsGuard {

        @Test
        @DisplayName("PUT on an OAuth2 account with password -> ValidationException, no mutation")
        void putWithPasswordOnOAuth2RejectedWithValidationException() {
            AccountEntity existing = createAccountEntity();
            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, EMAIL, "stolenpassword", true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.OAUTH2, EMAIL);

            assertThatThrownBy(() -> service.updateAccount(ACCOUNT_ID, request)).isInstanceOf(ValidationException.class)
                    .hasMessageContaining("OAuth2");

            verify(accountRepository, never()).save(any(AccountEntity.class));
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());

            assertAuditFailure("oauth2_credentials_mutation_blocked", "via=PUT");
        }

        /*
         * An OAuth2 login presents the account address, and every sign-in writes the
         * username again, so a stored username edit would be shown, unused and later
         * undone. It used to be dropped without a word; now it is refused.
         */
        @Test
        @DisplayName("PUT on an OAuth2 account with a changed username -> ValidationException, no mutation")
        void putWithChangedUsernameOnOAuth2RejectedWithValidationException() {
            AccountEntity existing = createAccountEntity();
            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, "someone.else@example.com", null, true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.OAUTH2, EMAIL);

            assertThatThrownBy(() -> service.updateAccount(ACCOUNT_ID, request)).isInstanceOfSatisfying(
                    ValidationException.class,
                    e -> assertThat(e.getMessageKey()).isEqualTo("validation.account.oauth2CredentialsReadOnly"));

            verify(accountRepository, never()).save(any(AccountEntity.class));
            verify(credentialService, never()).changeUsername(any(), any());
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());

            assertAuditFailure("oauth2_credentials_mutation_blocked", "via=PUT");
        }

        @Test
        @DisplayName("PUT on an OAuth2 account without password and with its username -> passes (metadata only)")
        void putWithoutPasswordOnOAuth2Allowed() {
            AccountEntity existing = createAccountEntity();
            existing.setProvider(createProvider());
            AccountUpdateRequest request = new AccountUpdateRequest("Renamed", EMAIL, "New Display", null, true, 10L,
                    null, null, EMAIL, null, true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.OAUTH2, EMAIL);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            assertThat(existing.getAccountName()).isEqualTo("Renamed");
            assertThat(existing.getDisplayName()).isEqualTo("New Display");
            verify(credentialService, never()).changeUsername(any(), any());
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
        }

        /*
         * The service compares the username with the stored one to tell a credentials
         * change. Before the request stripped its text, a space pasted around the
         * unchanged username read as one: the PUT was refused, and the audit log
         * recorded a blocked credentials mutation that would have changed nothing.
         */
        @Test
        @DisplayName("PUT on an OAuth2 account with its username in whitespace -> passes, nothing blocked")
        void putWithUsernameInWhitespaceOnOAuth2Allowed() {
            AccountEntity existing = createAccountEntity();
            existing.setProvider(createProvider());
            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true, 10L,
                    null, null, " " + EMAIL + "\u00A0", null, true);

            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.OAUTH2, EMAIL);
            when(providerService.loadProviderById(10L)).thenReturn(createProvider());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            verify(credentialService, never()).changeUsername(any(), any());
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
            assertThat(auditAppender.list)
                    .noneMatch(e -> e.getFormattedMessage().contains("action=oauth2_credentials_mutation_blocked"));
        }

    }

    /*
     * Microsoft takes no password over IMAP (docs/DECISIONS.md). A password account
     * on it could only fail its first login, reported as a wrong password, so the
     * backend refuses one by name instead.
     */
    @Nested
    @DisplayName("PasswordSignInGuard")
    class PasswordSignInGuard {

        private static final Long MICROSOFT_ID = 30L;

        private MailProviderEntity microsoft() {
            MailProviderEntity provider = new MailProviderEntity();
            provider.setId(MICROSOFT_ID);
            provider.setName("Microsoft");
            provider.setImapConfig(new MailServerConfig("outlook.office365.com", 993, true));
            provider.setSmtpConfig(new MailServerConfig("smtp.office365.com", 587, false));
            return provider;
        }

        private void assertRefusedForMicrosoft(Throwable thrown) {
            assertThat(thrown).isInstanceOfSatisfying(ValidationException.class, e -> {
                assertThat(e.getMessageKey()).isEqualTo("validation.account.passwordNotAccepted");
                assertThat(e.getMessageArgs()).containsExactly("Microsoft");
            });
        }

        @Test
        @DisplayName("create on Microsoft -> ValidationException, nothing saved")
        void createOnMicrosoftRefused() {
            AccountCreateRequest request = new AccountCreateRequest(ACCOUNT_NAME, DISPLAY_NAME, EMAIL, MICROSOFT_ID,
                    null, null, EMAIL, "secret");
            when(providerService.loadProviderById(MICROSOFT_ID)).thenReturn(microsoft());

            assertRefusedForMicrosoft(catchThrowable(() -> service.createAccount(request)));

            verify(accountRepository, never()).save(any(AccountEntity.class));
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
        }

        @Test
        @DisplayName("PUT moving a password account onto Microsoft -> ValidationException, nothing saved")
        void putMovingPasswordAccountOntoMicrosoftRefused() {
            AccountEntity existing = createAccountEntity();
            existing.setProvider(null);
            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true,
                    MICROSOFT_ID, null, null, "user", null, true);
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(MICROSOFT_ID)).thenReturn(microsoft());

            assertRefusedForMicrosoft(catchThrowable(() -> service.updateAccount(ACCOUNT_ID, request)));

            verify(accountRepository, never()).save(any(AccountEntity.class));
            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
            verify(credentialService, never()).changeUsername(any(), any());
        }

        /*
         * Switching a failing account off is what a user does about it; refusing that
         * edit would leave the account failing and on.
         */
        @Test
        @DisplayName("PUT switching off a password account already on Microsoft -> passes")
        void putDeactivatingPasswordAccountOnMicrosoftAllowed() {
            AccountEntity existing = createAccountEntity();
            existing.setProvider(microsoft());
            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true,
                    MICROSOFT_ID, null, null, "user", null, false);
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(MICROSOFT_ID)).thenReturn(microsoft());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            assertThat(existing.isActive()).isFalse();
        }

        @Test
        @DisplayName("PUT with a new password for a password account on Microsoft -> ValidationException")
        void putNewPasswordOnMicrosoftRefused() {
            AccountEntity existing = createAccountEntity();
            existing.setProvider(microsoft());
            AccountUpdateRequest request = new AccountUpdateRequest(ACCOUNT_NAME, EMAIL, DISPLAY_NAME, null, true,
                    MICROSOFT_ID, null, null, "user", "app-password", true);
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.PASSWORD);
            when(providerService.loadProviderById(MICROSOFT_ID)).thenReturn(microsoft());

            assertRefusedForMicrosoft(catchThrowable(() -> service.updateAccount(ACCOUNT_ID, request)));

            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
        }

        @Test
        @DisplayName("PUT on an OAuth2 account on Microsoft (metadata only) -> passes")
        void putOnOAuth2MicrosoftAccountAllowed() {
            AccountEntity existing = createAccountEntity();
            existing.setProvider(microsoft());
            AccountUpdateRequest request = new AccountUpdateRequest("Renamed", EMAIL, DISPLAY_NAME, null, true,
                    MICROSOFT_ID, null, null, EMAIL, null, true);
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(existing));
            stubExistingCredentials(AuthType.OAUTH2, EMAIL);
            when(providerService.loadProviderById(MICROSOFT_ID)).thenReturn(microsoft());
            when(accountRepository.save(existing)).thenReturn(existing);
            when(accountMapper.toResponse(existing)).thenReturn(dummyResponse());

            service.updateAccount(ACCOUNT_ID, request);

            assertThat(existing.getAccountName()).isEqualTo("Renamed");
        }
    }

    @Nested
    @DisplayName("deleteAccount")
    class DeleteAccount {

        @Test
        @DisplayName("Deletes credentials and the account, then purges the connection (post-commit cleanup)")
        void shouldDeleteCredentialsAndAccountThenPurgeConnection() {
            AccountEntity account = createAccountEntity();
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));
            AccountCredentialEntity creds = new AccountCredentialEntity();
            creds.setAuthType(AuthType.PASSWORD);
            when(credentialService.getCredentials(ACCOUNT_ID)).thenReturn(creds);

            service.deleteAccount(ACCOUNT_ID);

            // The connection purge runs AFTER the DB delete (after the commit in
            // production) — purgeAccount can wait on the per-account IMAP lock
            // for a long time and must not hold the SQLite write transaction.
            var order = org.mockito.Mockito.inOrder(credentialService, accountRepository, imapConnectionManager);
            order.verify(credentialService).deleteCredentials(ACCOUNT_ID);
            order.verify(accountRepository).deleteById(ACCOUNT_ID);
            order.verify(imapConnectionManager).purgeAccount(ACCOUNT_ID);
            verify(oauth2TokenServiceRegistry, never()).resolve(org.mockito.ArgumentMatchers.anyString());
            verify(googleTokenService, never()).revokeToken(any());
        }

        @Test
        @DisplayName("OAuth2 account: revokeToken is resolved via the registry and called BEFORE deleteCredentials")
        void shouldRevokeOauthTokenBeforeDeletingCredentialsForOAuth2() {
            AccountEntity account = createAccountEntity();
            account.setOauth2Provider(GoogleTokenService.PROVIDER_NAME);
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));
            AccountCredentialEntity creds = new AccountCredentialEntity();
            creds.setAuthType(AuthType.OAUTH2);
            when(credentialService.getCredentials(ACCOUNT_ID)).thenReturn(creds);
            when(oauth2TokenServiceRegistry.resolve(GoogleTokenService.PROVIDER_NAME)).thenReturn(googleTokenService);

            service.deleteAccount(ACCOUNT_ID);

            var order = org.mockito.Mockito.inOrder(googleTokenService, credentialService, accountRepository,
                    imapConnectionManager);
            order.verify(googleTokenService).revokeToken(account);
            order.verify(credentialService).deleteCredentials(ACCOUNT_ID);
            order.verify(accountRepository).deleteById(ACCOUNT_ID);
            order.verify(imapConnectionManager).purgeAccount(ACCOUNT_ID);
        }

        @Test
        @DisplayName("Purge failure after the delete is swallowed — the account is already gone")
        void shouldSwallowPurgeFailureAfterDelete() {
            AccountEntity account = createAccountEntity();
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));
            AccountCredentialEntity creds = new AccountCredentialEntity();
            creds.setAuthType(AuthType.PASSWORD);
            when(credentialService.getCredentials(ACCOUNT_ID)).thenReturn(creds);
            doThrow(new RuntimeException("connection timeout")).when(imapConnectionManager).purgeAccount(ACCOUNT_ID);

            service.deleteAccount(ACCOUNT_ID);

            verify(credentialService).deleteCredentials(ACCOUNT_ID);
            verify(accountRepository).deleteById(ACCOUNT_ID);
        }

        @Test
        void shouldRethrowRuntimeExceptionAfterAuditFailure() {
            AccountEntity account = createAccountEntity();
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));
            AccountCredentialEntity creds = new AccountCredentialEntity();
            creds.setAuthType(AuthType.PASSWORD);
            when(credentialService.getCredentials(ACCOUNT_ID)).thenReturn(creds);
            doThrow(new RuntimeException("db locked")).when(credentialService).deleteCredentials(ACCOUNT_ID);

            assertThatThrownBy(() -> service.deleteAccount(ACCOUNT_ID)).isInstanceOf(RuntimeException.class)
                    .hasMessage("db locked");

            verify(accountRepository, never()).deleteById(anyLong());
            verify(imapConnectionManager, never()).purgeAccount(anyLong());
            verify(googleTokenService, never()).revokeToken(any());
        }

        @Test
        void shouldThrowAccountNotFoundExceptionForMissingAccount() {
            when(accountRepository.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.deleteAccount(999L)).isInstanceOf(AccountNotFoundException.class);
        }
    }

    @Nested
    @DisplayName("getAccountOrThrow")
    class GetAccountOrThrow {

        @Test
        void shouldReturnEntityWhenFound() {
            AccountEntity account = createAccountEntity();
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));

            AccountEntity result = service.getAccountOrThrow(ACCOUNT_ID);

            assertThat(result).isSameAs(account);
        }

        @Test
        void shouldThrowAccountNotFoundExceptionWhenMissing() {
            when(accountRepository.findById(42L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.getAccountOrThrow(42L)).isInstanceOf(AccountNotFoundException.class);
        }
    }

    /** #1145: whether the send appends its own copy to Sent. */
    @Nested
    @DisplayName("serverFilesSentCopy")
    class ServerFilesSentCopy {

        @Test
        @DisplayName("An account set up from a template that files the copy says so")
        void templateThatFilesTheCopy() {
            when(accountRepository.findProviderName(ACCOUNT_ID)).thenReturn(Optional.of("Microsoft"));

            assertThat(service.serverFilesSentCopy(ACCOUNT_ID)).isTrue();
        }

        @Test
        @DisplayName("An account with its own server settings does not, and keeps the appended copy")
        void accountWithItsOwnServers() {
            when(accountRepository.findProviderName(ACCOUNT_ID)).thenReturn(Optional.empty());

            assertThat(service.serverFilesSentCopy(ACCOUNT_ID)).isFalse();
        }
    }

}
