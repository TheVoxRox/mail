package org.voxrox.mailbackend.feature.mail.service;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.dto.MailSummaryResponse;
import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageCopyRow;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagWriteRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;

import module java.base;

@Service
public class MessageService {

    private final MessageRepository messageRepository;
    private final PendingFlagWriteRepository pendingFlagWriteRepository;
    private final PendingServerMoveRepository pendingServerMoveRepository;
    private final ExpectedArrivals expectedArrivals;
    private final AwaitedAnswers awaitedAnswers;

    public MessageService(MessageRepository messageRepository, PendingFlagWriteRepository pendingFlagWriteRepository,
            PendingServerMoveRepository pendingServerMoveRepository, ExpectedArrivals expectedArrivals,
            AwaitedAnswers awaitedAnswers) {
        this.messageRepository = messageRepository;
        this.pendingFlagWriteRepository = pendingFlagWriteRepository;
        this.pendingServerMoveRepository = pendingServerMoveRepository;
        this.expectedArrivals = expectedArrivals;
        this.awaitedAnswers = awaitedAnswers;
    }

    /**
     * The user's change to one flag: the value on the message row, and the mark
     * that the server has yet to store it (#1063), in one transaction, so neither
     * is ever written without the other. The mark is set even when the row already
     * holds the value: the server write follows either way, and a value the row
     * holds may be one the server never took. A short transaction with no IMAP
     * inside it; the server write is dispatched after it commits.
     */
    @Transactional
    public void updateFlagByUser(String stableId, MessageFlag flag, boolean value) {
        switch (flag) {
            case SEEN -> {
                messageRepository.updateSeenStatus(stableId, value);
                pendingFlagWriteRepository.markSeen(stableId);
            }
            case FLAGGED -> {
                messageRepository.updateFlaggedStatus(stableId, value);
                pendingFlagWriteRepository.markFlagged(stableId);
            }
            case ANSWERED -> {
                messageRepository.updateAnsweredStatus(stableId, value);
                pendingFlagWriteRepository.markAnswered(stableId);
            }
        }
    }

    /**
     * Marks the message the user has just answered: every copy of it in the account
     * the reply went from, since Gmail keeps one message in several folders. Only
     * when that account holds none, the copies in the user's other accounts: the
     * sender can be changed in the composer, and the message answered is then in
     * the account it came to.
     *
     * <p>
     * Each copy is written as the user's own change ({@link #updateFlagByUser}), so
     * the server gets it even when it cannot be reached now. A copy already
     * answered is left alone.
     *
     * <p>
     * An account that holds no copy can also be one the user has just moved or
     * deleted the message in, and there it comes back with the next sync of its new
     * folder: it is marked then ({@link AwaitedAnswers}). Which of the two it is
     * cannot be told, so the answer is noted whether another account holds a copy
     * or not, or that copy alone would be marked.
     *
     * @param messageId
     *            the reply's {@code In-Reply-To}. All that a draft finished later
     *            still knows about the message it answers.
     * @return the copies marked, whose folders are to be written to the server
     */
    @Transactional
    public List<MessageCopyRow> markAnsweredByUser(Long sendingAccountId, String messageId) {
        List<MessageCopyRow> copies = messageRepository.findCopies(messageId);
        List<MessageCopyRow> own = copies.stream().filter(copy -> copy.accountId().equals(sendingAccountId)).toList();
        if (own.isEmpty()) {
            awaitedAnswers.await(sendingAccountId, messageId);
        }
        List<MessageCopyRow> marked = (own.isEmpty() ? copies : own).stream().filter(copy -> !copy.answered()).toList();
        for (MessageCopyRow copy : marked) {
            updateFlagByUser(copy.stableId(), MessageFlag.ANSWERED, true);
        }
        return marked;
    }

    /**
     * FTS5 full-text search returning summary DTOs. Every word has to match, as the
     * start of a word in the message or in the name of one of its attachments.
     * Two-step on purpose: the FTS MATCH is native SQL and returns just the page of
     * matching ids; the display columns are then loaded via a JPQL constructor
     * projection. Loading entities directly would hydrate every {@code @Lob} body
     * of the page — with {@code api-max-page-size=200} and large HTML bodies that
     * does not fit the production 384m heap.
     */
    @Transactional(readOnly = true)
    public Page<MailSummaryResponse> search(Long accountId, String query, int page, int size) {
        if (query == null || query.isBlank())
            return Page.empty();

        String sanitized = query.replaceAll("[^\\p{L}\\p{N}\\s]", " ").trim();
        if (sanitized.isEmpty())
            return Page.empty();

        // One FTS5 prefix term per word, as the JSON array fullTextSearchIds takes.
        // The quotes keep a word FTS5 reserves (AND, OR, NOT, NEAR) a word. A word
        // is letters and digits only by now, so nothing in it needs escaping.
        String terms = Arrays.stream(sanitized.split("\\s+")).map(word -> "\"\\\"" + word + "\\\"*\"")
                .collect(Collectors.joining(",", "[", "]"));
        PageRequest pageable = PageRequest.of(page, size);
        Page<Number> ids = messageRepository.fullTextSearchIds(terms, accountId, pageable);
        if (ids.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, ids.getTotalElements());
        }

