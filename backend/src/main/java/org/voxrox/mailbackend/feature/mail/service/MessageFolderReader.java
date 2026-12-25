package org.voxrox.mailbackend.feature.mail.service;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

/**
 * Opens the folder a stored message is in, to read something of that message
 * from the server while the user waits.
 * <p>
 * A read takes the folder's name from the message's row and then waits for a
 * connection. The user can rename folders meanwhile, and after two renames the
 * name belongs to another folder, whose message with the same UID would be read
 * as this one's (audit B1-33). So the row is asked again once the folder is
 * open, before anything is read from it, and the read starts over in the folder
 * the row names by then. Asking at that point is enough: a rename moves the
 * rows while it still holds the lane every rename needs, so before another
 * folder can take the name, and a folder that is open stays the same one under
 * whatever name it is given.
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
            try {
                return folderExecutor.executeReadOnly(accountId, folderListCache.laneToRead(accountId, opened), opened,
                        (folder, uidFolder) -> {
                            requireStillIn(opened, message.getId());
                            return action.apply(folder, uidFolder);
                        });
            } catch (ResourceNotFoundException e) {
                // Either the check above, or the server, which has no folder of the old name.
                Optional<String> current = messageRepository.findFolderNameById(message.getId());
                if (attempt == MAX_ATTEMPTS || current.isEmpty() || current.get().equals(opened)) {
                    throw e;
                }
                folderName = current.get();
                log.info("{} Folder {} was renamed while a message of it waited to be read; reading it from {}.",
                        LogCategory.IMAP, opened, folderName);
            }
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
