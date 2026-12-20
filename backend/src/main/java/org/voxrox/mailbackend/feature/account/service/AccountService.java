package org.voxrox.mailbackend.feature.account.service;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.exception.AccountAlreadyExistsException;
import org.voxrox.mailbackend.exception.AccountNotFoundException;
import org.voxrox.mailbackend.exception.ValidationException;
import org.voxrox.mailbackend.feature.account.dto.*;
import org.voxrox.mailbackend.feature.account.entity.*;
import org.voxrox.mailbackend.feature.account.mapper.AccountMapper;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.auth.dto.AuthType;
import org.voxrox.mailbackend.feature.auth.service.OAuth2TokenServiceRegistry;
import org.voxrox.mailbackend.feature.mail.service.FolderListCache;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.LogMasker;
import org.voxrox.mailbackend.util.TransactionCallbacks;

import module java.base;

@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);

    private final AccountRepository accountRepository;
    private final AccountProviderService providerService;
    private final AccountCredentialService credentialService;
    private final ImapConnectionManager imapConnectionManager;
    private final AccountMapper accountMapper;
    private final OAuth2TokenServiceRegistry oauth2TokenServiceRegistry;
    private final TransactionTemplate transactionTemplate;
    private final FolderListCache folderListCache;

    public AccountService(AccountRepository accountRepository, AccountProviderService providerService,
            AccountCredentialService credentialService, ImapConnectionManager imapConnectionManager,
            AccountMapper accountMapper, OAuth2TokenServiceRegistry oauth2TokenServiceRegistry,
            TransactionTemplate transactionTemplate, FolderListCache folderListCache) {
        this.accountRepository = accountRepository;
        this.providerService = providerService;
        this.credentialService = credentialService;
        this.imapConnectionManager = imapConnectionManager;
        this.accountMapper = accountMapper;
        this.oauth2TokenServiceRegistry = oauth2TokenServiceRegistry;
        this.transactionTemplate = transactionTemplate;
        this.folderListCache = folderListCache;
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> listAllAccounts() {
        log.debug("{} Listing all accounts.", LogCategory.ACCOUNT);
        return accountRepository.findAllWithDetails().stream().map(accountMapper::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public AccountResponse getAccountById(Long id) {
        log.debug("{} Loading account detail id={}", LogCategory.ACCOUNT, id);
        return accountMapper.toResponse(getAccountOrThrow(id));
    }

    @Transactional
    public AccountResponse createAccount(AccountCreateRequest request) {
        log.info("{} Creating new account: {}", LogCategory.ACCOUNT, request.accountName());

        if (accountRepository.existsByEmail(request.email())) {
            throw new AccountAlreadyExistsException(request.email());
        }

        AccountEntity account = new AccountEntity();
        account.setAccountName(request.accountName());
        account.setDisplayName(request.displayName());
        account.setEmail(request.email());
        account.setActive(true);

        applyServerConfig(account, request.providerId(), request.imap(), request.smtp());
        MailProviderEntity provider = account.getProvider();
        if (provider != null) {
            MailProviderCatalog.requirePasswordSignIn(provider);
        }

        account = accountRepository.save(account);
        credentialService.saveCredentials(account, request.username(), request.password(), AuthType.PASSWORD);

        AuditLog.success("account_create", LogMasker.maskEmail(account.getEmail()),
                "id=" + account.getId() + " auth=PASSWORD");
        return accountMapper.toResponse(account);
    }

    @Transactional
    public AccountResponse updateAccount(Long accountId, AccountUpdateRequest request) {
        log.info("{} Updating account id={}", LogCategory.ACCOUNT, accountId);
        AccountEntity account = getAccountOrThrow(accountId);

        ensureEmailNotTaken(account, request.email(), accountId);

        /*
         * The username lives on the credentials row, not on the account, so a change to
         * it is a credentials change of its own — the edit page sends one with an empty
         * password whenever the user corrects only the login name.
         */
        AccountCredentialEntity credentials = credentialService.getCredentials(accountId);
        boolean wouldRotateSecret = request.password() != null && !request.password().isBlank();
        boolean wouldChangeUsername = !Objects.equals(credentials.getUsername(), request.username());
        ensureCredentialsNotMutatedForOAuth2(accountId, credentials, wouldRotateSecret || wouldChangeUsername,
                LogMasker.maskEmail(account.getEmail()), "PUT");

        account.setAccountName(request.accountName());
        account.setDisplayName(request.displayName());
        account.setEmail(request.email());
        account.setSignature(request.signature());
        account.setSignatureAutoInsert(request.signatureAutoInsert());
        boolean wasActive = account.isActive();
        account.setActive(request.active());

        MailProviderEntity previousProvider = account.getProvider();
        Long previousProviderId = previousProvider != null ? previousProvider.getId() : null;
        /*
         * PUT = full replacement: the cross-field validator (@AssertTrue on the DTO)
         * already ensures that exactly one branch is populated — either providerId, or
         * a complete imap+smtp pair. Server config is overwritten either way.
         */
        applyServerConfig(account, request.providerId(), request.imap(), request.smtp());
        ensurePasswordTaken(credentials, account.getProvider(),
                !Objects.equals(previousProviderId, request.providerId()) || wouldRotateSecret || wouldChangeUsername);

        AccountEntity saved = accountRepository.save(account);

        /*
         * Password is optional in PUT semantics (see AccountUpdateRequest.password
         * javadoc): empty/null leaves the stored secret untouched. saveCredentials is
         * therefore for a new password only — given an empty one it would overwrite
         * encryptedPassword with "" and the user would silently lose access to the
         * PASSWORD account. A username change without a new password goes through
         * changeUsername, which keeps the secret. It used to go nowhere: the edit
         * answered 200 and the old username came back, while the page's connection
         * probe had just logged in with the new one and the stored secret.
         */
        if (wouldRotateSecret) {
            credentialService.saveCredentials(saved, request.username(), request.password(), AuthType.PASSWORD);
        } else if (wouldChangeUsername) {
            credentialService.changeUsername(saved, request.username());
        }

        /*
         * Deactivation is the one case where a pooled IMAP connection genuinely goes
         * idle. The scheduler reads findByActiveTrueAndRequiresReauthFalse, so a
         * deactivated account is never synced again, while its Store stays in the pool
         * — one per lane, for the life of the process. Everywhere else the pool is
         * exercised every mail.client.sync.interval (5m) and a connection the server
         * drops is replaced by the liveness probe in getConnectedStore on next use,
         * which is why this is a purge on a state change rather than an idle timeout.
         * Same treatment the delete path already gives it, and after commit for the
         * same reason: a purge waits on the per-account lock and must not hold the
         * single-writer SQLite transaction open.
         */
        if (wasActive && !saved.isActive()) {
            purgeConnectionsAfterCommit(accountId);
        }

        AuditLog.success("account_update", LogMasker.maskEmail(saved.getEmail()),
                "id=" + saved.getId() + " credentials_rotated=" + wouldRotateSecret);
        return accountMapper.toResponse(saved);
    }

    /**
     * Applies server config to the account based on the request. Called from create
     * / PUT.
     * <p>
     * If {@code providerId != null}, loads the template and <b>copies</b> its
     * IMAP/SMTP config into the account (denormalization) — runtime then reads
     * exclusively from the embedded columns and changing the template does not
     * disrupt existing accounts. If on the other hand {@code imap}/{@code smtp} is
     * supplied explicitly, the provider is cleared and the account keeps a custom
     * config. The cross-field validator in the DTO ensures XOR (exactly one
     * branch), so the {@code else} branch always has both settings non-null.
     */
    private void applyServerConfig(AccountEntity account, Long providerId, MailServerSettings imap,
            MailServerSettings smtp) {
        if (providerId != null) {
            MailProviderEntity provider = providerService.loadProviderById(providerId);
            account.setProvider(provider);
            account.setImapConfig(copyOf(provider.getImapConfig()));
            account.setSmtpConfig(copyOf(provider.getSmtpConfig()));
        } else {
            account.setProvider(null);
            account.setImapConfig(toEntity(imap));
            account.setSmtpConfig(toEntity(smtp));
        }
    }

    private static MailServerConfig copyOf(MailServerConfig src) {
        return new MailServerConfig(src.getHost(), src.getPort(), src.isUseSsl());
    }

    private static MailServerConfig toEntity(MailServerSettings dto) {
        return new MailServerConfig(dto.host(), dto.port(), dto.useSsl());
    }

    /**
     * Ensures {@code newEmail} is not taken by another account. Null-safe — if
     * {@code newEmail == null} (PATCH without email change) the helper is a no-op.
     * The unnecessary DB roundtrip is skipped when the email is unchanged (see
     * {@link #isEmailChanged}).
     */
    private void ensureEmailNotTaken(AccountEntity current, String newEmail, Long accountId) {
        if (newEmail == null) {
            return;
        }
        if (isEmailChanged(current.getEmail(), newEmail)
                && accountRepository.existsByEmailAndIdNot(newEmail, accountId)) {
            throw new AccountAlreadyExistsException(newEmail);
        }
    }

    /**
     * Prevents PUT/PATCH on an OAuth2 account from overwriting the encrypted
     * refresh token with a password (and switching {@code auth_type} to PASSWORD).
     * Without this guard, sending a PATCH with {@code username="x"} would be enough
     * for {@code saveCredentials} to set {@code encryptedPassword=null} (no
     * password in the request) and the type to PASSWORD — the OAuth2 integration
     * would be silently destroyed and the user would have to sign in again through
     * the provider login flow.
     * <p>
     * OAuth2 accounts are managed exclusively via
     * {@code /oauth2/authorization/{provider}} and the callback into
     * {@code processExternalProviderLogin}. CRUD on {@code /api/v1/accounts/{id}}
     * may only change metadata (account name, displayName, provider, active flag) —
     * credentials stay read-only. That includes the username. The sign-in writes
     * the address the provider vouched for into it, and every later sign-in writes
     * it again, while the IMAP and SMTP logins of an OAuth2 account present the
     * account address, not the username. A username stored from this form would
     * therefore be shown in Settings, used by nothing, and undone by the next
     * sign-in. The form sends the stored username back unchanged, so a metadata
     * edit passes; a differing one is refused rather than dropped, as it used to
     * be.
     */
    private void ensureCredentialsNotMutatedForOAuth2(Long accountId, AccountCredentialEntity existing,
            boolean wouldMutate, String maskedEmail, String via) {
        if (!wouldMutate) {
            return;
        }
        if (existing.getAuthType() == AuthType.OAUTH2) {
            /*
             * Subtle security event: someone (FE bug or malicious client) is attempting to
             * overwrite OAuth2 credentials via /api/v1/accounts CRUD. The client gets 400,
             * but we also want an append-only trail for post-mortems.
             */
            AuditLog.failure("oauth2_credentials_mutation_blocked", maskedEmail, "id=" + accountId + " via=" + via);
            throw new ValidationException(
                    "OAuth2 accounts cannot be updated by changing the password or username. "
                            + "Sign in with OAuth2 again to change credentials.",
                    "validation.account.oauth2CredentialsReadOnly");
        }
    }

    /**
     * Keeps a password account off a provider that takes no password (see
     * {@link MailProviderCatalog#requirePasswordSignIn}) when the edit moves it
     * there or changes how it signs in. An edit of anything else passes, so an
     * account that is on such a provider already can still be renamed or switched
     * off.
     */
    private static void ensurePasswordTaken(AccountCredentialEntity credentials, @Nullable MailProviderEntity provider,
            boolean signInChanges) {
        if (signInChanges && provider != null && credentials.getAuthType() == AuthType.PASSWORD) {
            MailProviderCatalog.requirePasswordSignIn(provider);
        }
    }

    /**
     * Deletes an account.
     *
     * <p>
     * Deliberately NOT one big {@code @Transactional} method: the best-effort
     * OAuth2 revoke at the provider is an HTTP call with full connect/read
     * timeouts, and holding the SQLite write transaction across it would stall
     * every other writer in the app whenever the provider is slow. The revoke runs
     * first with no transaction open (it must — revokeToken reads and decrypts the
     * credentials row this method is about to delete), then both deletes commit
     * atomically in a short {@link TransactionTemplate} block. A revoke followed by
     * a failed delete leaves an account that needs a fresh OAuth login — the same
     * outcome the previous revoke-inside-transaction code produced when the
     * transaction rolled back after the revoke had already reached the provider.
     */
    public void deleteAccount(Long accountId) {
        AccountEntity account = getAccountOrThrow(accountId);
        String maskedEmail = LogMasker.maskEmail(account.getEmail());

        log.info("{} START: Deleting account id={}. Cleaning up connections.", LogCategory.ACCOUNT, accountId);

        try {
            /*
             * Best-effort revoke at the OAuth2 provider before deleting credentials —
             * otherwise we would lose the encrypted refresh token. revokeToken has its own
             * try/catch (log.warn + AuditLog.failure), so a provider outage does not break
             * the delete.
             */
            AccountCredentialEntity creds = credentialService.getCredentials(accountId);
            if (creds.getAuthType() == AuthType.OAUTH2 && account.getOauth2Provider() != null) {
                oauth2TokenServiceRegistry.resolve(account.getOauth2Provider()).revokeToken(account);
            }

            transactionTemplate.executeWithoutResult(_ -> {
                credentialService.deleteCredentials(accountId);
                accountRepository.deleteById(accountId);

                purgeConnectionsAfterCommit(accountId);
            });

            log.info("{} DONE: Account id={} data removed from DB.", LogCategory.ACCOUNT, accountId);
            AuditLog.success("account_delete", maskedEmail, "id=" + accountId);
        } catch (RuntimeException e) {
            AuditLog.failure("account_delete", maskedEmail, "id=" + accountId + " " + e.getClass().getSimpleName());
            throw e;
        }
    }

    /**
     * Defers the IMAP connection cleanup until after the commit. purgeAccount waits
     * on the per-account connection lock, which a running sync cycle can hold for
     * minutes (a large folder fetch). Running that wait inside the transaction kept
     * the SQLite write transaction open the whole time — the single-writer DB then
     * blocks every other write in the application.
     *
     * <p>
     * Two callers since #430, and a racing sync ends differently for each. On
     * delete it simply fails on the missing account row, and its last_error UPDATE
     * matches no row (no-op). On deactivation the row is still there, so the cycle
     * runs to its end: the connection lock is taken per folder operation rather
     * than held for the cycle, which means a cycle started before the transition —
     * or merely queued, since MailSyncScheduler selects its accounts up front —
     * reconnects on its next folder and re-pools a Store this purge had just
     * closed. The cleanup is best-effort on that path by construction. Losing the
     * race costs exactly what it was closing: one idle Store per lane, until the
     * process ends.
     */
    private void purgeConnectionsAfterCommit(Long accountId) {
        TransactionCallbacks.runAfterCommit(() -> purgeConnectionsQuietly(accountId));
    }

    /**
     * A purge failure after the commit must not surface as an error of the
     * already-completed delete or deactivation — the orphaned connection dies with
     * the process at the latest ({@code @PreDestroy} shutdown in
     * ImapConnectionManager).
     */
    private void purgeConnectionsQuietly(Long accountId) {
        // Cached folder list of an account that was just deleted or switched
        // inactive is dead weight — drop it first, it cannot fail and must not
        // depend on the connection purge succeeding.
        folderListCache.invalidate(accountId);
        try {
            imapConnectionManager.purgeAccount(accountId);
        } catch (RuntimeException e) {
            log.warn("{} Connection cleanup for account {} failed: {}", LogCategory.ACCOUNT, accountId, e.getMessage());
        }
    }

    public AccountEntity getAccountOrThrow(Long accountId) {
        return accountRepository.findById(accountId).orElseThrow(() -> new AccountNotFoundException(accountId));
    }

    /**
     * Whether the account's servers file every message it sends over SMTP into its
     * Sent folder themselves, so the send must not append a copy of its own
     * (#1145). Decided by the provider template the account was set up from; an
     * account with its own server settings gets {@code false}
     * ({@link MailProviderCatalog#filesSentCopy}).
     */
    public boolean serverFilesSentCopy(Long accountId) {
        return accountRepository.findProviderName(accountId).map(MailProviderCatalog::filesSentCopy).orElse(false);
    }

    private static boolean isEmailChanged(String current, String next) {
        return current == null || !current.equalsIgnoreCase(next);
    }

}
