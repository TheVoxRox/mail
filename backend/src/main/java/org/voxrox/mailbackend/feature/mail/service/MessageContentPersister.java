package org.voxrox.mailbackend.feature.mail.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.mail.repository.MessageIncompleteBodyRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.util.LogCategory;

/**
 * Persists newly downloaded message content into the local cache. Extracted
 * from {@link MailContentService} so the {@code REQUIRES_NEW} transactional
 * boundary is created through plain DI (a Spring proxy over this component),
 * not through {@code ObjectProvider<MailContentService>} self-injection.
 * <p>
 * Self-injection is a valid pattern but the CGLib proxy generated at runtime
 * blocks <a href="https://openjdk.org/jeps/483">JEP 483 AOT class cache</a>
 * restore — the proxy class cannot be materialized from the snapshot.
 * Extracting into a separate component eliminates runtime proxy generation and
 * opens the path to the AOT cache.
 */
@Component
public class MessageContentPersister {

    private static final Logger log = LoggerFactory.getLogger(MessageContentPersister.class);

    private final MessageRepository messageRepository;
    private final MessageIncompleteBodyRepository incompleteBodyRepository;

    public MessageContentPersister(MessageRepository messageRepository,
            MessageIncompleteBodyRepository incompleteBodyRepository) {
        this.messageRepository = messageRepository;
        this.incompleteBodyRepository = incompleteBodyRepository;
    }

    /**
     * Persists the fetched content into the database in a separate new transaction.
     * {@code REQUIRES_NEW} guarantees the content save commits even if the outer
     * (sync) operation later fails. That the content is not the whole body
     * ({@code incomplete}) is stored with it or not at all: alone, the content
     * would pass for the whole one at every later open.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String updateLocalCache(Long id, String content, boolean incomplete) {
        return messageRepository.findById(id).map(entity -> {
            entity.setContent(content);
            messageRepository.save(entity);
            if (incomplete) {
                incompleteBodyRepository.record(id);
            }
            log.debug("{} Cache updated for id={}", LogCategory.SYNC, id);
            return content;
        }).orElse(content);
    }

    /**
     * Marks the message body as oversized (IMAP/SMTP audit finding B1-1) in its own
     * transaction. Nothing is cached in {@code content} — the flag alone stops
     * every later open from re-fetching the oversized body from IMAP.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markBodyOversize(Long id) {
        messageRepository.findById(id).ifPresent(entity -> {
            entity.setBodyOversize(true);
            messageRepository.save(entity);
            log.debug("{} Body marked oversize for id={}", LogCategory.SYNC, id);
        });
    }
}
