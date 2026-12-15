package org.voxrox.mailbackend.feature.mail.event;

/**
 * Something outside the sync asks for one cycle of a folder: the Inbox's IDLE
 * connection saw mail arrive (#971), or such a request found the folder's cycle
 * already running and is due once that cycle ends ({@code SyncLockManager}).
 * {@code MailSyncService} runs it.
 */
public record FolderCycleRequestedEvent(Long accountId, String folderName) {
}
