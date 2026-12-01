package org.voxrox.mailbackend.feature.mail.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.entity.PendingFlagWriteEntity;

/**
 * Flag changes the server has not stored yet (#1063). A row exists only while
 * one of its message's flags waits; see {@link PendingFlagWriteEntity}.
 */
@Repository
public interface PendingFlagWriteRepository extends JpaRepository<PendingFlagWriteEntity, Long> {

    /*
     * The user's change: marks the flag of the message as waiting for the server.
     * Called in the transaction that writes the value to the message row
     * (MessageService.updateFlagByUser), so neither is written without the other.
     * An upsert because the message may already have another flag waiting. SQLite's
     * own syntax, hence native; the WHERE is what lets SQLite tell the upsert
     * clause from a join in INSERT ... SELECT.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO pending_flag_writes (message_id, seen_pending) "
            + "SELECT id, 1 FROM messages WHERE stable_id = :stableId "
            + "ON CONFLICT (message_id) DO UPDATE SET seen_pending = 1", nativeQuery = true)
    void markSeen(@Param("stableId") String stableId);

    @Modifying
    @Transactional
    @Query(value = "INSERT INTO pending_flag_writes (message_id, flagged_pending) "
            + "SELECT id, 1 FROM messages WHERE stable_id = :stableId "
            + "ON CONFLICT (message_id) DO UPDATE SET flagged_pending = 1", nativeQuery = true)
    void markFlagged(@Param("stableId") String stableId);

    @Modifying
    @Transactional
    @Query(value = "INSERT INTO pending_flag_writes (message_id, answered_pending) "
            + "SELECT id, 1 FROM messages WHERE stable_id = :stableId "
            + "ON CONFLICT (message_id) DO UPDATE SET answered_pending = 1", nativeQuery = true)
    void markAnswered(@Param("stableId") String stableId);

    String WAITING = "(p.seenPending = true OR p.flaggedPending = true OR p.answeredPending = true)";

    String PENDING_FLAG_ROW = "SELECT new org.voxrox.mailbackend.feature.mail.repository.PendingFlagRow("
            + "m.uid, m.uidValidity, m.seen, p.seenPending, m.flagged, p.flaggedPending, m.answered, "
            + "p.answeredPending) FROM PendingFlagWriteEntity p JOIN MessageEntity m ON m.id = p.messageId ";

    /** Every message of the folder with a flag the server has not stored. */
    @Query(PENDING_FLAG_ROW + "WHERE m.account.id = :accId AND m.folderName = :folder AND " + WAITING
            + " ORDER BY m.uid ASC")
    List<PendingFlagRow> findPending(@Param("accId") Long accountId, @Param("folder") String folderName);

    /** The same for one message: empty when none of its flags waits. */
    @Query(PENDING_FLAG_ROW + "WHERE m.account.id = :accId AND m.folderName = :folder AND m.uid = :uid AND " + WAITING)
    List<PendingFlagRow> findPendingOfUid(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uid") Long uid);

    /*
     * The same by the message's stable id, for a move or delete that is about to
     * remove the row and its mark with it
     * (MessageService.deleteTakingWaitingFlags).
     */
    @Query(PENDING_FLAG_ROW + "WHERE m.stableId = :stableId AND " + WAITING)
    List<PendingFlagRow> findPendingOfStableId(@Param("stableId") String stableId);

    @Query("SELECT COUNT(p) FROM PendingFlagWriteEntity p JOIN MessageEntity m ON m.id = p.messageId "
            + "WHERE m.account.id = :accId AND m.folderName = :folder AND " + WAITING)
    long countPending(@Param("accId") Long accountId, @Param("folder") String folderName);

    /*
     * The account's folders with a flag the server has not stored, for the folders
     * a scheduled pass does not cycle
     * (MailSyncService.replayPendingFlagsElsewhere).
     */
    @Query("SELECT DISTINCT m.folderName FROM PendingFlagWriteEntity p JOIN MessageEntity m ON m.id = p.messageId "
            + "WHERE m.account.id = :accId AND " + WAITING + " ORDER BY m.folderName ASC")
    List<String> findFoldersWithPending(@Param("accId") Long accountId);

    /*
     * The server stored, or refused, the value it was sent. Cleared only while the
     * message still holds that value: a click that changed it in the meantime has a
     * write of its own on the way, and clearing its mark would let the next
     * reconciliation undo it.
     */
    @Modifying
    @Transactional
    @Query("UPDATE PendingFlagWriteEntity p SET p.seenPending = false WHERE p.messageId IN ("
            + "SELECT m.id FROM MessageEntity m WHERE m.account.id = :accId AND m.folderName = :folder "
            + "AND m.uid IN :uids AND m.seen = :seen)")
    int clearSeen(@Param("accId") Long accountId, @Param("folder") String folderName, @Param("uids") List<Long> uids,
            @Param("seen") boolean seen);

    @Modifying
    @Transactional
    @Query("UPDATE PendingFlagWriteEntity p SET p.flaggedPending = false WHERE p.messageId IN ("
            + "SELECT m.id FROM MessageEntity m WHERE m.account.id = :accId AND m.folderName = :folder "
            + "AND m.uid IN :uids AND m.flagged = :flagged)")
    int clearFlagged(@Param("accId") Long accountId, @Param("folder") String folderName, @Param("uids") List<Long> uids,
            @Param("flagged") boolean flagged);

    @Modifying
    @Transactional
    @Query("UPDATE PendingFlagWriteEntity p SET p.answeredPending = false WHERE p.messageId IN ("
            + "SELECT m.id FROM MessageEntity m WHERE m.account.id = :accId AND m.folderName = :folder "
            + "AND m.uid IN :uids AND m.answered = :answered)")
    int clearAnswered(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uids") List<Long> uids, @Param("answered") boolean answered);

    /*
     * Rows with nothing left waiting. Its own statement after the clears, so a
     * click that marks a flag again in between keeps its row: the row then has a
     * flag set and is not matched.
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM PendingFlagWriteEntity p WHERE p.seenPending = false AND p.flaggedPending = false "
            + "AND p.answeredPending = false")
    int deleteSettled();

    /*
     * Nothing left to write for these messages: the server no longer has them in
     * the folder, or the folder takes no writes at all. The server's state is then
     * the only one there is, and the reconciliation may bring it.
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM PendingFlagWriteEntity p WHERE p.messageId IN (SELECT m.id FROM MessageEntity m "
            + "WHERE m.account.id = :accId AND m.folderName = :folder AND m.uid IN :uids)")
    int deleteForUids(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uids") List<Long> uids);
}
