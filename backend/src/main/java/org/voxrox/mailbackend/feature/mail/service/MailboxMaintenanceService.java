package org.voxrox.mailbackend.feature.mail.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

@Service
public class MailboxMaintenanceService {
    private static final Logger log = LoggerFactory.getLogger(MailboxMaintenanceService.class);

    private final MessageRepository messageRepository;
    private final MailClientProperties mailProps;
    private final TransactionTemplate transactionTemplate;

    public MailboxMaintenanceService(MessageRepository messageRepository, MailClientProperties mailProps,
            TransactionTemplate transactionTemplate) {
        this.messageRepository = messageRepository;
        this.mailProps = mailProps;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Keeps the local DB size within reasonable bounds. Runs asynchronously on
     * {@code mailEventExecutor} so it does not slow down the main sync process
     * <em>and</em> does not contend for permits in {@code mailSyncExecutor} — which
     * is the call site (see {@code MailSyncService.performFullSyncCycle}). Running
     * it on the sync executor would deadlock the pool, because the caller already
     * holds a permit and the IMAP per-account lock.
     * <p>
     * Not {@code @Transactional}: a transaction holds the database's write lock
     * from its beginning, which the usual run, a count, does not need, and a lock
     * it does not get has to fail inside the {@code catch} below.
     */
    @Async("mailEventExecutor")
    public void enforceLocalWindowLimitAsync(Long accountId, String folderName) {
        try {
            int limit = mailProps.sync().localWindowLimit();

            /*
             * Cheap guard in front of the expensive read. This runs after every folder
             * cycle — up to seven folders per five minutes on a normal account — while a
             * folder over the limit is the rare case, so the common path used to pull up to
             * local-window-limit UIDs out of the DB only to delete nothing. A folder
             * sitting exactly on the limit is a no-op too, not just a cheap one: the
             * threshold would be the folder's oldest UID and "uid < threshold" matches no
             * row.
             */
            long localCount = messageRepository.countByAccountIdAndFolderName(accountId, folderName);
            if (localCount <= limit) {
                return;
            }

            int deletedCount = Objects.requireNonNullElse(
                    transactionTemplate.execute(_ -> deleteBeyond(limit, accountId, folderName)), 0);
            if (deletedCount > 0) {
                log.info("{} Folder {}: Deleted {} old messages (limit {} exceeded).", LogCategory.SYNC, folderName,
                        deletedCount, limit);
            }
        } catch (Exception e) {
            log.warn("{} Local window maintenance for folder {} account {} failed: {}", LogCategory.SYNC, folderName,
                    accountId, e.getMessage(), e);
            AuditLog.failure("mailbox_maintenance", "account=" + accountId,
                    "folder=" + folderName + " " + e.getClass().getSimpleName());
        }
    }

    /** Deletes every message older than the newest {@code limit}. */
    private int deleteBeyond(int limit, Long accountId, String folderName) {
        List<Long> latestUids = messageRepository.findLatestUids(accountId, folderName, limit);
        if (latestUids.size() < limit) {
            return 0;
        }
        // Last (oldest) UID within our limit
        return messageRepository.deleteOlderThan(accountId, folderName, latestUids.getLast());
    }

    @Transactional
    public void clearLocalCache(Long accountId, String folderName) {
        log.info("{} Clearing local cache for account {} and folder {}", LogCategory.SYNC, accountId, folderName);
        messageRepository.deleteByAccountIdAndFolderName(accountId, folderName);
    }
}