        // Normalize the driver's value-sized boxes (Integer/Long) to Long — see
        // the fullTextSearchIds javadoc — then restore the FTS page order, which
        // the unordered IN load does not preserve.
        List<Long> idList = ids.getContent().stream().map(Number::longValue).toList();
        Map<Long, MailSummaryResponse> byId = messageRepository.findSummariesByIds(idList).stream()
                .collect(Collectors.toMap(MailSummaryResponse::id, Function.identity()));
        List<MailSummaryResponse> ordered = idList.stream().map(byId::get).filter(Objects::nonNull).toList();
        return new PageImpl<>(ordered, pageable, ids.getTotalElements());
    }

    /**
     * Loads a message with the owning account fetch-joined. Callers (MailFacade,
     * SmtpMessageService) use the entity after this transaction has closed — IMAP
     * round-trips deliberately run with no transaction open — so the lazy account
     * association must already be populated here.
     */
    @Transactional(readOnly = true)
    public Optional<MessageEntity> getByStableId(String stableId) {
        return messageRepository.findByStableIdWithAccount(stableId);
    }

    @Transactional
    public void deleteByStableId(String stableId) {
        messageRepository.deleteByStableId(stableId);
    }

    /**
     * The user's move or delete of one message: the record that the server has yet
     * to carry it out (#1063), and the removal of the local row, in one
     * transaction, so neither is ever written without the other. The record names
     * the message by folder, UIDVALIDITY and UID, copied from the row before it
     * goes, because nothing else is left to name it once it has. It also takes the
     * row's flags that the server has not stored yet, whose mark goes with the row
     * (ON DELETE CASCADE): the move stores them before it moves the message, on
     * every attempt, so a message read and moved at once arrives read even when the
     * move has to wait for the server. A short transaction with no IMAP inside it;
     * the server write is dispatched after it commits.
     *
     * <p>
     * A move into a folder whose new mail is announced is also noted, so the sync
     * that downloads the message there does not announce it as new
     * ({@link ExpectedArrivals}).
     *
     * <p>
     * The row can have gone since the caller read it: an emptying of the folder or
     * the local window took it while the caller asked the server for its folders.
     * There is then nothing to record the action from, so the server would never be
     * told of it, and the action has failed (audit B1-32).
     *
     * @param targetFolder
     *            where the message goes, or {@code null} for a delete inside the
     *            trash, which expunges it
     * @throws ResourceNotFoundException
     *             when the row has gone, so nothing was recorded
     */
    @Transactional
    public void deleteByUser(String stableId, @Nullable String targetFolder) {
        // Two statements rather than one binding a null: see
        // PendingServerMoveRepository.
        int recorded = targetFolder == null
                ? pendingServerMoveRepository.recordPurge(stableId)
                : pendingServerMoveRepository.recordMove(stableId, targetFolder);
        if (recorded == 0) {
            throw new ResourceNotFoundException("Message gone before its move was recorded: " + stableId,
                    "error.message.notFound");
        }
        if (targetFolder != null) {
            expectedArrivals.expect(stableId);
        }
        messageRepository.deleteByStableId(stableId);
    }

    /**
     * The local half of emptying a folder (#1078), once the server has removed what
     * the folder held below {@code uidBound}: the folder's rows below the bound,
     * with their attachments, waiting flags and search entries (ON DELETE CASCADE
     * and the FTS trigger), and the deletes inside the folder that still waited for
     * the server below it, which the emptying has carried out. One transaction, so
     * the list and the records never disagree. A move out of the folder that still
     * waits keeps its record: the emptying left its message on the server for the
     * move.
     *
     * @return the rows deleted
     */
    @Transactional
    public int deleteEmptied(Long accountId, String folderName, long uidValidity, long uidBound) {
        pendingServerMoveRepository.deleteWaitingPurgesBelow(accountId, folderName, uidValidity, uidBound);
        return messageRepository.deleteOlderThan(accountId, folderName, uidBound);
    }

    /**
     * Inserts the row unless one with the same stableId already exists. Used by the
     * draft-save pipeline to make an appended draft addressable immediately; the
     * next folder sync reconciles the same message under the same deterministic
     * stableId, so a pre-existing row means there is nothing to do.
     *
     * @return {@code true} when the row was inserted.
     */
    @Transactional
    public boolean insertIfAbsent(MessageEntity entity) {
        if (messageRepository.findByStableIdWithAccount(entity.getStableId()).isPresent()) {
            return false;
        }
        messageRepository.save(entity);
        return true;
    }
}
