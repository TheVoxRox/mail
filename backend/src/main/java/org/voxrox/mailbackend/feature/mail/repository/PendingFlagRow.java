package org.voxrox.mailbackend.feature.mail.repository;

import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;

/**
 * The flags of one message with a change the server has not stored yet (#1063):
 * each flag's local value from the message row, which is the one the user
 * chose, and from {@code pending_flag_writes} whether it still waits for the
 * server.
 *
 * <p>
 * {@code uidValidity} is the one the UID was fetched under: a UID names the
 * same message only while the folder keeps it (RFC 3501 §2.3.1.1), so a write
 * checks it before it stores anything.
 * <p>
 * A projection rather than {@code MessageEntity} for the reason the backfill
 * rows are: the entity carries the {@code @Lob} body, and a write to the server
 * needs only the UID and the flags.
 */
public record PendingFlagRow(Long uid, Long uidValidity, boolean seen, boolean seenPending, boolean flagged,
        boolean flaggedPending, boolean answered, boolean answeredPending) {

    /** Whether {@code flag} holds a value the server has not stored yet. */
    public boolean isPending(MessageFlag flag) {
        return switch (flag) {
            case SEEN -> seenPending;
            case FLAGGED -> flaggedPending;
            case ANSWERED -> answeredPending;
        };
    }

    /** The local value of {@code flag}, the one the server is to store. */
    public boolean value(MessageFlag flag) {
        return switch (flag) {
            case SEEN -> seen;
            case FLAGGED -> flagged;
            case ANSWERED -> answered;
        };
    }
}
