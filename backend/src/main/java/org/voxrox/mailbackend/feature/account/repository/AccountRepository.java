package org.voxrox.mailbackend.feature.account.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.account.AccountLastError;
import org.voxrox.mailbackend.feature.account.AccountLastErrorJson;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;

@Repository
public interface AccountRepository extends JpaRepository<AccountEntity, Long> {

    @Override
    @EntityGraph(attributePaths = {"credentials", "provider"})
    List<AccountEntity> findAll();

    default List<AccountEntity> findAllWithDetails() {
        return findAll();
    }

    @Transactional(readOnly = true)
    @EntityGraph(attributePaths = {"provider"})
    List<AccountEntity> findByActiveTrue();

    /**
     * Used by {@code MailSyncScheduler} — returns only accounts that make sense to
     * synchronize. Accounts with {@code requires_reauth=true} are in limbo after a
     * rejected OAuth refresh token and repeated sync would generate needless
     * traffic to the Google API and clutter the logs.
     */
    @Transactional(readOnly = true)
    @EntityGraph(attributePaths = {"provider"})
    List<AccountEntity> findByActiveTrueAndRequiresReauthFalse();

    /*
     * The three address lookups below ignore case without saying so in their names:
     * accounts.email is COLLATE NOCASE (V1__init.sql), and SQLite compares a column
     * with a bound value under the column's collation. A derived ...IgnoreCase
     * query would wrap both sides in upper() to the same effect.
     */
    @Transactional(readOnly = true)
    Optional<AccountEntity> findByEmail(String email);

    @Transactional(readOnly = true)
    boolean existsByEmail(String email);

    @Transactional(readOnly = true)
    boolean existsByEmailAndIdNot(String email, Long id);

    /**
     * Finds the account by the pair (oauth2_provider, external_id). The composite
     * key is required because identifiers across providers live in different
     * namespaces (Google {@code sub}, Microsoft {@code oid}, …) and could
     * hypothetically collide.
     */
    @Transactional(readOnly = true)
    @EntityGraph(attributePaths = {"provider"})
    Optional<AccountEntity> findByOauth2ProviderAndExternalId(String oauth2Provider, String externalId);

    /**
     * E-mail address of the account if it is flagged as requiring a new sign-in,
     * empty otherwise (flag clear, or no such account). One query answers both "is
     * it blocked" and "which account do we name in the error".
     */
    @Transactional(readOnly = true)
    @Query("SELECT a.email FROM AccountEntity a WHERE a.id = :id AND a.requiresReauth = true")
    Optional<String> findEmailIfRequiresReauth(@Param("id") Long id);

    /**
     * Name of the provider template the account was set up from, empty for an
     * account with its own server settings (or no such account). Read as a
     * projection because the provider is a lazy association and the send path that
     * asks runs outside any transaction.
     */
    @Transactional(readOnly = true)
    @Query("SELECT p.name FROM AccountEntity a JOIN a.provider p WHERE a.id = :id")
    Optional<String> findProviderName(@Param("id") Long id);

