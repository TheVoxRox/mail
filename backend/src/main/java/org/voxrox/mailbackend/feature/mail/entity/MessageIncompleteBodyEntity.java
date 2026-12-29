package org.voxrox.mailbackend.feature.mail.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Says that the body stored for a message is not all of it (V9). A row exists
 * only for a message with such a body.
 *
 * <p>
 * Kept apart from {@link MessageEntity} on purpose, as
 * {@link MessageProtectionEntity} is and for its reasons. {@code messageId} is
 * the message's row id and a foreign key with {@code ON DELETE CASCADE}, so the
 * row goes with its message.
 */
@Entity
@Table(name = "message_incomplete_body")
public class MessageIncompleteBodyEntity {

    @Id
    @Column(name = "message_id")
    private Long messageId;

    // @callerless Hibernate instantiates it; the row is written by
    // MessageIncompleteBodyRepository.record, never built.
    protected MessageIncompleteBodyEntity() {
    }
}
