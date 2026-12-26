package org.voxrox.mailbackend.feature.mail.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Where a message asks its replies to go, when that is not simply its sender
 * (V8). A row exists only for a message with such a {@code Reply-To}.
 *
 * <p>
 * Kept apart from {@link MessageEntity} on purpose, as
 * {@link MessageProtectionEntity} is and for its reasons. {@code messageId} is
 * the message's row id and a foreign key with {@code ON DELETE CASCADE}, so the
 * row goes with its message.
 */
@Entity
@Table(name = "message_reply_to")
public class MessageReplyToEntity {

    @Id
    @Column(name = "message_id")
    private Long messageId;

    /** Bare addresses joined with {@code ", "}. */
    @Column(name = "addresses", nullable = false, columnDefinition = "TEXT")
    private String addresses;

    // @callerless Hibernate instantiates it; the row is written by
    // MessageReplyToRepository.upsert, never built.
    protected MessageReplyToEntity() {
    }

    public String getAddresses() {
        return addresses;
    }
}
