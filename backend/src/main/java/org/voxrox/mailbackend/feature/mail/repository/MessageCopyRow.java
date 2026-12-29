package org.voxrox.mailbackend.feature.mail.repository;

/**
 * One stored copy of a message found by its Message-ID, with what marking it
 * answered needs: Gmail keeps the same message in Inbox and in All Mail, and
 * the user's accounts can each hold one.
 *
 * <p>
 * A projection rather than {@code MessageEntity}, which carries the
 * {@code @Lob} body.
 */
public record MessageCopyRow(String stableId, Long accountId, String folderName, boolean answered) {
}
