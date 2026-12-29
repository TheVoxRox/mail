package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.feature.mail.dto.FolderConstants;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.repository.FolderSyncStateRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;
import org.voxrox.mailbackend.feature.mail.service.ImapFolderExecutor.ResyncRequest;
import org.voxrox.mailbackend.util.LogCategory;

import module java.base;

@Service
public class ImapFolderService {
    private static final Logger log = LoggerFactory.getLogger(ImapFolderService.class);

    /**
     * The longest folder name whose ancestors are looked up. A path a person made
     * is tens of characters; a LIST response may carry a name of megabytes, and the
     * lookup costs the square of its length (audit B1-27).
     */
    static final int MAX_HIERARCHY_NAME_CHARS = 1000;

    /**
     * How many delimiters up from a folder its nearest listed ancestor is looked
     * for. With {@link #MAX_HIERARCHY_NAME_CHARS} it bounds what one folder's walk
     * costs, so the walk costs in proportion to the listing's size.
     */
    static final int MAX_HIERARCHY_LEVELS = 64;
    private final ImapConnectionManager imapConnectionManager;
    private final ImapFolderExecutor imapFolderExecutor;
    private final FolderSyncStateRepository folderSyncStateRepository;
    private final MessageRepository messageRepository;
    private final FolderListCache folderListCache;
    private final MailClientProperties mailProps;

    public ImapFolderService(ImapConnectionManager imapConnectionManager, ImapFolderExecutor imapFolderExecutor,
            FolderSyncStateRepository folderSyncStateRepository, MessageRepository messageRepository,
            FolderListCache folderListCache, MailClientProperties mailProps) {
        this.imapConnectionManager = imapConnectionManager;
        this.imapFolderExecutor = imapFolderExecutor;
        this.folderSyncStateRepository = folderSyncStateRepository;
        this.messageRepository = messageRepository;
        this.folderListCache = folderListCache;
        this.mailProps = mailProps;
    }

    public <R> @Nullable R executeInFolder(Long accountId, Lane lane, String folderName, int mode,
            ImapFolderAction<R> action) {
        if (mode == Folder.READ_WRITE) {
            return imapFolderExecutor.executeReadWrite(accountId, lane, folderName, action);
        } else {
            return imapFolderExecutor.executeReadOnly(accountId, lane, folderName, action);
        }
    }

    /**
     * Read-only open that carries the caller's QRESYNC state into the SELECT, so
     * the server reports what changed instead of the client asking afterwards. Only
     * the sync cycle has that state; see
     * {@link ImapFolderExecutor#executeReadOnlyResynced} for the contract,
     * including what a {@code null} event list means.
     */
    public <R> @Nullable R executeInFolderResynced(Long accountId, Lane lane, String folderName,
            @Nullable ResyncRequest resync, ImapResyncFolderAction<R> action) {
        return imapFolderExecutor.executeReadOnlyResynced(accountId, lane, folderName, resync, action);
    }

    /**
     * Drops the pooled IMAP connection for the account so the next operation builds
     * a fresh one. Used by the sync retry path after a transient connectivity
     * failure: the dead/half-open store that produced "failed to create new store
     * connection" must be discarded before retrying, otherwise the liveness probe
     * in {@link ImapConnectionManager#getConnectedStore(Long, Lane)} may keep
     * handing the same broken connection back. Both lanes are dropped — see that
     * method's caller {@code removeConnection}.
     */
    public void invalidateConnection(Long accountId) {
        imapConnectionManager.removeConnection(accountId);
    }

