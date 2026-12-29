package org.voxrox.mailbackend.feature.mail.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.entity.AwaitedAnswerEntity;

/**
 * Messages answered while no folder held them; see {@link AwaitedAnswerEntity}.
 */
@Repository
public interface AwaitedAnswerRepository extends JpaRepository<AwaitedAnswerEntity, String> {

    /*
     * An upsert, since a message can be answered twice before it is back. SQLite's
     * own syntax, hence native.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO awaited_answers (message_id, account_id, answered_at) "
            + "VALUES (:messageId, :accId, :now) "
            + "ON CONFLICT (message_id) DO UPDATE SET answered_at = excluded.answered_at", nativeQuery = true)
    void record(@Param("messageId") String messageId, @Param("accId") Long accountId, @Param("now") long now);

    @Query("SELECT a.messageId FROM AwaitedAnswerEntity a WHERE a.messageId IN :messageIds")
    List<String> findAwaited(@Param("messageIds") Collection<String> messageIds);

    @Modifying
    @Transactional
    @Query("DELETE FROM AwaitedAnswerEntity a WHERE a.messageId IN :messageIds")
    int deleteOf(@Param("messageIds") Collection<String> messageIds);

    @Modifying
    @Transactional
    @Query("DELETE FROM AwaitedAnswerEntity a WHERE a.answeredAt < :before")
    int deleteOlderThan(@Param("before") long before);
}
