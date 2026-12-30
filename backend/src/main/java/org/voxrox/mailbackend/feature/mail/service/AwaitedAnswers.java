package org.voxrox.mailbackend.feature.mail.service;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.AwaitedAnswerRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagWriteRepository;

/**
 * Marks a message answered that was on its way between folders when the reply
 * went out. A move deletes the message's row at once, and the message comes
 * back with the next sync of its new folder. The reply found nothing to mark in
 * between, and the message stayed unanswered for good, here and on the server.
 */
@Component
public class AwaitedAnswers {

    /**
     * How long the note of a message that does not come back is kept. A move can
     * wait days for its server; a note kept too long only marks a message the user
     * did answer.
     */
    static final Duration KEPT_FOR = Duration.ofDays(30);

    private final AwaitedAnswerRepository awaitedAnswers;
    private final PendingFlagWriteRepository pendingFlagWrites;

    public AwaitedAnswers(AwaitedAnswerRepository awaitedAnswers, PendingFlagWriteRepository pendingFlagWrites) {
        this.awaitedAnswers = awaitedAnswers;
        this.pendingFlagWrites = pendingFlagWrites;
    }

    /**
     * Notes the answer to a message no folder of the sending account holds. Called
     * in the transaction that looked for it, so no sync can store the message in
     * between.
     */
    void await(Long sendingAccountId, String messageId) {
        long now = System.currentTimeMillis();
        awaitedAnswers.deleteOlderThan(now - KEPT_FOR.toMillis());
        awaitedAnswers.record(messageId, sendingAccountId, now);
    }

    /**
     * Marks those of the messages just stored that an answer waits for, as the
     * user's own change ({@link MessageService#updateFlagByUser}): the mark on the
     * row, and the note that the server has yet to store it. Called in the
     * transaction that stores them.
     *
     * @param stored
     *            managed entities, so the mark is set on them rather than by a
     *            statement a later flush of the entity would undo
     */
    void settle(List<MessageEntity> stored) {
        List<String> messageIds = stored.stream().map(MessageEntity::getMessageId).filter(Objects::nonNull).distinct()
                .toList();
        if (messageIds.isEmpty()) {
            return;
        }
        Set<String> awaited = new HashSet<>(awaitedAnswers.findAwaited(messageIds));
        if (awaited.isEmpty()) {
            return;
        }
        for (MessageEntity message : stored) {
            if (awaited.contains(message.getMessageId()) && !message.isAnswered()) {
                message.setAnswered(true);
                pendingFlagWrites.markAnswered(message.getStableId());
            }
        }
        awaitedAnswers.deleteOf(awaited);
    }
}
