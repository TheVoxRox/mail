package org.voxrox.mailbackend.feature.mail.service;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

/**
 * Opens the folder a stored message is in, to read something of that message
 * from the server while the user waits.
 * <p>
 * A read takes the folder's name from the message's row and then waits for a
 * connection. The user can rename folders meanwhile, and after two renames the
 * name belongs to another folder, whose message with the same UID would be read
 * as this one's (audit B1-33). So two things are asked again once the folder is
 * open, before anything is read from it, and the read starts over when either
 * has changed:
 * <ul>
 * <li><b>The folder the row is in.</b> A rename moves the rows while it still
 * holds the lane every rename needs, so before another folder can take the
 * name.</li>
 * <li><b>The lane to read it on.</b> A name can be passed on and handed back
 * while the read waits, and the row then names the same folder as before. The
 * folder that was open in between is another one all the same, also when the
 * renames are long over and only this connection still shows the state between
 * them. A folder changed here meanwhile is read on the background lane
 * ({@link FolderListCache#laneToRead}), so a read that began on the other one
 * moves there: no rename can run beside it, and the connection is the one that
 * made the changes.</li>
 * </ul>
 * A folder that is open stays the same one under whatever name it is given.
 */
@Component
public class MessageFolderReader {

    private static final Logger log = LoggerFactory.getLogger(MessageFolderReader.class);

    /** Each further attempt takes another rename within the wait of the last. */
    static final int MAX_ATTEMPTS = 3;

    private final ImapFolderExecutor folderExecutor;
    private final MessageRepository messageRepository;
    private final FolderListCache folderListCache;

    public MessageFolderReader(ImapFolderExecutor folderExecutor, MessageRepository messageRepository,
            FolderListCache folderListCache) {
        this.folderExecutor = folderExecutor;
        this.messageRepository = messageRepository;
        this.folderListCache = folderListCache;
    }

    /**
     * Runs the action on the message's folder, opened read-only.
     *
     * @throws ResourceNotFoundException
     *             also when the message's row is gone by the time the folder is
     *             open
     */
    public <R> @Nullable R read(MessageEntity message, ImapFolderAction<R> action) {
        Long accountId = message.getAccount().getId();
        String folderName = message.getFolderName();
        for (int attempt = 1;; attempt++) {
            String opened = folderName;
            Lane lane = folderListCache.laneToRead(accountId, opened);
            try {
                return folderExecutor.executeReadOnly(accountId, lane, opened, (folder, uidFolder) -> {
                    requireStillIn(opened, message.getId());
                    requireUnchangedSince(lane, accountId, opened);
                    return action.apply(folder, uidFolder);
                });
            } catch (ResourceNotFoundException e) {
                // Either a check above, or the server, which has no folder of the old name.
                Optional<String> current = messageRepository.findFolderNameById(message.getId());
                if (attempt == MAX_ATTEMPTS || current.isEmpty()
                        || (current.get().equals(opened) && !changedSince(lane, accountId, opened))) {
                    throw e;
                }
                folderName = current.get();
                log.info("{} Folder {} was renamed while a message of it waited to be read; reading it from {}.",
                        LogCategory.IMAP, opened, folderName);
            }
        }
    }

    /** Whether the folder was made or renamed here since the lane was chosen. */
    private boolean changedSince(Lane lane, Long accountId, String opened) {
        return lane == Lane.INTERACTIVE && folderListCache.laneToRead(accountId, opened) == Lane.BACKGROUND;
    }

    private void requireUnchangedSince(Lane lane, Long accountId, String opened) {
        if (changedSince(lane, accountId, opened)) {
            throw new ResourceNotFoundException(
                    "Folder '" + opened + "' was renamed since the read of its message began.",
                    "error.folder.notFoundOnServer");
        }
    }

    private void requireStillIn(String opened, Long messageId) {
        String current = messageRepository.findFolderNameById(messageId).orElseThrow(
                () -> new ResourceNotFoundException("Message id=" + messageId + " is gone from the local copy.",
                        "error.message.notFound"));
        if (!current.equals(opened)) {
            throw new ResourceNotFoundException(
                    "Folder '" + opened + "' is another folder than when the read of its message began.",
                    "error.folder.notFoundOnServer");
        }
    }
}
