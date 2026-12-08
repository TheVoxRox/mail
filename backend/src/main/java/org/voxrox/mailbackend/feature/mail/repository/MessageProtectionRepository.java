package org.voxrox.mailbackend.feature.mail.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;
import org.voxrox.mailbackend.feature.mail.entity.MessageProtectionEntity;

/**
 * How messages are signed or encrypted (V4); see
 * {@link MessageProtectionEntity}.
 */
@Repository
public interface MessageProtectionRepository extends JpaRepository<MessageProtectionEntity, Long> {

    /** {@link MessageProtection#NONE} for a message with no row. */
    default MessageProtection kindOf(Long messageId) {
        return findById(messageId).map(MessageProtectionEntity::getKind).orElse(MessageProtection.NONE);
    }

    /*
     * Written when the sync stores the message, in the batch's transaction
     * (MessageDownloader). An insert of its own rather than save(): the id is the
     * message's, assigned rather than generated, so save() would merge and read the
     * row before writing it. An upsert because the row may be there already, from
     * V4 or from a sync that stored the message before.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO message_protection (message_id, kind) VALUES (:messageId, :kind) "
            + "ON CONFLICT (message_id) DO UPDATE SET kind = excluded.kind", nativeQuery = true)
    void upsert(@Param("messageId") Long messageId, @Param("kind") String kind);
}
