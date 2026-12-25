package org.voxrox.mailbackend.feature.mail.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.entity.ExpectedArrivalEntity;

/**
 * Messages the user moved into a folder whose new mail is announced; see
 * {@link ExpectedArrivalEntity}.
 */
@Repository
public interface ExpectedArrivalRepository extends JpaRepository<ExpectedArrivalEntity, Long> {

    /*
     * Reads the move recorded for the message a moment before, in the same
     * transaction (PendingServerMoveRepository.recordMove), while the message row
     * is still there. Records nothing when the target's stored role is not among
     * the given ones, which includes a folder never synced, or when the message has
     * no Message-ID to know it by. An upsert because a message that came back after
     * a refused move can be moved again, and its record keeps its id. SQLite's own
     * syntax, hence native.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO expected_arrivals (move_id, account_id, folder_name, message_id) "
            + "SELECT p.id, p.account_id, p.target_folder, m.message_id FROM messages m "
            + "JOIN pending_server_moves p ON p.account_id = m.account_id AND p.folder_name = m.folder_name "
            + "AND p.uid_validity = m.uid_validity AND p.uid = m.uid "
            + "JOIN folder_sync_state s ON s.account_id = p.account_id AND s.folder_name = p.target_folder "
            + "WHERE m.stable_id = :stableId AND m.message_id <> '' AND s.role IN (:roles) "
            + "ON CONFLICT (move_id) DO UPDATE SET folder_name = excluded.folder_name, "
            + "message_id = excluded.message_id", nativeQuery = true)
    int recordMovedIn(@Param("stableId") String stableId, @Param("roles") Collection<String> roles);

    @Query("SELECT e FROM ExpectedArrivalEntity e WHERE e.accountId = :accId AND e.folderName = :folder "
            + "ORDER BY e.moveId ASC")
    List<ExpectedArrivalEntity> findOfFolder(@Param("accId") Long accountId, @Param("folder") String folderName);

    /**
     * Those of {@link #findOfFolder} whose move the server has yet to answer. The
     * others have ended: the message is in the folder by now, or will not come.
     */
    @Query("SELECT e.moveId FROM ExpectedArrivalEntity e WHERE e.accountId = :accId AND e.folderName = :folder "
            + "AND EXISTS (SELECT 1 FROM PendingServerMoveEntity p WHERE p.id = e.moveId AND p.refused = false)")
    List<Long> findStillWaiting(@Param("accId") Long accountId, @Param("folder") String folderName);

    @Modifying
    @Transactional
    @Query("DELETE FROM ExpectedArrivalEntity e WHERE e.moveId IN :moveIds")
    int deleteMoves(@Param("moveIds") Collection<Long> moveIds);
}
