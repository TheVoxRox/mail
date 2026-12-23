package org.voxrox.mailbackend.feature.mail.service;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;

/**
 * Whether the user can know that the server refused a move they made.
 * <p>
 * The app shows a move as done at once, and nothing says so when the server
 * then refuses it: the message comes back to its folder with a later sync,
 * wherever in the list that is. Emptying that folder deleted the message for
 * good, together with what the user did throw away (audit B1-31). So the record
 * of a refused move is kept past the message's return, and an emptying of the
 * folder leaves the message where it is, once: it then stands alone in the
 * folder the user emptied, which is what tells them. The next emptying takes
 * it. A delete of the folder is refused with an answer that says so, and goes
 * through once the message is back.
 * <p>
 * What has been told lives in memory. After a restart a message is left behind
 * once more, which errs on the side of keeping it.
 */
@Component
public class RefusedMoves {

    private final PendingServerMoveRepository pendingMoves;

    /**
     * Ids of the records the user has been told of, by a folder left with them or
     * by the answer to its delete.
     */
    private final Set<Long> told = ConcurrentHashMap.newKeySet();

    public RefusedMoves(PendingServerMoveRepository pendingMoves) {
        this.pendingMoves = pendingMoves;
    }

    /**
     * The server refused this move. A record keeps its id when the user moves a
     * message that came back once more, so what was told of the move before does
     * not count for this one.
     */
    void refuse(Long moveId) {
        told.remove(moveId);
        pendingMoves.markRefused(moveId);
    }

    /**
     * The records of the refused moves the user has been told of and whose message
     * is back in the list. Asked before the folder's emptying or its delete does
     * anything else: a sync still running can bring a message back meanwhile, and
     * nobody has seen that one.
     */
    Set<Long> seen(Long accountId, String folderName) {
        return pendingMoves.findRefusedWithRow(accountId, folderName).stream().map(PendingServerMoveEntity::getId)
                .filter(told::contains).collect(Collectors.toSet());
    }

    /**
     * The messages an emptying of the folder leaves alone: each with a move out of
     * the folder that waits, or that the server refused, but for the refused ones
     * in {@code seen}.
     */
    Set<Long> uidsToSpare(Long accountId, String folderName, long uidValidity, Set<Long> seen) {
        Set<Long> seenUids = pendingMoves.findRefused(accountId, folderName).stream()
                .filter(move -> move.getUidValidity() == uidValidity && isStillSeen(move, seen))
                .map(PendingServerMoveEntity::getUid).collect(Collectors.toSet());
        return pendingMoves.findUidsMovedOut(accountId, folderName, uidValidity).stream()
                .filter(uid -> !seenUids.contains(uid)).collect(Collectors.toSet());
    }

    /**
     * Whether the folder holds a message the user believes moved: the server
     * refused that, and the record is not in {@code seen}. A refused delete inside
     * the folder does not count: the user wanted that message gone.
     */
    boolean hasUnseen(Long accountId, String folderName, Set<Long> seen) {
        return pendingMoves.findRefused(accountId, folderName).stream()
                .anyMatch(move -> move.getTargetFolder() != null && !isStillSeen(move, seen));
    }

    /** Moved and refused once more since {@code seen} was asked for, it is not. */
    private boolean isStillSeen(PendingServerMoveEntity move, Set<Long> seen) {
        return seen.contains(move.getId()) && told.contains(move.getId());
    }

    /** The user is being told of every refused move out of the folder. */
    void tell(Long accountId, String folderName) {
        pendingMoves.findRefused(accountId, folderName).forEach(move -> told.add(move.getId()));
    }

    /**
     * Whether the record of a refused move whose message has its row back has
     * nothing left to do. A refused delete inside the folder never has: the user
     * wanted that message gone, so an emptying may take it.
     */
    boolean isSettledByItsRow(PendingServerMoveEntity move) {
        return move.getTargetFolder() == null || told.contains(move.getId());
    }

    /** The records are deleted. */
    void forget(List<PendingServerMoveEntity> moves) {
        moves.forEach(move -> told.remove(move.getId()));
    }
}
