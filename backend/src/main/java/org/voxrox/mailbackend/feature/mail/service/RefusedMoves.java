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
 * folder leaves the message where it is, once, and its answer says how many it
 * left and why, which is what tells the user. The next emptying takes it. A
 * delete of the folder is refused with an answer that says the same, and goes
 * through once the message is back.
 * <p>
 * What has been told lives in memory. After a restart a message is left behind
 * once more, which errs on the side of keeping it.
 */
@Component
public class RefusedMoves {

    private final PendingServerMoveRepository pendingMoves;

    /**
     * Ids of the records the user has been told of, by an emptying's answer or by
     * the answer to a delete of the folder.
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

    /** Moved and refused once more since {@code seen} was asked for, it is not. */
    private boolean isStillSeen(PendingServerMoveEntity move, Set<Long> seen) {
        return seen.contains(move.getId()) && told.contains(move.getId());
    }

    /**
     * The user is being told how many messages an emptying left in the folder
     * because the server refused to move them. Counted and told in one step, so
     * that none is told of without being in the number.
     *
     * @param uids
     *            the messages the emptying met in the folder and left alone
     */
    int tellOfLeft(Long accountId, String folderName, long uidValidity, Set<Long> uids) {
        List<PendingServerMoveEntity> left = movesOut(accountId, folderName).stream()
                .filter(move -> move.getUidValidity() == uidValidity && uids.contains(move.getUid())).toList();
        left.forEach(move -> told.add(move.getId()));
        return left.size();
    }

    /**
     * Whether the folder holds a message the user believes moved: the server
     * refused that, and the record is not in {@code seen}. A refused delete inside
     * the folder does not count: the user wanted that message gone.
     */
    boolean hasUnseen(Long accountId, String folderName, Set<Long> seen) {
        return !allSeen(movesOut(accountId, folderName), seen);
    }

    /**
     * The delete of the folder is being refused while {@link #hasUnseen}: tells the
     * user of every refused move out of it. All of them count, also those told of
     * before, since the delete takes them all.
     *
     * @return how many there are, zero when the user has seen every one
     */
    int tellUnlessSeen(Long accountId, String folderName, Set<Long> seen) {
        List<PendingServerMoveEntity> refused = movesOut(accountId, folderName);
        if (allSeen(refused, seen)) {
            return 0;
        }
        refused.forEach(move -> told.add(move.getId()));
        return refused.size();
    }

    private List<PendingServerMoveEntity> movesOut(Long accountId, String folderName) {
        return pendingMoves.findRefused(accountId, folderName).stream().filter(move -> move.getTargetFolder() != null)
                .toList();
    }

    private boolean allSeen(List<PendingServerMoveEntity> refused, Set<Long> seen) {
        return refused.stream().allMatch(move -> isStillSeen(move, seen));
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
