package org.voxrox.mailbackend.feature.mail.service;

import java.util.HashSet;
import java.util.Set;
import java.util.function.IntSupplier;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;

/**
 * The folders being emptied (#1078), and the one lock that the record of a
 * user's move out of a folder and the start of that folder's emptying take.
 * <p>
 * Emptying spares a message the user moved out of the folder
 * ({@code PendingServerMoveRepository.findUidsMovedOut}), but only a move it
 * can see. A move recorded while a share of the emptying runs, after that share
 * read the waiting moves, was expunged with the folder, and its dispatch then
 * found the UID gone and settled the move as carried out: the message the user
 * moved out was lost (found by the audit pass of 2026-12-07). So while a folder
 * is being emptied, a move out of it is refused instead, and the user moves the
 * message once the emptying has finished.
 * <p>
 * The check and the record happen under the lock that marks the folder, so
 * there is no gap between them: a move recorded before the emptying began is
 * committed by the time the mark is set, and its first share reads it; a move
 * after the mark is refused. A delete inside the folder is not held, since the
 * emptying does what it asks.
 * <p>
 * The other half is how long a record lives. The emptying knows a message the
 * user moved out by its record alone, so none is settled as brought back while
 * the folder is being emptied, which is checked under the same lock.
 * <p>
 * One lock for every account and folder. What it holds is the short local
 * transaction that records a move or settles refused ones, which SQLite
 * serialises with every other writer anyway.
 */
@Component
public class FolderEmptyingGuard {

    private record Key(Long accountId, String folderName) {
    }

    /* Guarded by this. */
    private final Set<Key> emptying = new HashSet<>();

    /**
     * Records the user's move of a message out of {@code folderName}, unless that
     * folder is being emptied: then the move is refused with a 409 and nothing is
     * recorded.
     */
    public synchronized void recordMoveOut(Long accountId, String folderName, Runnable record) {
        if (isBeingEmptied(accountId, folderName)) {
            throw beingEmptied(folderName);
        }
        record.run();
    }

    /**
     * Runs {@code settle}, which deletes records of refused moves out of
     * {@code folderName}, unless that folder is being emptied: then nothing runs,
     * and the folder's next sync settles them.
     *
     * @return what {@code settle} returned, or 0 when it did not run
     */
    synchronized int settleUnlessEmptying(Long accountId, String folderName, IntSupplier settle) {
        return isBeingEmptied(accountId, folderName) ? 0 : settle.getAsInt();
    }

    synchronized boolean isBeingEmptied(Long accountId, String folderName) {
        return emptying.contains(new Key(accountId, folderName));
    }

    /**
     * Marks the folder as being emptied, once every move out of it already being
     * recorded has committed. A folder already being emptied is refused with a 409,
     * so two emptyings of one folder never interleave their shares.
     */
    synchronized void begin(Long accountId, String folderName) {
        if (!emptying.add(new Key(accountId, folderName))) {
            throw beingEmptied(folderName);
        }
    }

    /** The emptying is over, however it ended. */
    synchronized void end(Long accountId, String folderName) {
        emptying.remove(new Key(accountId, folderName));
    }

    private static MailOperationException beingEmptied(String folderName) {
        return new MailOperationException(ErrorCode.FOLDER_BEING_EMPTIED, "Folder " + folderName + " is being emptied.",
                HttpStatus.CONFLICT, "error.folder.beingEmptied");
    }
}
