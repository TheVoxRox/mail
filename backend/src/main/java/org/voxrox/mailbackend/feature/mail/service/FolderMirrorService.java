package org.voxrox.mailbackend.feature.mail.service;

import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.repository.FolderSyncStateRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;

/**
 * The local copy of a folder the user renamed or deleted (#973): its messages,
 * its sync state and the moves that wait for the server, each of which names
 * the folder. One transaction for all of them, so no table is left with a name
 * the others no longer have.
 */
@Service
public class FolderMirrorService {

    private final MessageRepository messageRepository;
    private final FolderSyncStateRepository syncStateRepository;
    private final PendingServerMoveRepository pendingMoves;

    public FolderMirrorService(MessageRepository messageRepository, FolderSyncStateRepository syncStateRepository,
            PendingServerMoveRepository pendingMoves) {
        this.messageRepository = messageRepository;
        this.syncStateRepository = syncStateRepository;
        this.pendingMoves = pendingMoves;
    }

    /**
     * Moves the mirror of each folder to its new name, so the messages, their
     * bodies and the point the sync has reached are kept rather than downloaded
     * again. A mirror already under the new name is of a folder that is gone from
     * the server, since the server has just taken the name: it goes first.
     * <p>
     * The messages keep their stable id, although it was derived from the old name:
     * a message open in the client stays reachable, and a later message whose own
     * id would be the same gets one derived from its UID
     * ({@code MessageDownloader.disambiguateStableIds}). A server that gives the
     * renamed folder a new UIDVALIDITY makes its next sync start the mirror over,
     * as for any folder.
     *
     * @param newNames
     *            the new name by the old one: the folder and everything below it
     */
    @Transactional
    public void rename(Long accountId, Map<String, String> newNames) {
        newNames.forEach((oldName, newName) -> {
            forget(accountId, newName);
            messageRepository.renameFolder(accountId, oldName, newName);
            syncStateRepository.renameFolder(accountId, oldName, newName);
            pendingMoves.renameSource(accountId, oldName, newName);
            pendingMoves.renameTarget(accountId, oldName, newName);
        });
    }

    /** Drops the mirror of a folder that is gone from the server. */
    @Transactional
    public void forget(Long accountId, String folderName) {
        messageRepository.deleteByAccountIdAndFolderName(accountId, folderName);
        syncStateRepository.deleteByAccountIdAndFolderName(accountId, folderName);
        pendingMoves.deleteOfFolder(accountId, folderName);
    }
}
