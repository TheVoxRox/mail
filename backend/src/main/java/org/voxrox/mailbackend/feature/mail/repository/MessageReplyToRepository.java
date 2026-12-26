package org.voxrox.mailbackend.feature.mail.repository;

import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.entity.MessageReplyToEntity;

/**
 * Where messages ask their replies to go (V8); see
 * {@link MessageReplyToEntity}.
 */
@Repository
public interface MessageReplyToRepository extends JpaRepository<MessageReplyToEntity, Long> {

    /** {@code null} for a message with no row: a reply goes to its sender. */
    default @Nullable String addressesOf(Long messageId) {
        return findById(messageId).map(MessageReplyToEntity::getAddresses).orElse(null);
    }

    /*
     * Written when the sync stores the message, in the batch's transaction
     * (MessageDownloader), and an insert of its own rather than save() for the
     * reason MessageProtectionRepository.upsert gives.
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO message_reply_to (message_id, addresses) VALUES (:messageId, :addresses) "
            + "ON CONFLICT (message_id) DO UPDATE SET addresses = excluded.addresses", nativeQuery = true)
    void upsert(@Param("messageId") Long messageId, @Param("addresses") String addresses);
}
