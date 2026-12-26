package org.voxrox.mailbackend.feature.mail.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.entity.ExpectedArrivalEntity;
import org.voxrox.mailbackend.feature.mail.repository.ExpectedArrivalRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.util.LogCategory;

/**
 * Tells mail the user moved into a folder from mail that arrived there.
 * <p>
 * A moved message gets a new UID in its target, so the target's next sync
 * downloads it like any new one, and a message put back into the Inbox was
 * announced as new to the user who had just put it there. The move is therefore
 * noted when the user makes it, and the sync leaves it out of what arrived.
 * Mail that another client or a rule on the server put there still counts, read
 * or not: nothing here moved it.
 * <p>
 * The message is told by its Message-ID rather than by the UID a server names
 * in {@code COPYUID}. That answer can be missing or lost with the connection,
 * and the message may be downloaded before the move is known to have happened;
 * the Message-ID is known from the start (docs/DECISIONS.md, "Mail the user
 * moved is not announced as new").
 */
@Component
public class ExpectedArrivals {

    private static final Logger log = LoggerFactory.getLogger(ExpectedArrivals.class);

    /** As {@code folder_sync_state.role} holds them. */
    private static final Set<String> ANNOUNCED_ROLES = Arrays.stream(FolderRole.values())
            .filter(FolderRole::deliversNewMail).map(FolderRole::name).collect(Collectors.toUnmodifiableSet());

    private final ExpectedArrivalRepository expectedArrivals;
    private final MessageRepository messageRepository;

    public ExpectedArrivals(ExpectedArrivalRepository expectedArrivals, MessageRepository messageRepository) {
        this.expectedArrivals = expectedArrivals;
        this.messageRepository = messageRepository;
    }

    /**
     * Notes the move just recorded for the message, when its target announces new
     * mail. Called in the transaction that records the move, before the message row
     * goes.
     */
    void expect(String stableId) {
        expectedArrivals.recordMovedIn(stableId, ANNOUNCED_ROLES);
    }

    /**
     * How many of the messages a sync has just downloaded into the folder the user
     * moved there. Each move accounts for one message, so a second one with the
     * same Message-ID still counts as arrived.
     * <p>
     * Called by the folder's cycle while it holds the account's background lane,
     * which a move holds too while the server carries it out. A move that has ended
     * therefore ended before the cycle opened the folder, and the cycle has seen
     * its message if there was one to see: its note goes, met or not, so it cannot
     * silence a later message. The note of a move that still waits stays until its
     * message comes, which can be before the move is known to have happened.
     * <p>
     * Never fails the sync. When the notes cannot be read or deleted, the messages
     * count as arrived, since a needless announcement is better than a missing one.
     * The delete runs in a transaction, and one that cannot begin, with no database
     * connection free, is a {@code TransactionException} and no data-access one.
     *
     * @param uidBefore
     *            the highest UID the folder's mirror had reached before the
     *            download
     */
    int countDownloaded(Long accountId, String folderName, long uidBefore) {
        try {
            List<ExpectedArrivalEntity> expected = expectedArrivals.findOfFolder(accountId, folderName);
            if (expected.isEmpty()) {
                return 0;
            }
            List<String> downloaded = new ArrayList<>(messageRepository.findMessageIdsAbove(accountId, folderName,
                    uidBefore, expected.stream().map(ExpectedArrivalEntity::getMessageId).distinct().toList()));
            Set<Long> stillWaiting = new HashSet<>(expectedArrivals.findStillWaiting(accountId, folderName));
            int moved = 0;
            List<Long> done = new ArrayList<>();
            for (ExpectedArrivalEntity arrival : expected) {
                boolean met = downloaded.remove(arrival.getMessageId());
                if (met) {
                    moved++;
                }
                if (met || !stillWaiting.contains(arrival.getMoveId())) {
                    done.add(arrival.getMoveId());
                }
            }
            if (!done.isEmpty()) {
                expectedArrivals.deleteMoves(done);
            }
            return moved;
        } catch (DataAccessException | TransactionException e) {
            log.warn("{} Could not tell which new messages in folder {} the user moved there; all count as arrived: {}",
                    LogCategory.SYNC, folderName, e.getMessage());
            return 0;
        }
    }
}
