package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.protocol.Status;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;

/**
 * What a folder holds on the server, asked with {@code STATUS} and without
 * opening it. The user confirms an action on a whole folder over these three
 * numbers, and the action compares them again before it runs: emptying (#1078)
 * and deleting a folder (#973).
 */
record ImapFolderStatus(int messageCount, long uidValidity, long uidNext) {

    private static final String[] ITEMS = {"MESSAGES", "UIDNEXT", "UIDVALIDITY"};

    /** The folder as the server knows it, or a 404 when it does not. */
    static IMAPFolder requireFolder(Store store, String folderName) throws MessagingException {
        Folder folder = store.getFolder(folderName);
        if (!folder.exists()) {
            throw new ResourceNotFoundException("Folder '" + folderName + "' was not found on the server.",
                    "error.folder.notFoundOnServer");
        }
        if (!(folder instanceof IMAPFolder imapFolder)) {
            throw new MailOperationException(ErrorCode.INTERNAL_ERROR,
                    "Folder " + folderName + " is not an IMAP folder.");
        }
        return imapFolder;
    }

    static ImapFolderStatus of(IMAPFolder folder) {
        String folderName = folder.getFullName();
        Status status;
        try {
            status = (Status) folder.doCommand(protocol -> protocol.status(folderName, ITEMS));
        } catch (MessagingException e) {
            throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR,
                    "STATUS of folder " + folderName + " failed", e);
        }
        // Angus leaves an item the server did not report at -1.
        if (status == null || status.total < 0 || status.uidnext <= 0 || status.uidvalidity <= 0) {
            throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR,
                    "The server did not report the message count, UIDNEXT and UIDVALIDITY of folder " + folderName
                            + ".");
        }
        return new ImapFolderStatus(status.total, status.uidvalidity, status.uidnext);
    }
}
