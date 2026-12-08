package org.voxrox.mailbackend.feature.mail.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;

/**
 * How one message is signed or encrypted (V4). A row exists only for a message
 * that is, so a message without one is {@link MessageProtection#NONE}.
 *
 * <p>
 * Kept apart from {@link MessageEntity} on purpose, as
 * {@code PendingFlagWriteEntity} is: a column added to {@code messages} would
 * sit behind the cached body, and no association links the two, so loading a
 * message never loads this. {@code messageId} is the message's row id and a
 * foreign key with {@code ON DELETE CASCADE}, so the row goes with its message.
 */
@Entity
@Table(name = "message_protection")
public class MessageProtectionEntity {

    @Id
    @Column(name = "message_id")
    private Long messageId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 32)
    private MessageProtection kind;

    // @callerless Hibernate instantiates it; the row is written by
    // MessageProtectionRepository.upsert, never built.
    protected MessageProtectionEntity() {
    }

    public MessageProtection getKind() {
        return kind;
    }
}