    public List<FolderResponse> getFolders(Long accountId) {
        /*
         * TTL cache first — a cold listing is one IMAP LIST plus one STATUS per folder,
         * serialized behind the per-account connection lock. The sidebar refresh after
         * sync, the post-delete/move refresh and the per-message target validation of a
         * bulk move all land here; see FolderListCache for the freshness/invalidation
         * contract.
         */
        Optional<List<FolderResponse>> cached = folderListCache.get(accountId);
        if (cached.isPresent()) {
            return cached.get();
        }

        // The action always returns a (possibly empty) list or throws — it never
        // yields null, so the nullable executor result can be required here.
        List<FolderResponse> fresh = java.util.Objects.requireNonNull(imapConnectionManager.executeWithLock(accountId,
                Lane.INTERACTIVE, store -> listFolders(accountId, store)));
        return folderListCache.put(accountId, fresh);
    }

    /**
     * The folder the server has just made or renamed, listed over the connection
     * that made the change: another one may not show it yet, see
     * {@link FolderListCache}, which has been told of the change. The change stands
     * whatever becomes of this listing, so when it fails the folder is answered as
     * it is known.
     *
     * @param known
     *            the folder, as far as it is known without asking
     * @param present
     *            the names the change brought, the folder's among them
     */
    FolderResponse listChanged(Long accountId, Store store, FolderResponse known, Collection<String> present) {
        List<FolderResponse> listed;
        try {
            listed = listFolders(accountId, store);
        } catch (MessagingException | IllegalStateException e) {
            // The second is what a store that lost its connection answers with.
            log.warn("{} Folder {} was changed on the server, but the listing after it failed: {}", LogCategory.IMAP,
                    known.folderRef(), e.getMessage());
            return known;
        }
        folderListCache.changed(accountId, List.of(),
                listed.stream().filter(folder -> present.contains(folder.folderRef())).toList());
        folderListCache.put(accountId, listed);
        return listed.stream().filter(folder -> folder.folderRef().equals(known.folderRef())).findFirst().orElse(known);
    }

    /**
     * Folder listing that gives up instead of queuing behind a running sync.
     * <p>
     * {@link #getFolders(Long)} waits on the per-account connection lock, which a
     * background sync holds for a whole folder cycle — tens of seconds on a large
     * mailbox. That is fine for the sync path, but a read request that only needs
     * to know which folder is the trash must not block the user's message list on
     * it. An empty result means "could not resolve right now"; the caller decides
     * how to degrade, and the TTL cache means this is at most one cold lookup.
     */
    public Optional<List<FolderResponse>> getFoldersWithinTimeout(Long accountId, Duration timeout) {
        Optional<List<FolderResponse>> cached = folderListCache.get(accountId);
        if (cached.isPresent()) {
            return cached;
        }

        Optional<List<FolderResponse>> fresh = imapConnectionManager.executeWithLockOrSkip(accountId, Lane.INTERACTIVE,
                timeout, store -> listFolders(accountId, store));
        return fresh.map(folders -> folderListCache.put(accountId, folders));
    }

    private List<FolderResponse> listFolders(Long accountId, Store store) throws MessagingException {
        log.debug("{} Listing folders for account {}", LogCategory.IMAP, accountId);
        Folder defaultFolder = store.getDefaultFolder();
        Folder[] listed = defaultFolder.list("*");

        // Drop \Noselect containers (e.g. Gmail's "[Gmail]" parent node). They have
        // HOLDS_FOLDERS but not HOLDS_MESSAGES — SELECT on them fails, so surfacing
        // them in the sidebar would only lead to a click-to-error.
        List<Folder> folders = new ArrayList<>(listed.length);
        for (Folder folder : listed) {
            if (isSelectable(folder)) {
                folders.add(folder);
            }
        }

        /*
         * Two-pass role detection. Pass 1 assigns the "strong" role from INBOX,
         * NEWSLETTERS-by-name (seznam.cz quirk), or RFC 6154 SPECIAL-USE attributes —
         * no name fallback yet. Pass 2 applies the name fallback only for roles not
         * already claimed in pass 1, so a user folder that happens to carry a system
         * folder's exact name ("Trash" beside Gmail's "[Gmail]/Trash") cannot
         * impersonate it when the real one was detected via SPECIAL-USE. The fallback
         * itself matches whole names only (see FolderRole.fromNameFallback).
         */
        FolderRole[] primary = new FolderRole[folders.size()];
        EnumSet<FolderRole> claimed = EnumSet.noneOf(FolderRole.class);
        for (int i = 0; i < folders.size(); i++) {
            primary[i] = detectPrimaryRole(folders.get(i));
            if (primary[i] != FolderRole.USER) {
                claimed.add(primary[i]);
            }
        }

        Map<String, String> listedRefs = HashMap.newHashMap(folders.size());
        for (Folder folder : folders) {
            listedRefs.putIfAbsent(canonicalInbox(folder.getFullName()), folder.getFullName());
        }

        List<FolderResponse> result = new ArrayList<>(folders.size());
        for (int i = 0; i < folders.size(); i++) {
            Folder folder = folders.get(i);
            FolderRole role = primary[i];
            if (role == FolderRole.USER) {
                FolderRole byName = FolderRole.fromNameFallback(folder.getFullName());
                if (byName != FolderRole.USER && !claimed.contains(byName)) {
                    role = byName;
                }
            }
            result.add(buildResponse(folder, accountId, role, parentRef(folder, listedRefs)));
        }
        return result;
    }

