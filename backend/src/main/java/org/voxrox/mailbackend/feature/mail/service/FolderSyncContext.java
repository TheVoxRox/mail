package org.voxrox.mailbackend.feature.mail.service;

import java.util.concurrent.atomic.AtomicInteger;

import jakarta.mail.Folder;
import jakarta.mail.UIDFolder;

import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity;

/**
 * One folder's sync cycle: where it runs, and what it changed so far.
 *
 * @param changedMessages
 *            local rows the cycle changed without downloading them: flags
 *            another client set or cleared, and messages removed because the
 *            server no longer has them. Counted by {@link FlagSyncService} and
 *            published with the cycle's completion, so a client showing the
 *            folder learns that its copy is out of date even when nothing was
 *            downloaded.
 */
public record FolderSyncContext(AccountEntity account, String folderName, Folder folder, UIDFolder uidFolder,
        FolderSyncStateEntity syncState, AtomicInteger changedMessages) {

    /** A cycle that has changed nothing yet. */
    public FolderSyncContext(AccountEntity account, String folderName, Folder folder, UIDFolder uidFolder,
            FolderSyncStateEntity syncState) {
        this(account, folderName, folder, uidFolder, syncState, new AtomicInteger());
    }

    public Long getAccountId() {
        return account.getId();
    }
}
