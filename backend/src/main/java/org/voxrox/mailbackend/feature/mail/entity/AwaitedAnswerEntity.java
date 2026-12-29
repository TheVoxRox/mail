package org.voxrox.mailbackend.feature.mail.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A message a reply has gone out to while no folder here held it, because the
 * user had just moved or deleted it. The sync that downloads it again marks it
 * answered.
 *
 * <p>
 * Written and deleted only through {@code AwaitedAnswerRepository}.
 */
@Entity
@Table(name = "awaited_answers")
public class AwaitedAnswerEntity {

    @Id
    @Column(name = "message_id")
    private String messageId;

    /** The account the reply was sent from, with which the row goes. */
    @Column(name = "account_id", nullable = false)
    private Long accountId;

    /** Milliseconds since the epoch. */
    @Column(name = "answered_at", nullable = false)
    private long answeredAt;

    protected AwaitedAnswerEntity() {
    }
}