    /**
     * The nearest ancestor that is in the listing, by the server's hierarchy
     * delimiter. The direct parent is not always there: a \Noselect container was
     * dropped above, so Gmail's "[Gmail]/Sent Mail" has no parent and is a
     * top-level folder, and "A/B/C" under a dropped "A/B" hangs from "A".
     *
     * <p>
     * A server without hierarchy reports no delimiter (NIL), which Angus returns as
     * {@code '\0'}: no name contains it, so every folder is top-level.
     *
     * <p>
     * The walk is bounded twice, because the name is the server's and each step
     * copies and hashes a prefix of it (audit B1-27): a name longer than
     * {@link #MAX_HIERARCHY_NAME_CHARS} is not walked at all, and no name is walked
     * more than {@link #MAX_HIERARCHY_LEVELS} delimiters up. Either way the folder
     * is shown at the top level, as it is when no ancestor is listed.
     */
    private @Nullable String parentRef(Folder folder, Map<String, String> listedRefs) {
        char delimiter;
        try {
            delimiter = folder.getSeparator();
        } catch (MessagingException e) {
            // Known from the LIST response, so this does not happen in practice; a
            // folder shown at the top level beats a listing that fails.
            log.trace("{} Could not determine the hierarchy delimiter of {}; showing it at the top level.",
                    LogCategory.IMAP, folder.getFullName(), e);
            return null;
        }
        String fullName = folder.getFullName();
        if (fullName.length() > MAX_HIERARCHY_NAME_CHARS) {
            return null;
        }
        int levels = 0;
        for (int cut = fullName.lastIndexOf(delimiter); cut > 0
                && levels < MAX_HIERARCHY_LEVELS; cut = fullName.lastIndexOf(delimiter, cut - 1)) {
            levels++;
            String ancestor = listedRefs.get(canonicalInbox(fullName.substring(0, cut)));
            if (ancestor != null) {
                return ancestor;
            }
        }
        return null;
    }

    /**
     * INBOX is case-insensitive in IMAP, so a subfolder may spell its parent
     * "Inbox" while the listing says "INBOX". Both have to find the same folder.
     */
    private static String canonicalInbox(String fullName) {
        return FolderConstants.INBOX.equalsIgnoreCase(fullName) ? FolderConstants.INBOX : fullName;
    }

    private boolean isSelectable(Folder folder) {
        try {
            return (folder.getType() & Folder.HOLDS_MESSAGES) != 0;
        } catch (MessagingException e) {
            // Type unavailable — assume selectable so a transient error can't hide
            // real folders from the sidebar.
            log.trace("{} Could not determine folder type for {}; assuming selectable.", LogCategory.IMAP,
                    folder.getFullName(), e);
            return true;
        }
    }

