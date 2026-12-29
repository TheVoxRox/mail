package org.voxrox.mailbackend.feature.mail.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.entity.MessageIncompleteBodyEntity;

/**
 * Which stored bodies are not the whole message (V9); see
 * {@link MessageIncompleteBodyEntity}.
 */
@Repository
public interface MessageIncompleteBodyRepository extends JpaRepository<MessageIncompleteBodyEntity, Long> {

    /*
     * Written with the body, in its transaction (MessageContentPersister), and an
     * insert of its own rather than save() for the reason
     * MessageProtectionRepository.upsert gives.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO message_incomplete_body (message_id) VALUES (:messageId) "
            + "ON CONFLICT (message_id) DO NOTHING", nativeQuery = true)
    void record(@Param("messageId") Long messageId);
}
