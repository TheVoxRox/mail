package org.voxrox.mailbackend.feature.mail.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A message the user moved into a folder whose new mail is announced, which the
 * folder's sync has not met there yet. The sync downloads it as a new message,
 * and this is how it knows that the user put it there.
 *
 * <p>
 * Written only by {@code ExpectedArrivalRepository.recordMovedIn}, in the
 * transaction that records the move, and deleted only by
 * {@code ExpectedArrivals}.
 */
@Entity
@Table(name = "expected_arrivals")
public class ExpectedArrivalEntity {

    /** The id of the move's {@link PendingServerMoveEntity}, which it outlives. */
    @Id
    @Column(name = "move_id")
    private Long moveId;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    /** The folder the message was moved into. */
    @Column(name = "folder_name", nullable = false)
    private String folderName;

    @Column(name = "message_id", nullable = false)
    private String messageId;

    protected ExpectedArrivalEntity() {
    }

    /** For tests that stand in for a row the repository read. */
    public ExpectedArrivalEntity(Long moveId, Long accountId, String folderName, String messageId) {
        this.moveId = moveId;
        this.accountId = accountId;
        this.folderName = folderName;
        this.messageId = messageId;
    }

    public Long getMoveId() {
        return moveId;
    }

    public Long getAccountId() {
        return accountId;
    }

    public String getFolderName() {
        return folderName;
    }

    public String getMessageId() {
        return messageId;
    }
}