    /**
     * Pass-1 role detection: INBOX → NEWSLETTERS-by-name override → SPECIAL-USE
     * attribute. Returns {@link FolderRole#USER} when nothing matches and a name
     * fallback may apply in pass 2.
     */
    private FolderRole detectPrimaryRole(Folder folder) {
        String fullName = folder.getFullName();
        if (FolderConstants.INBOX.equalsIgnoreCase(fullName)) {
            return FolderRole.INBOX;
        }
        // Name-based NEWSLETTERS wins over SPECIAL-USE — seznam.cz tags its
        // "newsletters" folder with \Junk, but it isn't really spam. NEWSLETTERS
        // isn't in RFC 6154 anyway, so the explicit folder name is the stronger
        // signal.
        if (FolderRole.fromNameFallback(fullName) == FolderRole.NEWSLETTERS) {
            return FolderRole.NEWSLETTERS;
        }
        return detectRoleFromAttributes(folder);
    }

    private FolderResponse buildResponse(Folder folder, Long accountId, FolderRole role, @Nullable String parentRef) {
        String fullName = folder.getFullName();
        int unreadCount = resolveUnreadCount(folder, accountId, fullName);
        return new FolderResponse(folder.getName(), fullName, unreadCount, role, parentRef);
    }

    /**
     * Finds the folder name for an RFC 6154 SPECIAL-USE role. Looks in the DB first
     * (fast), and only as a fallback queries the IMAP server.
     *
     * Returns an empty {@link Optional} if no folder exists for the given role. The
     * caller must handle this explicitly — no blind hardcoded fallbacks like
     * "Drafts"/"Sent" (localization, edge cases like "[Gmail]/Sent Mail" etc.).
     * Exception: {@link FolderRole#INBOX} always resolves to
     * {@link FolderConstants#INBOX}, which is guaranteed by RFC 3501.
     */
    public Optional<String> findFolderNameByRole(Long accountId, FolderRole role) {
        List<String> names = findFolderNamesByRole(accountId, role);
        return names.isEmpty() ? Optional.empty() : Optional.of(names.getFirst());
    }

    /**
     * Read-path variant of {@link #findFolderNamesByRole(Long, FolderRole)} that
     * never queues behind a running sync.
     *
     * <p>
     * The DB lookup answers this in the overwhelming majority of calls; the IMAP
     * fallback only fires when the sync has not recorded the folder yet — first
     * visit on a fresh account, which is exactly when a long initial sync is
     * holding the connection lock. Blocking there would stall the user's message
     * list on a lookup that only decides which folders to exclude from a count.
     *
     * <p>
     * The empty {@link Optional} is deliberately distinct from an empty list: "the
     * account has no trash folder" and "could not find out" lead to opposite
     * decisions in the conversation listing, and conflating them would silently
     * promote the trash into cross-folder conversations.
     */
    public Optional<List<String>> findFolderNamesByRoleWithoutWaiting(Long accountId, FolderRole role) {
        List<String> fromDb = folderSyncStateRepository.findFolderNamesByRole(accountId, role);
        if (!fromDb.isEmpty()) {
            return Optional.of(fromDb);
        }

        return getFoldersWithinTimeout(accountId, mailProps.imap().roleLookupTimeout()).map(folders -> {
            List<String> fromImap = folders.stream().filter(f -> f.role() == role).map(FolderResponse::folderRef)
                    .toList();
            if (!fromImap.isEmpty()) {
                return fromImap;
            }
            return role == FolderRole.INBOX ? List.of(FolderConstants.INBOX) : List.<String>of();
        });
    }

