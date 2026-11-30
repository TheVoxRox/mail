package org.voxrox.mailbackend.feature.mail.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Which flags of one message hold a value the user chose that the server has
 * not stored yet (#1063). The value itself is on the message row; this says
 * only that the server does not have it.
 *
 * <p>
 * Written and read only by the bulk queries of
 * {@code PendingFlagWriteRepository}, never through the persistence context:
 * the user's change sets a flag here in the same transaction as the value, a
 * server write clears it, and the sync's reconciliation does not overwrite a
 * flag that is set here. {@code messageId} is the message's row id and a
 * foreign key with {@code ON DELETE CASCADE} (V3), so the row goes with its
 * message.
 */
@Entity
@Table(name = "pending_flag_writes")
public class PendingFlagWriteEntity {

    @Id
    @Column(name = "message_id")
    private Long messageId;

    @Column(name = "seen_pending", nullable = false)
    private boolean seenPending;

    @Column(name = "flagged_pending", nullable = false)
    private boolean flaggedPending;

    @Column(name = "answered_pending", nullable = false)
    private boolean answeredPending;

    // @callerless Hibernate instantiates it; no code builds one.
    protected PendingFlagWriteEntity() {
    }

    public Long getMessageId() {
        return messageId;
    }

    public boolean isSeenPending() {
        return seenPending;
    }

    public boolean isFlaggedPending() {
        return flaggedPending;
    }

    public boolean isAnsweredPending() {
        return answeredPending;
    }
}
