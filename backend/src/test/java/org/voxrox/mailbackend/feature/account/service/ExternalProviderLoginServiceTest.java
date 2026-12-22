package org.voxrox.mailbackend.feature.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.voxrox.mailbackend.exception.AccountAlreadyExistsException;
import org.voxrox.mailbackend.exception.ProviderNotFoundException;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.entity.MailProviderEntity;
import org.voxrox.mailbackend.feature.account.entity.MailServerConfig;
import org.voxrox.mailbackend.feature.account.event.AccountRequiresReauthEvent;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.auth.dto.AuthType;
import org.voxrox.mailbackend.feature.auth.service.GoogleTokenService;
import org.voxrox.mailbackend.feature.auth.service.OAuth2TokenService;
import org.voxrox.mailbackend.feature.auth.service.OAuth2TokenServiceRegistry;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager;
import org.voxrox.mailbackend.util.AuditLogCapture;

/**
 * Unit tests for {@link ExternalProviderLoginService} — the OAuth2 provider
 * login provisioning split out of {@link AccountService}. Covers the two public
 * entry points driven by {@code OAuth2LoginService}:
 * {@code markRequiresReauthIfExists} (missing refresh token or mail scope) and
 * {@code processExternalProviderLogin} (account routing by external id / e-mail
 * / new account, credential rotation, reauth clear).
 *
 * <p>
 * The after-commit runtime-auth invalidation runs inline here: no transaction
 * synchronization is active in a plain unit invocation, so
 * {@code TransactionCallbacks.runAfterCommit} falls back to its inline path.
 */
@ExtendWith(MockitoExtension.class)
class ExternalProviderLoginServiceTest {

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
    private OAuth2TokenServiceRegistry oauth2TokenServiceRegistry;

    @Mock
    private OAuth2TokenService googleTokenService;

    @Mock
    private ImapConnectionManager imapConnectionManager;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @RegisterExtension
    final AuditLogCapture audit = new AuditLogCapture();

    private ExternalProviderLoginService service;

    @BeforeEach
    void setUp() {
        service = new ExternalProviderLoginService(accountRepository, providerService, credentialService,
                oauth2TokenServiceRegistry, imapConnectionManager, eventPublisher);
    }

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

    @Nested
    @DisplayName("markRequiresReauthIfExists")
    class MarkRequiresReauthIfExists {

        @Test
        void shouldSetRequiresReauthWhenAccountExistsAndNotAlreadyMarked() {
            AccountEntity account = createAccountEntity();
            account.setRequiresReauth(false);
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-1"))
                    .thenReturn(Optional.of(account));

            service.markRequiresReauthIfExists(GoogleTokenService.PROVIDER_NAME, "ext-1", "missing_refresh_token");

            assertThat(account.isRequiresReauth()).isTrue();
            verify(accountRepository).save(account);
            // Third writer of the flag, same consequence as the other two: the account
            // leaves findByActiveTrueAndRequiresReauthFalse, so its pooled connections
            // are dead weight and the listener closes them.
            verify(eventPublisher).publishEvent(new AccountRequiresReauthEvent(ACCOUNT_ID));
            audit.assertFailure("account_requires_reauth", "id=1 reason=missing_refresh_token");
        }

        @Test
        void shouldNotUpdateWhenAlreadyMarked() {
            AccountEntity account = createAccountEntity();
            account.setRequiresReauth(true);
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-1"))
                    .thenReturn(Optional.of(account));

            service.markRequiresReauthIfExists(GoogleTokenService.PROVIDER_NAME, "ext-1", "missing_scope");

            verify(accountRepository, never()).save(any());
            // Guarded on the transition, like the deactivation purge in AccountService:
            // an account already marked has nothing left in the pool to close.
            verifyNoInteractions(eventPublisher);
            audit.assertNone("account_requires_reauth");
        }

