package org.voxrox.mailbackend.feature.mail.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;

/**
 * Moves and deletes the server has not carried out yet (#1063); see
 * {@link PendingServerMoveEntity}. A row is "waiting" until the server answers,
 * and "refused" once it has said no and the message is to come back.
 */
@Repository
public interface PendingServerMoveRepository extends JpaRepository<PendingServerMoveEntity, Long> {

    /*
     * The user's move or delete of one message, recorded from its row before the
     * row goes: called in the transaction that deletes it
     * (MessageService.deleteByUser), so neither happens without the other. The
     * flags of the row that wait for the server come along, the value where its
     * mark in pending_flag_writes is set and NULL elsewhere: the mark goes with the
     * row (ON DELETE CASCADE), and the move stores them before it moves the
     * message. Read in the same statement, so a click between the record and the
     * delete cannot fall through. An upsert because a message that came back after
     * a refusal can be moved again; the new action replaces the old one entirely.
     * SQLite's own syntax, hence native; the WHERE is what lets SQLite tell the
     * upsert clause from the join's ON in INSERT ... SELECT.
     *
     * One statement in two halves, RECORD_BEFORE_TARGET and RECORD_AFTER_TARGET,
     * with the target between them: a bound one for a move (recordMove), the
     * literal NULL for a delete inside the trash (recordPurge). A null is never
     * bound here. The AOT-generated repository the packaged sidecar runs
     * (spring.aot.enabled) binds a parameter without its type, and Hibernate then
     * asks the driver for the type of a null, which sqlite-jdbc cannot answer while
     * no parameter of the statement is bound yet; the target is the first. Every
     * delete inside the trash failed that way, and only in the packaged sidecar,
     * since the repository Spring Data builds at run time binds a null typed.
     */
    String RECORD_BEFORE_TARGET = "INSERT INTO pending_server_moves (account_id, folder_name, uid_validity, uid, "
            + "target_folder, waiting_seen, waiting_flagged, waiting_answered) "
            + "SELECT m.account_id, m.folder_name, m.uid_validity, m.uid, ";

    String RECORD_AFTER_TARGET = ", CASE WHEN p.seen_pending THEN m.seen END, "
            + "CASE WHEN p.flagged_pending THEN m.flagged END, CASE WHEN p.answered_pending THEN m.answered END "
            + "FROM messages m LEFT JOIN pending_flag_writes p ON p.message_id = m.id WHERE m.stable_id = :stableId "
            + "ON CONFLICT (account_id, folder_name, uid_validity, uid) DO UPDATE SET "
            + "target_folder = excluded.target_folder, refused = 0, copy_uid_validity = NULL, "
            + "copy_uid_next = NULL, waiting_seen = excluded.waiting_seen, "
            + "waiting_flagged = excluded.waiting_flagged, waiting_answered = excluded.waiting_answered";

    /** The user's move of one message to {@code targetFolder}; see above. */
    @Modifying
    @Transactional
    @Query(value = RECORD_BEFORE_TARGET + ":target" + RECORD_AFTER_TARGET, nativeQuery = true)
    void recordMove(@Param("stableId") String stableId, @Param("target") String targetFolder);

    /**
     * The user's delete of one message inside the trash, which expunges it: the
     * target is NULL. See above for why it is not {@link #recordMove} with a null.
     */
    @Modifying
    @Transactional
    @Query(value = RECORD_BEFORE_TARGET + "NULL" + RECORD_AFTER_TARGET, nativeQuery = true)
    void recordPurge(@Param("stableId") String stableId);

    /** Every waiting move out of the folder, oldest first. */
    @Query("SELECT p FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.refused = false ORDER BY p.id ASC")
    List<PendingServerMoveEntity> findWaiting(@Param("accId") Long accountId, @Param("folder") String folderName);