    /**
     * Standing error code of the account, read back after a sync pass to decide
     * whether the account's error state <em>changed</em>. The slot is written
     * through {@code @Modifying} queries that bypass the persistence context, so a
     * loaded {@link org.voxrox.mailbackend.feature.account.entity.AccountEntity}
     * still holds the pre-pass value — that is what makes the before/after
     * comparison possible without a version column.
     * <p>
     * An empty result means "no standing error" and, for a deleted account, the
     * same — both leave nothing to report, so the caller does not distinguish them.
     */
    @Transactional(readOnly = true)
    @Query("SELECT a.lastErrorCode FROM AccountEntity a WHERE a.id = :id")
    Optional<String> findLastErrorCode(@Param("id") Long id);

    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.lastError = :error, a.lastErrorCode = :code, "
            + "a.lastErrorArgs = :argsJson, a.lastSyncAt = :timestamp WHERE a.id = :id")
    void updateLastErrorFields(@Param("id") Long id, @Param("error") @Nullable String error,
            @Param("code") @Nullable String code, @Param("argsJson") @Nullable String argsJson,
            @Param("timestamp") LocalDateTime timestamp);

    default void updateLastError(Long id, @Nullable AccountLastError error, LocalDateTime timestamp) {
        if (error == null) {
            updateLastErrorFields(id, null, null, null, timestamp);
            return;
        }
        updateLastErrorFields(id, error.fallbackMessage(), error.code().name(),
                AccountLastErrorJson.write(error.args()), timestamp);
    }

    default void clearLastError(Long id, LocalDateTime timestamp) {
        updateLastErrorFields(id, null, null, null, timestamp);
    }

    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.lastError = :error, a.lastErrorCode = :code, "
            + "a.lastErrorArgs = :argsJson, a.lastSyncAt = :timestamp WHERE a.id = :id AND a.requiresReauth = false")
    void updateLastErrorFieldsUnlessReauth(@Param("id") Long id, @Param("error") String error,
            @Param("code") String code, @Param("argsJson") @Nullable String argsJson,
            @Param("timestamp") LocalDateTime timestamp);

    /**
     * Records a sync failure, unless the account is flagged for a new sign-in. The
     * code that raises that flag writes the error that says why in the same breath
     * — {@code OAUTH2_IMAP_ACCESS_DENIED} or {@code OAUTH2_REFRESH_REJECTED}, both
     * telling the user to sign in again — and every sync of the account fails from
     * then on <em>because</em> of the flag, with nothing in its own failure that
     * says so. Recorded unconditionally, that failure overwrote the reason: on
     * 2026-11-29 an Outlook account read "folder sync failed: unexpected error, the
     * details are in the app's log" instead of the instruction to sign in.
     * <p>
     * One conditional UPDATE rather than a read and a write, so a flag raised
     * between the two cannot be overwritten either. The re-login that clears the
     * flag clears the error with it (ExternalProviderLoginService), so nothing is
     * left to keep.
     */
    default void updateLastErrorUnlessReauth(Long id, AccountLastError error, LocalDateTime timestamp) {
        updateLastErrorFieldsUnlessReauth(id, error.fallbackMessage(), error.code().name(),
                AccountLastErrorJson.write(error.args()), timestamp);
    }

    /**
     * Clears {@code last_error} only when the standing error carries one of the
     * given codes. The slot is account-scoped and shared between the sync and the
     * send/draft pipelines — a successful SEND may clear a previous send failure,
     * but must not erase an unrelated standing SYNC error (the same masking class
     * as the per-folder clear fixed in {@code MailSyncService}). Unlike
     * {@link #clearLastError} this deliberately does not touch
     * {@code last_sync_at}: sending is not a sync.
     */
    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.lastError = null, a.lastErrorCode = null, a.lastErrorArgs = null "
            + "WHERE a.id = :id AND a.lastErrorCode IN :codes")
    void clearLastErrorIfCodeIn(@Param("id") Long id, @Param("codes") Collection<String> codes);

    /*
     * The crash guard's writes (SyncCrashGuard), and the only ones its columns
     * take: AccountEntity maps them read-only, so a save of a loaded entity cannot
     * write a stale marker or count back over these.
     */

    /** Accounts a previous backend process left with a sync running. */
    @Transactional(readOnly = true)
    List<AccountEntity> findBySyncStartedAtIsNotNull();

    @Transactional(readOnly = true)
    @Query("SELECT a.syncPaused FROM AccountEntity a WHERE a.id = :id")
    Optional<Boolean> isSyncPaused(@Param("id") Long id);

    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.syncStartedAt = :now WHERE a.id = :id")
    void markSyncStarted(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * No sync of the account is running any more: the last one in this process
     * ended, or the previous process ended during one the guard does not count.
     */
    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.syncStartedAt = null WHERE a.id = :id")
    void clearSyncStarted(@Param("id") Long id);

    /** A whole pass over the account's folders ended inside the process. */
    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.syncCrashes = 0 WHERE a.id = :id")
    void clearSyncCrashes(@Param("id") Long id);

    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.syncStartedAt = null, a.syncCrashes = :crashes, a.syncPaused = :paused "
            + "WHERE a.id = :id")
    void recordSyncCrash(@Param("id") Long id, @Param("crashes") int crashes, @Param("paused") boolean paused);

    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.syncPaused = false, a.syncCrashes = :crashes WHERE a.id = :id")
    void resumeSync(@Param("id") Long id, @Param("crashes") int crashes);

    /*
     * The Inbox watch's crash guard (IdleCrashGuard), the same way: the only writes
     * its two columns take.
     */

    /** Accounts a previous backend process left with an Inbox watch running. */
    @Transactional(readOnly = true)
    List<AccountEntity> findByIdleStartedAtIsNotNull();

    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.idleStartedAt = :now WHERE a.id = :id")
    void markIdleStarted(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.idleStartedAt = null WHERE a.id = :id")
    void clearIdleStarted(@Param("id") Long id);

    /** A watch of the account's Inbox saw its connection work. */
    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.idleCrashes = 0 WHERE a.id = :id AND a.idleCrashes > 0")
    void clearIdleCrashes(@Param("id") Long id);

    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.idleStartedAt = null, a.idleCrashes = :crashes WHERE a.id = :id")
    void recordIdleCrash(@Param("id") Long id, @Param("crashes") int crashes);

    /**
     * Every account's watch starts afresh: the backend was started, not restarted
     * after a crash.
     *
     * @return the accounts that had a marker or a count to clear
     */
    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.idleStartedAt = null, a.idleCrashes = 0 "
            + "WHERE a.idleStartedAt IS NOT NULL OR a.idleCrashes > 0")
    int resetIdleCrashGuard();

    /**
     * Atomic update of the reauth flag — written from async threads (token refresh
     * failure handler), so we avoid loading the entity.
     */
    @Modifying
    @Transactional
    @Query("UPDATE AccountEntity a SET a.requiresReauth = :value WHERE a.id = :id")
    void updateRequiresReauth(@Param("id") Long id, @Param("value") boolean value);
}
