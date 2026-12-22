package org.voxrox.mailbackend.feature.mail.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.mail.dto.FolderConstants;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity;
import org.voxrox.mailbackend.feature.mail.repository.FolderSyncStateRepository;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

/**
 * Service that manages the synchronization state of individual folders.
 */
@Service
public class SyncStateService {

    private static final Logger log = LoggerFactory.getLogger(SyncStateService.class);

    private final FolderSyncStateRepository syncStateRepository;
    private final AccountRepository accountRepository;

    public SyncStateService(FolderSyncStateRepository syncStateRepository, AccountRepository accountRepository) {
        this.syncStateRepository = syncStateRepository;
        this.accountRepository = accountRepository;
    }

    /**
     * Returns the sync state for the given folder with role detection. If the state
     * does not exist, creates it with the detected role. If it exists with a USER
     * role and we now have a better detection, the role is updated.
     *
     * <p>
     * Only ever upward: most callers pass {@code USER} for "not known here" rather
     * than "detected as a user folder", so a USER argument cannot lower a stored
     * role. {@link #reconcileRoles} is what does, from a folder listing.
     */
    @Transactional
    public FolderSyncStateEntity getOrCreateState(Long accountId, String folderName, FolderRole detectedRole) {
        return syncStateRepository.findByAccountIdAndFolderName(accountId, folderName).map(state -> {
            // Update the role only when we have better information than USER
            if (state.getRole() == FolderRole.USER && detectedRole != FolderRole.USER) {
                state.setRole(detectedRole);
                return syncStateRepository.save(state);
            }
            return state;
        }).orElseGet(() -> syncStateRepository.save(
                new FolderSyncStateEntity(accountRepository.getReferenceById(accountId), folderName, detectedRole)));
    }

    /**
     * Brings the stored roles of an account's folders in line with a fresh
     * detection, in both directions, and returns how many it changed.
     *
     * <p>
     * A folder listing detects every folder's role, so unlike
     * {@link #getOrCreateState} it can also lower one: a stored role that the
     * current detection no longer gives — a user folder that an earlier, looser
     * name match took for the trash, or a folder whose SPECIAL-USE attribute the
     * server has since moved — would otherwise stay, and keep deciding where a
     * deleted message goes. Folders missing from {@code detectedRoles} are left
     * alone. Each change is a targeted UPDATE of the role alone (see
     * {@link FolderSyncStateRepository#updateRole}).
     */
    @Transactional
    public int reconcileRoles(Long accountId, Map<String, FolderRole> detectedRoles) {
        int changed = 0;
        for (FolderSyncStateEntity state : syncStateRepository.findByAccountId(accountId)) {
            FolderRole detected = detectedRoles.get(state.getFolderName());
            if (detected != null && detected != state.getRole()) {
                log.info("{} Folder role corrected: account {}, folder {}, {} -> {}", LogCategory.SYNC, accountId,
                        state.getFolderName(), state.getRole(), detected);
                syncStateRepository.updateRole(state.getId(), detected);
                changed++;
            }
        }
        return changed;
    }

    /**
     * The folder's sync state if it has one, without creating it.
     * <p>
     * The read-only twin of {@link #getOrCreateState}, for the caller that needs
     * the state <em>before</em> the folder is opened — the QRESYNC parameters of
     * the SELECT are built from it. Creating the row there instead would leave one
     * behind for every folder name that turns out not to exist on the server.
     */
    @Transactional(readOnly = true)
    public Optional<FolderSyncStateEntity> findState(Long accountId, String folderName) {
        return syncStateRepository.findByAccountIdAndFolderName(accountId, folderName);
    }

    /**
     * The name the mirror keeps {@code folderName} under. IMAP takes INBOX in any
     * case for the Inbox (RFC 3501, section 5.1), but the mirror keeps the Inbox
     * under the name the server lists, and Outlook.com lists it as "Inbox". A cycle
     * asked for under another spelling would start a second mirror of the same
     * folder, one with no role, so mail it downloads would not count as arrived.
     * Any other name comes back as it is.
     * <p>
     * Empty for the Inbox of an account whose sync has not recorded it yet: only
     * the listing knows the server's spelling, and guessing INBOX for a new
     * Outlook.com account would start that second mirror for good.
     */
    @Transactional(readOnly = true)
    public Optional<String> mirrorName(Long accountId, String folderName) {
        if (!FolderConstants.INBOX.equalsIgnoreCase(folderName)) {
            return Optional.of(folderName);
        }
        return syncStateRepository.findFolderNamesByRole(accountId, FolderRole.INBOX).stream().findFirst();
    }

    /**
     * Targeted UPDATE of {@code last_known_uid}; bypasses JPA merge and therefore
     * also the {@code @Version} guard. Safe — sync is serialized per (account,
     * folder) via {@code SyncLockManager}.
     */
    @Transactional
    public void updateLastKnownUid(Long syncStateId, Long lastKnownUid) {
        syncStateRepository.updateLastKnownUid(syncStateId, lastKnownUid);
    }

    @Transactional
    public void updateUidValidity(Long syncStateId, Long uidValidity) {
        syncStateRepository.updateUidValidity(syncStateId, uidValidity);
    }

    /**
     * Advances {@code last_known_modseq} to the new folder HIGHESTMODSEQ after a
     * CONDSTORE sync cycle. Like {@link #updateLastKnownUid} it bypasses JPA merge
     * — sync is serialized per (account, folder) via {@code SyncLockManager}.
     */
    @Transactional
    public void updateLastKnownModseq(Long syncStateId, Long modseq) {
        syncStateRepository.updateLastKnownModseq(syncStateId, modseq);
    }

    /**
     * Drops the folder's MODSEQ baseline, so that its next cycle compares the flag
     * of every local message with the server's instead of asking only for what
     * changed since (the first-cycle sweep of
     * {@code FlagSyncService.syncMessageFlagsCondstore}).
     * <p>
     * For a flag change the server refused or a folder it opens read-only (#1063):
     * the row holds the value the user chose and the server keeps its own. The
     * message did not change on the server, so CHANGEDSINCE and QRESYNC never
     * report it, and without a full compare the row would differ from the server
     * for good. A folder with no state yet has nothing to drop.
     */
    @Transactional
    public void forgetModseqBaseline(Long accountId, String folderName) {
        syncStateRepository.forgetModseqBaseline(accountId, folderName);
    }

    @Transactional
    public void touchLastSyncAt(Long syncStateId, LocalDateTime when) {
        syncStateRepository.updateLastSyncAt(syncStateId, when);
    }

    /**
     * Resets the state after a server UIDValidity change to that of a folder never
     * synced, under the new validity, in a single UPDATE (see
     * {@link FolderSyncStateRepository#resetForUidValidityChange}).
     */
    @Transactional
    public void resetForUidValidityChange(Long syncStateId, Long newUidValidity) {
        syncStateRepository.resetForUidValidityChange(syncStateId, newUidValidity);
    }
}