        /**
         * OAuth audit §4: the account was found by the address, so a rejected sign-in
         * of another identity — another provider's account with the same address, or an
         * OAuth attempt at an account still on a password — stopped that account
         * syncing. Only the account the signing-in identity owns is marked.
         */
        @Test
        @DisplayName("An account the identity does not own is not marked, whatever its address")
        void shouldNotMarkAnAccountTheIdentityDoesNotOwn() {
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-other"))
                    .thenReturn(Optional.empty());

            service.markRequiresReauthIfExists(GoogleTokenService.PROVIDER_NAME, "ext-other", "missing_refresh_token");

            verify(accountRepository, never()).findByEmail(any());
            verify(accountRepository, never()).save(any());
            verifyNoInteractions(eventPublisher);
        }
    }

    @Nested
    @DisplayName("processExternalProviderLogin")
    class ProcessExternalProviderLogin {

        @BeforeEach
        void stubRegistryForReauthCleanup() {
            // After saveCredentials, processExternalProviderLogin calls
            // oauth2TokenServiceRegistry.resolve(...).invalidate(id) to invalidate
            // the cached access token after re-login. lenient() — tests with
            // null/blank refresh tokens or a missing provider fail earlier than
            // this point.
            org.mockito.Mockito.lenient().when(oauth2TokenServiceRegistry.resolve(GoogleTokenService.PROVIDER_NAME))
                    .thenReturn(googleTokenService);
        }

        @Test
        void shouldThrowWhenRefreshTokenIsNull() {
            assertThatThrownBy(() -> service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL,
                    "Name", "ext-1", null)).isInstanceOf(IllegalStateException.class);
        }