    /**
     * Every folder name carrying {@code role}, same DB-then-IMAP resolution as
     * {@link #findFolderNameByRole(Long, FolderRole)}. Callers that treat the role
     * as a <em>set</em> to skip — the conversation listing excluding trash, junk
     * and drafts from its cross-folder counts — need all of them: role detection is
     * not unique (see {@code FolderSyncStateRepository.findFolderNamesByRole}), and
     * skipping only the first would let a second trash folder leak back into live
     * conversations. Returns an empty list when the account has no folder for the
     * role.
     */
    public List<String> findFolderNamesByRole(Long accountId, FolderRole role) {
        List<String> fromDb = folderSyncStateRepository.findFolderNamesByRole(accountId, role);
        if (!fromDb.isEmpty()) {
            return fromDb;
        }

        List<String> fromImap = getFolders(accountId).stream().filter(f -> f.role() == role)
                .map(FolderResponse::folderRef).toList();
        if (!fromImap.isEmpty()) {
            return fromImap;
        }

        if (role == FolderRole.INBOX) {
            return List.of(FolderConstants.INBOX);
        }
        return List.of();
    }

    /**
     * Whether the sync has recorded {@code folderName} as carrying {@code role}.
     * The local record only, never IMAP: this is asked on every message open, about
     * a folder the message was synced from, so the row that answers it was written
     * by the cycle that stored the message. A folder with no record is not known to
     * carry the role and answers {@code false}; an account with no folder for the
     * role must not cost a server round trip per opened message, which is what the
     * resolving lookups above would do on an empty local answer.
     */
    public boolean isRecordedWithRole(Long accountId, String folderName, FolderRole role) {
        return folderSyncStateRepository.findFolderNamesByRole(accountId, role).contains(folderName);
    }

    /**
     * Like {@link #findFolderNameByRole(Long, FolderRole)} but throws
     * {@link MailOperationException} with {@link ErrorCode#FOLDER_ROLE_NOT_FOUND}
     * when no folder is detected for the role. Used by call sites that cannot
     * proceed without the folder (send a draft, move to trash, archive a sent
     * message), so the resolve-or-fail decision and its message live here once
     * instead of being duplicated per caller. The client shows the message as the
     * server renders it, so the folder is named as the folder list names it, in the
     * request's language; the English text with the account id stays in the log.
     */
    public String findFolderNameByRoleOrThrow(Long accountId, FolderRole role) {
        return findFolderNameByRole(accountId, role).orElseThrow(() -> new MailOperationException(
                ErrorCode.FOLDER_ROLE_NOT_FOUND,
                "Account " + accountId + " has no detectable folder for role " + role + ".",
                HttpStatus.INTERNAL_SERVER_ERROR, "error.mail.folderRoleNotFound",
                new DefaultMessageSourceResolvable(new String[]{"mail.folderRole." + role.name()}, role.name())));
    }

    private int resolveUnreadCount(Folder folder, Long accountId, String folderName) {
        try {
            int serverUnread = folder.getUnreadMessageCount();
            if (serverUnread >= 0) {
                return serverUnread;
            }
        } catch (MessagingException e) {
            log.trace("{} IMAP server did not return an unread count for folder {}, using local DB fallback.",
                    LogCategory.IMAP, folderName, e);
        }

        long localUnread = messageRepository.countByAccountIdAndFolderNameAndSeenFalse(accountId, folderName);
        return localUnread > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) localUnread;
    }

    /**
     * Detects the folder role from RFC 6154 SPECIAL-USE attributes, which Angus
     * keeps from the LIST reply. USER when there are none or they cannot be read.
     */
    private FolderRole detectRoleFromAttributes(Folder folder) {
        if (!(folder instanceof IMAPFolder imapFolder)) {
            return FolderRole.USER;
        }
        try {
            String[] attributes = imapFolder.getAttributes();
            if (attributes != null) {
                for (String attribute : attributes) {
                    FolderRole role = FolderRole.fromAttribute(attribute);
                    if (role != FolderRole.USER) {
                        return role;
                    }
                }
            }
        } catch (MessagingException e) {
            log.trace("{} SPECIAL-USE attributes are not available for the folder.", LogCategory.IMAP);
        }
        return FolderRole.USER;
    }
}
