package org.voxrox.mailbackend.feature.mail.event;

import java.time.Instant;

/**
 * One folder's sync cycle finished.
 *
 * @param newMessagesCount
 *            every message the cycle downloaded into the folder, whatever it
 *            was: the first sync's window, a mirror of Sent, holes refilled
 *            inside the window. What changed in the local copy, so what the
 *            client has to reload.
 * @param arrivedMessagesCount
 *            the part of {@code newMessagesCount} that is mail which has just
 *            arrived for the user: downloaded above the folder's existing
 *            mirror, into a folder whose role delivers new mail
 *            ({@code FolderRole.deliversNewMail}), and not moved there by the
 *            user in this app ({@code ExpectedArrivals}). Zero for a first
 *            sync, and what the client may announce outside the app.
 * @param changedMessagesCount
 *            local rows the cycle changed without downloading them: flags set
 *            or cleared by another client, messages removed because the server
 *            no longer has them. Not news, but the client's copy of the folder
 *            is out of date all the same.
 */
public record MailSyncCompletedEvent(Long accountId, String folderName, int newMessagesCount, int arrivedMessagesCount,
        int changedMessagesCount, Instant timestamp) {

    /**
     * Whether the folder's local copy differs from what it was before the cycle.
     */
    public boolean changedLocalCopy() {
        return newMessagesCount > 0 || changedMessagesCount > 0;
    }
}