        @Test
        void shouldThrowWhenRefreshTokenIsBlank() {
            assertThatThrownBy(() -> service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL,
                    "Name", "ext-1", "  ")).isInstanceOf(IllegalStateException.class);
        }

        /**
         * Neither the identity nor the address finds an account, so the sign-in creates
         * one; the repository gives it {@link #ACCOUNT_ID}.
         */
        private MailProviderEntity stubNoAccountYet() {
            MailProviderEntity provider = createProvider();
            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(provider);
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-1"))
                    .thenReturn(Optional.empty());
            when(accountRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());
            when(accountRepository.save(any(AccountEntity.class))).thenAnswer(inv -> {
                AccountEntity a = inv.getArgument(0);
                a.setId(ACCOUNT_ID);
                return a;
            });
            return provider;
        }

        /** The account the sign-in created, as it stands after the call. */
        private AccountEntity createdAccount() {
            ArgumentCaptor<AccountEntity> captor = ArgumentCaptor.forClass(AccountEntity.class);
            verify(accountRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
            return captor.getAllValues().get(0);
        }

        @Test
        @DisplayName("New account: copies server config from the template, otherwise NOT NULL constraint fails")
        void shouldCreateNewAccountWithCopiedServerConfig() {
            MailProviderEntity provider = stubNoAccountYet();

            service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL, "Test User", "ext-1",
                    "refresh-token-value");

            AccountEntity created = createdAccount();
            assertThat(created.getProvider()).isEqualTo(provider);
            // Account name is derived from the e-mail domain label, capitalised
            // (test@example.com -> "Example"), matching the wizard's client-side naming.
            assertThat(created.getAccountName()).isEqualTo("Example");
            assertThat(created.getImapConfig().getHost()).isEqualTo("imap.gmail.com");
            assertThat(created.getSmtpConfig().getHost()).isEqualTo("smtp.gmail.com");

            verify(credentialService).saveCredentials(any(AccountEntity.class), eq(EMAIL), eq("refresh-token-value"),
                    eq(AuthType.OAUTH2));
        }

        /**
         * The identity is what finds the account again: the next sign-in looks it up by
         * {@code (oauth2_provider, external_id)}, and so does
         * {@code markRequiresReauthIfExists}. An account created without it is found
         * next time by its address only, as a row a sign-in owns, and that sign-in is
         * refused with 409 (OAuth audit §2). {@code ExternalProviderLoginServiceIT}
         * runs that second sign-in against a real database.
         */
        @Test
        @DisplayName("New account: bound to the signing-in identity, provider and external id")
        void shouldBindTheNewAccountToTheSigningInIdentity() {
            stubNoAccountYet();

            service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL, "Test User", "ext-1",
                    "refresh-token-value");

            AccountEntity created = createdAccount();
            assertThat(created.getOauth2Provider()).isEqualTo(GoogleTokenService.PROVIDER_NAME);
            assertThat(created.getExternalId()).isEqualTo("ext-1");
            audit.assertSuccess("account_create", "id=1 auth=Gmail");
            audit.assertNowhere("ext-1");
        }

        @Test
        @DisplayName("No template for the registration -> ProviderNotFoundException, nothing written")
        void shouldRefuseWhenTheRegistrationHasNoTemplate() {
            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME))
                    .thenThrow(ProviderNotFoundException.byOAuth2Registration(GoogleTokenService.PROVIDER_NAME));

            assertThatThrownBy(() -> service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL,
                    "Test", "ext-1", "tok")).isInstanceOf(ProviderNotFoundException.class);

            verify(accountRepository, never()).save(any());
            verifyNoInteractions(credentialService);
        }

        @Test
        void shouldReuseExistingAccountFoundByExternalId() {
            AccountEntity existing = createAccountEntity();
            existing.setExternalId("ext-1");
            MailProviderEntity provider = createProvider();

            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(provider);
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-1"))
                    .thenReturn(Optional.of(existing));

            service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL, "New Name", "ext-1",
                    "new-token");

            verify(credentialService).saveCredentials(eq(existing), eq(EMAIL), eq("new-token"), eq(AuthType.OAUTH2));
        }

        @Test
        void shouldReuseExistingAccountFoundByEmail() {
            AccountEntity existing = createAccountEntity();
            MailProviderEntity provider = createProvider();

            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(provider);
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-new"))
                    .thenReturn(Optional.empty());
            when(accountRepository.findByEmail(EMAIL)).thenReturn(Optional.of(existing));

            service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL, "User Name", "ext-new",
                    "token");

            verify(credentialService).saveCredentials(eq(existing), eq(EMAIL), eq("token"), eq(AuthType.OAUTH2));
        }

        /**
         * OAuth audit §4, "The e-mail fallback crosses providers": the address is the
         * second lookup, and it used to take whatever row held it. A Microsoft account
         * whose sign-in name is a Gmail address then took over the Gmail account,
         * replacing its token. Only a row no sign-in owns yet — the upgrade from a
         * password — may be taken by its address.
         */
        @Test
        @DisplayName("An address held by another provider's sign-in is refused, not taken over")
        void shouldRefuseAnAddressBoundToAnotherProvider() {
            AccountEntity existing = createAccountEntity();
            existing.setOauth2Provider("microsoft");
            existing.setExternalId("ms-oid");
            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(createProvider());
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-new"))
                    .thenReturn(Optional.empty());
            when(accountRepository.findByEmail(EMAIL)).thenReturn(Optional.of(existing));

            assertThatThrownBy(() -> service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL,
                    "User Name", "ext-new", "token")).isInstanceOf(AccountAlreadyExistsException.class);

            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
            assertThat(existing.getOauth2Provider()).isEqualTo("microsoft");
            assertThat(existing.getExternalId()).isEqualTo("ms-oid");
        }

        /**
         * The same at one provider: Google's {@code sub} and Microsoft's {@code oid}
         * are the user's stable id, so another id is another person — a personal and a
         * work Microsoft account can share an address.
         */
        @Test
        @DisplayName("An address held by another identity at the same provider is refused too")
        void shouldRefuseAnAddressBoundToAnotherIdentityOfTheSameProvider() {
            AccountEntity existing = createAccountEntity();
            existing.setOauth2Provider(GoogleTokenService.PROVIDER_NAME);
            existing.setExternalId("ext-old");
            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(createProvider());
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-new"))
                    .thenReturn(Optional.empty());
            when(accountRepository.findByEmail(EMAIL)).thenReturn(Optional.of(existing));

            assertThatThrownBy(() -> service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL,
                    "User Name", "ext-new", "token")).isInstanceOf(AccountAlreadyExistsException.class);

            verify(credentialService, never()).saveCredentials(any(), any(), any(), any());
            assertThat(existing.getExternalId()).isEqualTo("ext-old");
        }

        @Test
        void shouldClearRequiresReauthOnReLogin() {
            AccountEntity existing = createAccountEntity();
            existing.setRequiresReauth(true);
            // What the refresh rejection that set the flag left behind; the accounts page
            // shows it until it is cleared.
            existing.setLastError("Google OAuth: the refresh token or OAuth client was rejected");
            existing.setLastErrorCode("OAUTH2_REFRESH_REJECTED");
            existing.setLastErrorArgs("{\"provider\":\"Google\"}");
            // Pre-set provider/externalId/displayName so syncExternalAccountMetadata
            // does not mark anything — save then runs only once for the reauth clear.
            existing.setOauth2Provider(GoogleTokenService.PROVIDER_NAME);
            existing.setExternalId("ext-1");
            existing.setDisplayName(DISPLAY_NAME);
            MailProviderEntity provider = createProvider();

            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(provider);
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-1"))
                    .thenReturn(Optional.of(existing));

            service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL, DISPLAY_NAME, "ext-1",
                    "new-refresh");

            assertThat(existing.isRequiresReauth()).isFalse();
            assertThat(existing.getLastError()).isNull();
            assertThat(existing.getLastErrorCode()).isNull();
            assertThat(existing.getLastErrorArgs()).isNull();
            verify(accountRepository).save(existing);
            audit.assertSuccess("account_reauth_cleared", "id=1");
        }

        /**
         * After a re-login the cached access token and the pooled IMAP store still
         * belong to the old refresh token, so both are dropped after the commit (OAuth
         * audit §2). Inline here: no transaction is active.
         */
        @Test
        @DisplayName("Re-login drops the cached access token and the pooled IMAP store")
        void shouldDropRuntimeAuthAfterReLogin() {
            AccountEntity existing = createAccountEntity();
            existing.setOauth2Provider(GoogleTokenService.PROVIDER_NAME);
            existing.setExternalId("ext-1");
            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(createProvider());
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-1"))
                    .thenReturn(Optional.of(existing));

            service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL, DISPLAY_NAME, "ext-1",
                    "new-refresh");

            verify(googleTokenService).invalidate(ACCOUNT_ID);
            verify(imapConnectionManager).removeConnection(ACCOUNT_ID);
        }

        @Test
        void shouldNotSaveExtraWhenRequiresReauthAlreadyFalse() {
            AccountEntity existing = createAccountEntity();
            existing.setRequiresReauth(false);
            existing.setOauth2Provider(GoogleTokenService.PROVIDER_NAME);
            existing.setExternalId("ext-1");
            existing.setDisplayName(DISPLAY_NAME);
            MailProviderEntity provider = createProvider();

            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(provider);
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-1"))
                    .thenReturn(Optional.of(existing));

            service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL, DISPLAY_NAME, "ext-1",
                    "token");

            verify(accountRepository, never()).save(any());
            audit.assertNone("account_reauth_cleared");
        }

        @Test
        void shouldSyncDisplayNameWhenChanged() {
            AccountEntity existing = createAccountEntity();
            existing.setExternalId("ext-1");
            existing.setDisplayName("Old Name");
            MailProviderEntity provider = createProvider();

            when(providerService.resolveOAuthProvider(GoogleTokenService.PROVIDER_NAME)).thenReturn(provider);
            when(accountRepository.findByOauth2ProviderAndExternalId(GoogleTokenService.PROVIDER_NAME, "ext-1"))
                    .thenReturn(Optional.of(existing));

            service.processExternalProviderLogin(GoogleTokenService.PROVIDER_NAME, EMAIL, "New Name", "ext-1", "token");

            assertThat(existing.getDisplayName()).isEqualTo("New Name");
            verify(accountRepository).save(existing);
        }
    }
}
