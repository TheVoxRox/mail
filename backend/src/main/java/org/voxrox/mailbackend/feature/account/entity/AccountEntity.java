package org.voxrox.mailbackend.feature.account.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;

import org.jspecify.annotations.Nullable;
import org.voxrox.mailbackend.util.LogMasker;
import org.voxrox.mailbackend.util.StoredText;

@Entity
@Table(name = "accounts")
public class AccountEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String accountName;
    private String email;
    private @Nullable String displayName;

    /**
     * Per-account outgoing signature inserted by the frontend into the compose body
     * (RFC 3676 {@code "-- "} block). Plain text and not secret, so an ordinary
     * column — no DPAPI sealing. {@code null} until the user sets one.
     */
    @Column(name = "signature")
    private @Nullable String signature;

    /**
     * When {@code true} (the default) the frontend auto-inserts {@link #signature}
     * into a brand-new message / mailto compose. Replies and forwards are never
     * auto-filled — the user inserts the signature there from the compose toolbar.
     * Existing accounts keep the historical always-on behaviour (V3 default 1).
     */
    @Column(name = "signature_auto_insert", nullable = false)
    private boolean signatureAutoInsert = true;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "provider_id")
    private @Nullable MailProviderEntity provider;

    @Embedded
    @AttributeOverrides({@AttributeOverride(name = "host", column = @Column(name = "imap_host")),
            @AttributeOverride(name = "port", column = @Column(name = "imap_port")),
            @AttributeOverride(name = "useSsl", column = @Column(name = "imap_ssl"))})
    private MailServerConfig imapConfig;

    @Embedded
    @AttributeOverrides({@AttributeOverride(name = "host", column = @Column(name = "smtp_host")),
            @AttributeOverride(name = "port", column = @Column(name = "smtp_port")),
            @AttributeOverride(name = "useSsl", column = @Column(name = "smtp_ssl"))})
    private MailServerConfig smtpConfig;

    private boolean active = true;

    /**
     * Set to true when the OAuth2 provider rejects the refresh token (revoke /
     * expiry / scope change). The account is then excluded from the scheduled sync
     * until a successful re-login resets the flag. This prevents repeatedly
     * hammering the provider /token endpoint with valid but server-rejected tokens.
     */
    @Column(name = "requires_reauth", nullable = false)
    private boolean requiresReauth = false;

    /**
     * RegistrationId of the OAuth2 provider ({@code "google"}, {@code "microsoft"},
     * …) or {@code null} for PASSWORD accounts. The value matches both the Spring
     * Security ClientRegistration ID and the key in
     * {@link org.voxrox.mailbackend.feature.auth.service.OAuth2TokenServiceRegistry}
     * — a single source of truth for provider routing.
     */
    @Column(name = "oauth2_provider")
    private String oauth2Provider;

    @Column(name = "external_id")
    private String externalId;

    @Column(name = "last_sync_at")
    private LocalDateTime lastSyncAt;

    @Column(name = "last_error")
    private @Nullable String lastError;

    @Column(name = "last_error_code")
    private @Nullable String lastErrorCode;

    @Column(name = "last_error_args")
    private @Nullable String lastErrorArgs;

    /*
     * The crash guard's three columns (V1__init.sql). Written only through
     * the @Modifying queries in AccountRepository, from SyncCrashGuard; see that
     * class for what each one means. Read-only here, so that is enforced: a save of
     * an entity loaded before one of those writes would otherwise put the value it
     * loaded back, and an insert leaves them to the column defaults.
     */
    @Column(name = "sync_started_at", insertable = false, updatable = false)
    private @Nullable LocalDateTime syncStartedAt;

    @Column(name = "sync_crashes", nullable = false, insertable = false, updatable = false)
    private int syncCrashes = 0;

    @Column(name = "sync_paused", nullable = false, insertable = false, updatable = false)
    private boolean syncPaused = false;

    /*
     * The Inbox watch's crash guard (V5__Idle_watch_crash_guard.sql), read-only
     * here for the same reason: written only through AccountRepository, from
     * IdleCrashGuard.
     */
    @Column(name = "idle_started_at", insertable = false, updatable = false)
    private @Nullable LocalDateTime idleStartedAt;

    @Column(name = "idle_crashes", nullable = false, insertable = false, updatable = false)
    private int idleCrashes = 0;

    @OneToOne(mappedBy = "account", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private AccountCredentialEntity credentials;

    public AccountEntity() {
        this.imapConfig = new MailServerConfig();
        this.smtpConfig = new MailServerConfig();
    }

    @Override
    public final boolean equals(Object o) {
        if (this == o)
            return true;
        if (!(o instanceof AccountEntity other))
            return false;
        return getId() != null && getId().equals(other.getId());
    }

    @Override
    public final int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "AccountEntity{" + "id=" + id + ", accountName='" + accountName + '\'' + ", email='"
                + LogMasker.maskEmail(email) + '\'' + ", displayName='" + displayName + '\'' + ", active=" + active
                + ", lastSyncAt=" + lastSyncAt + '}';
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getAccountName() {
        return accountName;
    }

    /**
     * Stored without surrounding whitespace ({@link StoredText#strip}). Required
     * (the requests validate it non-blank), so nothing is left blank to turn into
     * null; the rows stored before are cleaned by
     * {@code V2__Fold_keys_and_strip_text}.
     */
    public void setAccountName(String accountName) {
        this.accountName = StoredText.strip(accountName);
    }

    public String getEmail() {
        return email;
    }

    /**
     * As {@link #setAccountName}: a pasted address often carries a trailing space.
     */
    public void setEmail(String email) {
        this.email = StoredText.strip(email);
    }

    public @Nullable String getDisplayName() {
        return displayName;
    }

    /**
     * Stored stripped, a blank one as null ({@link StoredText}): the display name
     * goes into the From header of every message sent from the account, and a space
     * around it went out with them.
     */
    public void setDisplayName(@Nullable String displayName) {
        this.displayName = StoredText.stripToNull(displayName);
    }

    public @Nullable String getSignature() {
        return signature;
    }

    /**
     * Stored as a block ({@link StoredText#stripBlankLinesToNull}): without the
     * blank lines it starts with and the whitespace it ends with, a blank one as
     * null. The compose form adds the {@code "-- "} separator and the line breaks
     * around it itself, so those only added to them; the indentation of its first
     * line stays, as it lines up with the lines below.
     */
    public void setSignature(@Nullable String signature) {
        this.signature = StoredText.stripBlankLinesToNull(signature);
    }

    public boolean isSignatureAutoInsert() {
        return signatureAutoInsert;
    }

    public void setSignatureAutoInsert(boolean signatureAutoInsert) {
        this.signatureAutoInsert = signatureAutoInsert;
    }

    public @Nullable MailProviderEntity getProvider() {
        return provider;
    }

    public void setProvider(@Nullable MailProviderEntity provider) {
        this.provider = provider;
    }

    public MailServerConfig getImapConfig() {
        return imapConfig;
    }

    public void setImapConfig(MailServerConfig imapConfig) {
        this.imapConfig = imapConfig;
    }

    public MailServerConfig getSmtpConfig() {
        return smtpConfig;
    }

    public void setSmtpConfig(MailServerConfig smtpConfig) {
        this.smtpConfig = smtpConfig;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public boolean isRequiresReauth() {
        return requiresReauth;
    }

    public void setRequiresReauth(boolean requiresReauth) {
        this.requiresReauth = requiresReauth;
    }

    public String getOauth2Provider() {
        return oauth2Provider;
    }

    public void setOauth2Provider(String oauth2Provider) {
        this.oauth2Provider = oauth2Provider;
    }

    public String getExternalId() {
        return externalId;
    }

    public void setExternalId(String externalId) {
        this.externalId = externalId;
    }

    public LocalDateTime getLastSyncAt() {
        return lastSyncAt;
    }

    public void setLastSyncAt(LocalDateTime lastSyncAt) {
        this.lastSyncAt = lastSyncAt;
    }

    public @Nullable String getLastError() {
        return lastError;
    }

    public void setLastError(@Nullable String lastError) {
        this.lastError = lastError;
    }

    public @Nullable String getLastErrorCode() {
        return lastErrorCode;
    }

    public void setLastErrorCode(@Nullable String lastErrorCode) {
        this.lastErrorCode = lastErrorCode;
    }

    public @Nullable String getLastErrorArgs() {
        return lastErrorArgs;
    }

    public void setLastErrorArgs(@Nullable String lastErrorArgs) {
        this.lastErrorArgs = lastErrorArgs;
    }

    public @Nullable LocalDateTime getSyncStartedAt() {
        return syncStartedAt;
    }

    public int getSyncCrashes() {
        return syncCrashes;
    }

    public void setSyncCrashes(int syncCrashes) {
        this.syncCrashes = syncCrashes;
    }

    public boolean isSyncPaused() {
        return syncPaused;
    }

    public void setSyncPaused(boolean syncPaused) {
        this.syncPaused = syncPaused;
    }

    public @Nullable LocalDateTime getIdleStartedAt() {
        return idleStartedAt;
    }

    public int getIdleCrashes() {
        return idleCrashes;
    }

    public void setIdleCrashes(int idleCrashes) {
        this.idleCrashes = idleCrashes;
    }

    public AccountCredentialEntity getCredentials() {
        return credentials;
    }

    public void setCredentials(AccountCredentialEntity credentials) {
        this.credentials = credentials;
    }
}
