package org.voxrox.mailbackend.feature.mail.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.dto.MailSummaryResponse;
import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagRow;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagWriteRepository;

import module java.base;

@Service
public class MessageService {

    private final MessageRepository messageRepository;
    private final PendingFlagWriteRepository pendingFlagWriteRepository;

    public MessageService(MessageRepository messageRepository, PendingFlagWriteRepository pendingFlagWriteRepository) {
        this.messageRepository = messageRepository;
        this.pendingFlagWriteRepository = pendingFlagWriteRepository;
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
     * FTS5 full-text search returning summary DTOs. Two-step on purpose: the FTS
     * MATCH is native SQL and returns just the page of matching ids; the display
     * columns are then loaded via a JPQL constructor projection. Loading entities
     * directly would hydrate every {@code @Lob} body of the page — with
     * {@code api-max-page-size=200} and large HTML bodies that does not fit the
     * production 384m heap.
     */
    @Transactional(readOnly = true)
    public Page<MailSummaryResponse> search(Long accountId, String query, int page, int size) {
        if (query == null || query.isBlank())
            return Page.empty();

        String sanitized = query.replaceAll("[^\\p{L}\\p{N}\\s]", " ").trim();
        if (sanitized.isEmpty())
            return Page.empty();

        String ftsQuery = sanitized.replaceAll("\\s+", "* ") + "*";
        PageRequest pageable = PageRequest.of(page, size);
        Page<Number> ids = messageRepository.fullTextSearchIds(ftsQuery, accountId, pageable);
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
     * Deletes the row of a message the user moves, and hands back its flags that
     * the server has not stored yet (#1063), so that the move can store them before
     * it moves the message. The mark goes with the row (ON DELETE CASCADE), and the
     * write that was waiting for it then finds nothing: without this a message read
     * and moved at once arrived in the target folder unread.
     * <p>
     * Read in the transaction that deletes, so a click between the two is either in
     * what comes back or fails the delete, which is then retried.
     */
    @Transactional
    public Optional<PendingFlagRow> deleteTakingWaitingFlags(String stableId) {
        Optional<PendingFlagRow> waiting = pendingFlagWriteRepository.findPendingOfStableId(stableId).stream()
                .findFirst();
        messageRepository.deleteByStableId(stableId);
        return waiting;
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