    /** The waiting move of one message: empty when there is none. */
    @Query("SELECT p FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.uid = :uid AND p.refused = false")
    List<PendingServerMoveEntity> findWaitingOfUid(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uid") long uid);

    @Query("SELECT COUNT(p) FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.refused = false")
    long countWaiting(@Param("accId") Long accountId, @Param("folder") String folderName);

    /** The folders of the account with a move waiting, for the account's pass. */
    @Query("SELECT DISTINCT p.folderName FROM PendingServerMoveEntity p WHERE p.accountId = :accId "
            + "AND p.refused = false ORDER BY p.folderName ASC")
    List<String> findFoldersWithWaiting(@Param("accId") Long accountId);

    /*
     * The download guard: which of these UIDs, fetched under this UIDVALIDITY,
     * belong to a message whose move waits. A refused one does not count, since
     * that message is meant to come back.
     */
    @Query("SELECT p.uid FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.uidValidity = :uidValidity AND p.refused = false AND p.uid IN :uids")
    List<Long> findWaitingUids(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uidValidity") long uidValidity, @Param("uids") List<Long> uids);

    /**
     * The refused moves out of the folder, whose messages its next sync downloads
     * back.
     */
    @Query("SELECT p.uid FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.uidValidity = :uidValidity AND p.refused = true ORDER BY p.uid ASC")
    List<Long> findRefusedUids(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uidValidity") long uidValidity);

    /**
     * The messages the user moved out of the folder that may still be in it on the
     * server: the move waits, or the server refused it and the folder's next sync
     * is to bring the message back. Emptying the folder leaves them alone. A delete
     * inside the folder is not among them, since emptying carries it out.
     */
    @Query("SELECT p.uid FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.uidValidity = :uidValidity AND p.targetFolder IS NOT NULL")
    List<Long> findUidsMovedOut(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uidValidity") long uidValidity);

    /*
     * The server said no. Kept, not deleted: a sync downloads the message back, and
     * only once it has its row again is this one deleted.
     */
    @Modifying
    @Transactional
    @Query("UPDATE PendingServerMoveEntity p SET p.refused = true WHERE p.id = :id")
    int markRefused(@Param("id") Long id);

    /*
     * The target's UIDVALIDITY and UIDNEXT before a COPY, written before the COPY
     * is sent: a copy it makes gets a UID at or above that UIDNEXT, which is what a
     * retry searches.
     */
    @Modifying
    @Transactional
    @Query("UPDATE PendingServerMoveEntity p SET p.copyUidValidity = :uidValidity, p.copyUidNext = :uidNext "
            + "WHERE p.id = :id")
    int recordCopyTarget(@Param("id") Long id, @Param("uidValidity") long uidValidity, @Param("uidNext") long uidNext);

    /*
     * Settled: carried out, no longer in the folder, or never to be carried out. A
     * statement of its own rather than deleteById, which loads the row first and
     * does not say whether another write already deleted it.
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM PendingServerMoveEntity p WHERE p.id = :id")
    int settle(@Param("id") Long id);

    /*
     * The deletes inside a folder that emptying it carried out (#1078): every
     * waiting one below the UID the emptying reached. A move out of the folder is
     * not among them, since the emptying leaves its message for the move, nor a
     * refused delete, whose message the folder's next sync looks for anyway.
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.uidValidity = :uidValidity AND p.uid < :uidBound AND p.targetFolder IS NULL "
            + "AND p.refused = false")
    int deleteWaitingPurgesBelow(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uidValidity") long uidValidity, @Param("uidBound") long uidBound);

    /*
     * The refused moves out of the folder whose messages are no longer on the
     * server: nothing is left for them to do.
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.refused = true AND p.uid IN :uids")
    int deleteRefused(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uids") List<Long> uids);

    /*
     * The refused moves out of the folder whose messages have their row back,
     * whichever download brought it. A record whose message is still missing here
     * stays: it is all that tells an emptying or a delete of the folder that the
     * user has not seen that message return (audit B1-31).
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.uidValidity = :uidValidity AND p.refused = true "
            + "AND EXISTS (SELECT 1 FROM MessageEntity m WHERE m.account.id = p.accountId "
            + "AND m.folderName = p.folderName AND m.uidValidity = p.uidValidity AND m.uid = p.uid)")
    int deleteRefusedWithRow(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uidValidity") long uidValidity);

    /*
     * Rows of the folder from before its UIDVALIDITY moved. Their UIDs name other
     * messages now, or none, so none of them can be carried out or brought back.
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.uidValidity <> :uidValidity")
    int deleteOfOtherUidValidity(@Param("accId") Long accountId, @Param("folder") String folderName,
            @Param("uidValidity") long uidValidity);

    /*
     * A folder the user renamed (#973): the moves out of it and the moves into it
     * name it. Two statements, since a move can have both ends renamed at once, a
     * folder and its subfolder.
     */
    @Modifying
    @Transactional
    @Query("UPDATE PendingServerMoveEntity p SET p.folderName = :newName "
            + "WHERE p.accountId = :accId AND p.folderName = :oldName")
    int renameSource(@Param("accId") Long accountId, @Param("oldName") String oldName,
            @Param("newName") String newName);

    @Modifying
    @Transactional
    @Query("UPDATE PendingServerMoveEntity p SET p.targetFolder = :newName "
            + "WHERE p.accountId = :accId AND p.targetFolder = :oldName")
    int renameTarget(@Param("accId") Long accountId, @Param("oldName") String oldName,
            @Param("newName") String newName);

    /*
     * The moves the server has yet to carry out that would lose their message or
     * their target with the folder: out of it to another, and into it.
     */
    @Query("SELECT COUNT(p) FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.refused = false "
            + "AND ((p.folderName = :folder AND p.targetFolder IS NOT NULL) OR p.targetFolder = :folder)")
    long countMovesTouching(@Param("accId") Long accountId, @Param("folder") String folderName);

    /*
     * The moves out of the folder the server refused. Their messages are in it on
     * the server, not on screen, and come back with its next sync. A refused delete
     * inside the folder is not among them: the user wanted that message gone.
     */
    @Query("SELECT COUNT(p) FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder "
            + "AND p.refused = true AND p.targetFolder IS NOT NULL")
    long countRefusedMovesOut(@Param("accId") Long accountId, @Param("folder") String folderName);

    /* The folder is gone from the server, and every message in it. */
    @Modifying
    @Transactional
    @Query("DELETE FROM PendingServerMoveEntity p WHERE p.accountId = :accId AND p.folderName = :folder")
    int deleteOfFolder(@Param("accId") Long accountId, @Param("folder") String folderName);
}
