package org.voxrox.mailbackend.feature.mail.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.LogMasker;

import module java.base;

@Service
public class MailSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(MailSyncScheduler.class);
    private final AccountRepository accountRepository;
    private final MailSyncService mailSyncService;
    private final InboxIdleService inboxIdleService;

    public MailSyncScheduler(AccountRepository accountRepository, MailSyncService mailSyncService,
            InboxIdleService inboxIdleService) {
        this.accountRepository = accountRepository;
        this.mailSyncService = mailSyncService;
        this.inboxIdleService = inboxIdleService;
    }

    /*
     * No inline fallback in either placeholder, deliberately. Both keys already
     * have a default on the SyncProperties component that binds them, and a second
     * one here is a default nothing reconciles with the first: they are written in
     * different syntaxes (`5m` there, `PT5M` here), so they can drift apart while
     * both still read as correct. The shipped application.properties sets both
     * keys, so the only way to reach a fallback is to delete a line from it — and
     * then failing to start beats silently running at a rate no one chose.
     */
    @Transactional(readOnly = true)
    @Scheduled(initialDelayString = "${mail.client.sync.initial-delay}", fixedRateString = "${mail.client.sync.interval}")
    public void syncAccounts() {
        log.info("{} Starting scheduled sync cycle for all active accounts.", LogCategory.SYNC);

        /*
         * Intentionally NOT picking up every active account — we drop those with
         * requires_reauth, whose OAuth refresh token the provider rejected. Without
         * this filter every sync tick would POST to /token, get a 400 back and fill the
         * logs with noise (and eventually earn a rate-limit / abuse flag from Google).
         */
        List<AccountEntity> activeAccounts = accountRepository.findByActiveTrueAndRequiresReauthFalse();

        /*
         * The Inbox watch follows the accounts this pass syncs: started for each that
         * has none, stopped for one that has left the list. Before the passes, which
         * are only dispatched here, and before the early return, so an account that was
         * the last one switched off loses its watch too. Isolated like an account's
         * pass: a watch that cannot start must not cost the sync.
         */
        try {
            inboxIdleService.watch(activeAccounts);
        } catch (RuntimeException e) {
            log.error("{} Could not bring the Inbox watches in line with the active accounts", LogCategory.SYNC, e);
        }

        if (activeAccounts.isEmpty()) {
            log.info("{} No active accounts to sync.", LogCategory.SYNC);
            return;
        }

        for (AccountEntity account : activeAccounts) {
            try {
                log.info("{} Scheduled sync for: {}", LogCategory.SYNC, LogMasker.maskEmail(account.getEmail()));
                mailSyncService.syncAllFolders(account, SyncTrigger.SCHEDULED);
            } catch (Exception e) {
                /*
                 * Per-account isolation: one broken account must not bring down the cycle for
                 * the others. Note: the last arg MUST be `e` WITHOUT a corresponding {}
                 * placeholder, otherwise SLF4J calls toString() instead of logging the stack
                 * trace.
                 */
                log.error("{} Critical scheduler error for account {}", LogCategory.SYNC,
                        LogMasker.maskEmail(account.getEmail()), e);
            }
        }

        log.debug("{} Scheduled sync cycle finished.", LogCategory.SYNC);
    }
}
