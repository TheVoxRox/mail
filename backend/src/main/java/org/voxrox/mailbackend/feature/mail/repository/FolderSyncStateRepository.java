package org.voxrox.mailbackend.feature.mail.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity;

@Repository
public interface FolderSyncStateRepository extends JpaRepository<FolderSyncStateEntity, Long> {

    Optional<FolderSyncStateEntity> findByAccountIdAndFolderName(Long accountId, String folderName);

    /**
     * Every synced folder of the account with its detected role. The correspondent
     * backfill builds a name-to-role map from this once per account: it walks
     * messages, which carry {@code folder_name} but not the role, and a per-message
     * lookup would be one query per row.
     */
    List<FolderSyncStateEntity> findByAccountId(Long accountId);

    @Transactional
    void deleteByAccountIdAndFolderName(Long accountId, String folderName);

    /** The state of a folder the user renamed takes its new name (#973). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Transactional
    @Query("UPDATE FolderSyncStateEntity s SET s.folderName = :newName "
            + "WHERE s.account.id = :accId AND s.folderName = :oldName")
    int renameFolder(@Param("accId") Long accountId, @Param("oldName") String oldName,
            @Param("newName") String newName);

    /**
     * Technical folder names carrying {@code role} for the given account. Used
     * instead of hard-coded names when dealing with trash, sent, etc.
     *
     * <p>
     * A list, not an {@link Optional}: nothing constrains the role to be unique.
     * Without SPECIAL-USE, {@code FolderRole.fromNameFallback} takes each of
     * several names for the trash (see that method), so a mailbox holding both a
     * "Trash" and a "Deleted Items" legitimately produces two rows — with an
     * {@code Optional} return that threw
     * {@code IncorrectResultSizeDataAccessException} at every caller, including
     * read paths that merely need to know which folders to skip. Ordered by name so
     * the single-value caller ({@code ImapFolderService.findFolderNameByRole})
     * picks the same folder on every call.
     */
    @Query("SELECT f.folderName FROM FolderSyncStateEntity f "
            + "WHERE f.account.id = :accountId AND f.role = :role ORDER BY f.folderName ASC")
    List<String> findFolderNamesByRole(@Param("accountId") Long accountId, @Param("role") FolderRole role);

    /**
     * Sets one row's role and nothing else. A targeted UPDATE rather than a save of
     * the entity, like the {@code update*} methods below: a folder cycle running
     * alongside advances {@code lastKnownUid} with a targeted UPDATE that does not
     * bump {@code @Version}, and merging an entity loaded before it would write the
     * old value back without any conflict being raised.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE FolderSyncStateEntity s SET s.role = :role WHERE s.id = :id")
    void updateRole(@Param("id") Long id, @Param("role") FolderRole role);

    /**
     * For each account in {@code accountIds} returns the most recent
     * {@code lastSyncAt} across all its folders. A single aggregated SQL query —
     * independent of the number of accounts and folders. Used by
     * {@code SyncHealthIndicator}.
     * <p>
     * Result shape: {@code Object[]{ accountId (Long), maxLastSyncAt
     * (LocalDateTime) }}. Accounts that have no folder with a row where
     * {@code lastSyncAt != null} are absent from the result — the caller treats
     * them as "never synchronized".
     */
    @Query("SELECT s.account.id, MAX(s.lastSyncAt) FROM FolderSyncStateEntity s "
            + "WHERE s.account.id IN :accountIds AND s.lastSyncAt IS NOT NULL " + "GROUP BY s.account.id")
    List<Object[]> findMaxLastSyncAtByAccountIds(@Param("accountIds") Collection<Long> accountIds);

    /**
     * Targeted UPDATEs for fields that change incrementally within a single sync
     * cycle in independent transactions. Bypasses JPA merge() — that would fail on
     * a detached entity with an increasing DB version with
     * StaleObjectStateException. Cross-thread concurrency is handled by
     * {@code SyncLockManager} (per account), so the {@code @Version} guard is
     * unnecessary on these paths.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE FolderSyncStateEntity s SET s.lastKnownUid = :uid WHERE s.id = :id")
    void updateLastKnownUid(@Param("id") Long id, @Param("uid") Long lastKnownUid);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE FolderSyncStateEntity s SET s.uidValidity = :v WHERE s.id = :id")
    void updateUidValidity(@Param("id") Long id, @Param("v") Long uidValidity);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE FolderSyncStateEntity s SET s.lastSyncAt = :t WHERE s.id = :id")
    void updateLastSyncAt(@Param("id") Long id, @Param("t") LocalDateTime lastSyncAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE FolderSyncStateEntity s SET s.lastKnownModseq = :modseq WHERE s.id = :id")
    void updateLastKnownModseq(@Param("id") Long id, @Param("modseq") @Nullable Long modseq);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE FolderSyncStateEntity s SET s.lastKnownModseq = NULL "
            + "WHERE s.account.id = :accountId AND s.folderName = :folderName")
    void forgetModseqBaseline(@Param("accountId") Long accountId, @Param("folderName") String folderName);

    /**
     * Resets the folder after a server-side UIDValidity change: new UIDValidity,
     * and otherwise the state of a folder never synced — zero {@code lastKnownUid},
     * no MODSEQ baseline, no completed cycle. Atomic, a single UPDATE. The cycle is
     * what {@code MessageDownloader.takesInitialWindow} reads beside the uid, so
     * the rebuilt mirror's first download is its initial window and not mail that
     * has arrived.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE FolderSyncStateEntity s SET s.uidValidity = :v, s.lastKnownUid = 0, s.lastKnownModseq = NULL, "
            + "s.lastSyncAt = NULL WHERE s.id = :id")
    void resetForUidValidityChange(@Param("id") Long id, @Param("v") Long uidValidity);
}
