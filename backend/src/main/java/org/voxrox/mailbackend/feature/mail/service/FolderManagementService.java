package org.voxrox.mailbackend.feature.mail.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import org.eclipse.angus.mail.iap.BadCommandException;
import org.eclipse.angus.mail.iap.CommandFailedException;
import org.eclipse.angus.mail.iap.ProtocolException;
import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.exception.ValidationException;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.CreateFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.DeleteFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.FolderDeletePreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.RenameFolderRequest;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;
import org.voxrox.mailbackend.util.AuditLog;
import org.voxrox.mailbackend.util.LogCategory;
import org.voxrox.mailbackend.util.LogMasker;

/**
 * Creates, renames and deletes the user's own folders (#973).
 * <p>
 * Each runs on the mail server before it answers, as emptying a folder does and
 * unlike the move of one message: it is a rare action the user waits on, and
 * what the server refuses is said at once. The local copy follows only once the
 * server has done it.
 * <p>
 * All three run on the account's background lane, where the sync cycles and the
 * waiting moves run too. A rename and a delete hold the folder's own lock
 * beside it, so no cycle works under a name that is being taken away. Lock
 * order as in a cycle: the folder first, then the lane.
 * <p>
 * One lane also because Gmail shows a change at once only to the connection
 * that made it: the other one did not find a folder renamed a moment earlier.
 * So the listing after a change, the question before a delete and the messages
 * of a folder just changed ({@link FolderListCache#laneToRead}) ask the same
 * connection, and {@link FolderListCache} corrects the listings of the other.
 * <p>
 * What the server has carried out is answered as done, also when the listing
 * after it fails.
 */
@Service
public class FolderManagementService {

    private static final Logger log = LoggerFactory.getLogger(FolderManagementService.class);

    /** What {@code folder_name} and the API's folderRef hold. */
    static final int MAX_FOLDER_REF_CHARS = 255;

    /**
     * How long a rename or a delete waits for a running cycle of the folder. A
     * cycle of a folder already mirrored takes a second or two; the first download
     * of a large one can take longer than a person waits on a dialog.
     */
    private static final Duration DEFAULT_LOCK_WAIT = Duration.ofSeconds(15);

    private static final Duration LOCK_POLL = Duration.ofMillis(100);

    /**
     * SPECIAL-USE folders without a role in the app: Gmail's All Mail, Starred and
     * Important. The listing shows them as folders of the user's.
     */
    private static final Set<String> OTHER_SPECIAL_USE = Set.of("\\all", "\\flagged", "\\important");

    /** Gmail's own extension: a server that has it keeps folders as labels. */
    private static final String CAP_GMAIL = "X-GM-EXT-1";

    private final AccountService accountService;
    private final ImapConnectionManager connectionManager;
    private final ImapFolderService imapFolderService;
    private final ImapActionService imapActionService;
    private final FolderMirrorService folderMirrorService;
    private final PendingServerMoveRepository pendingMoves;
    private final SyncLockManager lockManager;
    private final FolderEmptyingGuard emptyingGuard;
    private final RefusedMoves refusedMoves;
    private final FolderListCache folderListCache;
    private final FolderCountCache folderCountCache;
    private final RetryTemplate dbWriteRetryTemplate;
    private final MailSyncService mailSyncService;
    private final Duration lockWait;

    @Autowired
    public FolderManagementService(AccountService accountService, ImapConnectionManager connectionManager,
            ImapFolderService imapFolderService, ImapActionService imapActionService,
            FolderMirrorService folderMirrorService, PendingServerMoveRepository pendingMoves,
            SyncLockManager lockManager, FolderEmptyingGuard emptyingGuard, RefusedMoves refusedMoves,
            FolderListCache folderListCache, FolderCountCache folderCountCache,
            @Qualifier("dbWriteRetryTemplate") RetryTemplate dbWriteRetryTemplate, MailSyncService mailSyncService) {
        this(accountService, connectionManager, imapFolderService, imapActionService, folderMirrorService, pendingMoves,
                lockManager, emptyingGuard, refusedMoves, folderListCache, folderCountCache, dbWriteRetryTemplate,
                mailSyncService, DEFAULT_LOCK_WAIT);
    }

    // Package-private constructor for tests with a short wait.
    FolderManagementService(AccountService accountService, ImapConnectionManager connectionManager,
            ImapFolderService imapFolderService, ImapActionService imapActionService,
            FolderMirrorService folderMirrorService, PendingServerMoveRepository pendingMoves,
            SyncLockManager lockManager, FolderEmptyingGuard emptyingGuard, RefusedMoves refusedMoves,
            FolderListCache folderListCache, FolderCountCache folderCountCache, RetryTemplate dbWriteRetryTemplate,
            MailSyncService mailSyncService, Duration lockWait) {
        this.accountService = accountService;
        this.connectionManager = connectionManager;
        this.imapFolderService = imapFolderService;
        this.imapActionService = imapActionService;
        this.folderMirrorService = folderMirrorService;
        this.pendingMoves = pendingMoves;
        this.lockManager = lockManager;
        this.emptyingGuard = emptyingGuard;
        this.refusedMoves = refusedMoves;
        this.folderListCache = folderListCache;
        this.folderCountCache = folderCountCache;
        this.dbWriteRetryTemplate = dbWriteRetryTemplate;
        this.mailSyncService = mailSyncService;
        this.lockWait = lockWait;
    }

    /**
     * Makes a folder at the top level, or under {@code parentRef}. On a server that
     * keeps every folder of the user's below a namespace of its own ("INBOX."), the
     * top level is that namespace.
     */
    public FolderResponse create(Long accountId, CreateFolderRequest request) {
        AccountEntity account = accountService.getAccountOrThrow(accountId);
        String name = requireName(request.name());
        List<FolderResponse> listed = imapFolderService.getFolders(accountId);
        String requestedParent = request.parentRef();
        String parentRef = requestedParent == null || requestedParent.isBlank() ? null : requestedParent;
        if (parentRef != null) {
            requireListed(listed, parentRef);
        }
        return audited("mail_folder_create", account, name, () -> {
            FolderResponse created = Objects
                    .requireNonNull(connectionManager.executeWithLock(accountId, Lane.BACKGROUND, store -> {
                        String fullName = fullNameUnder(store, parentRef, name);
                        requireFree(listed, fullName, null);
                        command(folder(store, fullName), fullName, protocol -> protocol.create(fullName));
                        FolderResponse known = new FolderResponse(name, fullName, 0, FolderRole.USER, parentRef);
                        folderListCache.changed(accountId, List.of(), List.of(known));
                        subscribe(store, fullName);
                        return imapFolderService.listChanged(accountId, store, known, List.of(fullName));
                    }));
            return created;
        });
    }

    /**
     * Gives one of the user's own folders a new name, where it stands. The folders
     * below it go with it (RFC 3501 §6.3.5), and so does the local copy of each:
     * see {@link FolderMirrorService#rename}. So a folder with a system folder
     * below it keeps its name, or the trash would move with it.
     */
    public FolderResponse rename(Long accountId, RenameFolderRequest request) {
        AccountEntity account = accountService.getAccountOrThrow(accountId);
        String oldName = request.folderRef();
        String name = requireName(request.name());
        List<FolderResponse> listed = imapFolderService.getFolders(accountId);
        requireOwnFolder(listed, oldName);

        return audited("mail_folder_rename", account, oldName, () -> {
            char separator = separatorOf(accountId, oldName);
            List<String> affected = withDescendants(listed, oldName, separator);
            requireNoSystemFolderAmong(listed, affected);
            return holding(accountId, affected, () -> Objects
                    .requireNonNull(connectionManager.executeWithLock(accountId, Lane.BACKGROUND, store -> {
                        IMAPFolder folder = ImapFolderStatus.requireFolder(store, oldName);
                        requireNoSpecialUse(folder);
                        requireNoSpecialUseBelow(folder);
                        requireNoSeparator(name, separator);
                        int cut = separator == '\0' ? -1 : oldName.lastIndexOf(separator);
                        String newName = requireFits(oldName.substring(0, cut + 1) + name);
                        if (newName.equals(oldName)) {
                            return requireListed(listed, oldName);
                        }
                        requireFree(listed, newName, oldName);
                        command(folder, oldName, protocol -> protocol.rename(oldName, newName));
                        Map<String, String> newNames = new LinkedHashMap<>();
                        affected.forEach(old -> newNames.put(old, newName + old.substring(oldName.length())));
                        List<FolderResponse> known = renamed(listed, newNames, name);
                        // Still on the lane: nothing opens either name before the copy has moved.
                        try {
                            updateMirror(() -> folderMirrorService.rename(accountId, newNames));
                        } finally {
                            folderListCache.changed(accountId, newNames.keySet(), known);
                        }
                        newNames.forEach((old, current) -> {
                            folderCountCache.invalidate(accountId, old);
                            folderCountCache.invalidate(accountId, current);
                            subscribe(store, current);
                        });
                        return imapFolderService.listChanged(accountId, store, requireListed(known, newName),
                                newNames.values());
                    })));
        });
    }

    /** What deleting the folder would take with it, for the confirmation. */
    public FolderDeletePreviewResponse previewDelete(Long accountId, String folderRef) {
        accountService.getAccountOrThrow(accountId);
        requireOwnFolder(imapFolderService.getFolders(accountId), folderRef);
        // The connection of the changes when there was one lately: see the class.
        Lane lane = folderListCache.isChangedLately(accountId) ? Lane.BACKGROUND : Lane.INTERACTIVE;
        return Objects.requireNonNull(connectionManager.executeWithLock(accountId, lane, store -> {
            IMAPFolder folder = ImapFolderStatus.requireFolder(store, folderRef);
            requireNoSpecialUse(folder);
            requireNoSubfolders(folder);
            ImapFolderStatus status = ImapFolderStatus.of(folder);
            boolean messagesKept = store instanceof IMAPStore imapStore && imapStore.hasCapability(CAP_GMAIL);
            return new FolderDeletePreviewResponse(status.messageCount(), status.uidValidity(), status.uidNext(),
                    messagesKept);
        }));
    }

    /**
     * Deletes one of the user's own folders, and on most servers every message in
     * it for good. Refused when the folder holds other messages than the user
     * confirmed, when it has subfolders, and while a message the user moved out of
     * it or into it still waits for the server: that message would go with the
     * folder, or have nowhere to arrive. The waiting ones are carried out first,
     * and a move made meanwhile is refused ({@link FolderEmptyingGuard}).
     * <p>
     * Refused too when the server refused a move out of the folder: the user saw
     * the message go, and it is still here (audit B1-31). This answer is the first
     * they hear of it, also when a sync has brought the message back meanwhile
     * ({@link RefusedMoves}), so the next try goes through, once the message has
     * its row. The refusal starts the sync that opening the folder does, which also
     * reaches a message older than every other row.
     */
    public void delete(Long accountId, DeleteFolderRequest request) {
        AccountEntity account = accountService.getAccountOrThrow(accountId);
        String folderRef = request.folderRef();
        requireOwnFolder(imapFolderService.getFolders(accountId), folderRef);
        audited("mail_folder_delete", account, folderRef, () -> {
            emptyingGuard.begin(accountId, folderRef);
            try {
                Set<Long> seen = refusedMoves.seen(accountId, folderRef);
                imapActionService.replayAllPendingMoves(accountId);
                holding(accountId, List.of(folderRef), () -> {
                    deleteOnServer(accountId, request, seen);
                    return folderRef;
                });
            } finally {
                emptyingGuard.end(accountId, folderRef);
                // The folder's lock is back by now, or the cycle would find it taken.
                if (refusedMoves.hasUnseen(accountId, folderRef, refusedMoves.seen(accountId, folderRef))) {
                    mailSyncService.syncAndBackfillAsync(account, folderRef, 0);
                }
            }
            folderListCache.changed(accountId, List.of(folderRef), List.of());
            folderCountCache.invalidate(accountId, folderRef);
            return folderRef;
        });
    }

    private void deleteOnServer(Long accountId, DeleteFolderRequest request, Set<Long> seen) {
        String folderRef = request.folderRef();
        connectionManager.executeWithLock(accountId, Lane.BACKGROUND, store -> {
            IMAPFolder folder = ImapFolderStatus.requireFolder(store, folderRef);
            requireNoSpecialUse(folder);
            requireNoSubfolders(folder);
            // The waiting ones first: a move goes from waiting to refused and never back,
            // so one refused between the two counts is seen by the second.
            if (pendingMoves.countMovesTouching(accountId, folderRef) > 0) {
                throw busy(folderRef);
            }
            int refused = refusedMoves.tellUnlessSeen(accountId, folderRef, seen);
            if (refused > 0) {
                throw new MailOperationException(ErrorCode.FOLDER_HOLDS_REFUSED_MOVES,
                        "The server refused " + refused + " move(s) out of folder " + folderRef
                                + "; the message(s) are still in it.",
                        HttpStatus.CONFLICT, "error.folder.refusedMoveComesBack", refused);
            }
            ImapFolderStatus status = ImapFolderStatus.of(folder);
            if (status.messageCount() != request.messageCount() || status.uidValidity() != request.uidValidity()
                    || status.uidNext() != request.uidNext()) {
                throw new MailOperationException(ErrorCode.FOLDER_CHANGED,
                        "Folder " + folderRef + " changed since the user confirmed; it was not deleted.",
                        HttpStatus.CONFLICT, "error.folder.changedSinceDeleteConfirm");
            }
            command(folder, folderRef, protocol -> protocol.delete(folderRef));
            updateMirror(() -> folderMirrorService.forget(accountId, folderRef));
            unsubscribe(folder, folderRef);
            return null;
        });
    }

    /*
     * The folder's lock and those of every folder below it, for as long as the
     * action takes: a cycle in one of them holds its name. Waits for a running
     * cycle and gives up with a 409 rather than hold the user's dialog.
     */
    private <R> R holding(Long accountId, List<String> folderNames, Supplier<R> action) {
        long deadline = System.nanoTime() + lockWait.toNanos();
        List<String> held = new ArrayList<>(folderNames.size());
        try {
            for (String folderName : folderNames.stream().sorted().toList()) {
                while (!lockManager.tryLockFolder(accountId, folderName)) {
                    if (System.nanoTime() >= deadline) {
                        throw busy(folderName);
                    }
                    Thread.sleep(LOCK_POLL);
                }
                held.add(folderName);
            }
            return action.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw busy(folderNames.getFirst());
        } finally {
            held.forEach(folderName -> lockManager.unlockFolder(accountId, folderName));
        }
    }

    /** The server has changed already, so a busy database is waited for. */
    private void updateMirror(Runnable write) {
        dbWriteRetryTemplate.execute(_ -> {
            write.run();
            return null;
        });
    }

    private char separatorOf(Long accountId, String folderRef) {
        return Objects.requireNonNull(connectionManager.executeWithLock(accountId, Lane.BACKGROUND,
                store -> ImapFolderStatus.requireFolder(store, folderRef).getSeparator()));
    }

    /**
     * The folders of a rename as they were listed, under their new names.
     */
    private static List<FolderResponse> renamed(List<FolderResponse> listed, Map<String, String> newNames,
            String name) {
        String renamed = newNames.keySet().iterator().next();
        return listed.stream().filter(folder -> newNames.containsKey(folder.folderRef())).map(folder -> {
            String parentRef = folder.parentRef();
            return new FolderResponse(folder.folderRef().equals(renamed) ? name : folder.displayName(),
                    newNames.getOrDefault(folder.folderRef(), folder.folderRef()), folder.unreadCount(), folder.role(),
                    parentRef == null ? null : newNames.getOrDefault(parentRef, parentRef));
        }).toList();
    }

    private static List<String> withDescendants(List<FolderResponse> listed, String folderRef, char separator) {
        Stream<String> below = separator == '\0'
                ? Stream.empty()
                : listed.stream().map(FolderResponse::folderRef).filter(ref -> ref.startsWith(folderRef + separator));
        return Stream.concat(Stream.of(folderRef), below).toList();
    }

    private static String fullNameUnder(Store store, @Nullable String parentRef, String name)
            throws MessagingException {
        if (parentRef != null) {
            IMAPFolder parent = ImapFolderStatus.requireFolder(store, parentRef);
            char separator = parent.getSeparator();
            if (separator == '\0' || (parent.getType() & Folder.HOLDS_FOLDERS) == 0) {
                throw new ValidationException("Folder " + parentRef + " cannot hold folders.",
                        "validation.folder.noSubfoldersAllowed");
            }
            requireNoSeparator(name, separator);
            return requireFits(parentRef + separator + name);
        }
        Folder root = personalNamespace(store);
        char separator = root.getSeparator();
        requireNoSeparator(name, separator);
        return requireFits(root.getFullName().isEmpty() ? name : root.getFullName() + separator + name);
    }

    /** Where the user's folders start: the root on most servers. */
    private static Folder personalNamespace(Store store) throws MessagingException {
        try {
            Folder[] namespaces = store.getPersonalNamespaces();
            if (namespaces.length > 0) {
                return namespaces[0];
            }
        } catch (MessagingException e) {
            log.debug("{} The server names no personal namespace: {}", LogCategory.IMAP, e.getMessage());
        }
        return store.getDefaultFolder();
    }

    private static String requireName(String name) {
        String stripped = name.strip();
        if (stripped.isEmpty()) {
            throw new ValidationException("The folder name is blank.", "validation.notBlank");
        }
        if (stripped.codePoints().anyMatch(Character::isISOControl)) {
            throw new ValidationException("The folder name holds a control character.",
                    "validation.folder.nameControlCharacter");
        }
        // The wildcards of LIST: a folder of such a name could not be asked for alone.
        for (String wildcard : List.of("*", "%")) {
            if (stripped.contains(wildcard)) {
                throw characterRefused(wildcard);
            }
        }
        return stripped;
    }

    private static void requireNoSeparator(String name, char separator) {
        if (separator != '\0' && name.indexOf(separator) >= 0) {
            throw characterRefused(String.valueOf(separator));
        }
    }

    private static ValidationException characterRefused(String character) {
        return new ValidationException("The folder name holds " + character + ".", "validation.folder.nameCharacter",
                character);
    }

    private static String requireFits(String fullName) {
        if (fullName.length() > MAX_FOLDER_REF_CHARS) {
            throw new ValidationException("The folder's whole name is longer than " + MAX_FOLDER_REF_CHARS + ".",
                    "validation.folder.nameTooLong");
        }
        return fullName;
    }

    /**
     * No other folder may have the name, whatever its case: two folders a screen
     * reader reads the same are one too many. {@code renamed} is the folder being
     * renamed, which may change the case of its own.
     */
    private static void requireFree(List<FolderResponse> listed, String fullName, @Nullable String renamed) {
        if (listed.stream().map(FolderResponse::folderRef)
                .anyMatch(ref -> ref.equalsIgnoreCase(fullName) && !ref.equals(renamed))) {
            throw new ValidationException("Folder " + fullName + " already exists.", "validation.folder.nameTaken");
        }
    }

    private static FolderResponse requireListed(List<FolderResponse> listed, String folderRef) {
        return listed.stream().filter(folder -> folderRef.equals(folder.folderRef())).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Folder '" + folderRef + "' is not in the account's listing.",
                        "error.folder.notFoundOnServer"));
    }

    private static void requireOwnFolder(List<FolderResponse> listed, String folderRef) {
        if (requireListed(listed, folderRef).role() != FolderRole.USER) {
            throw systemFolder(folderRef);
        }
    }

    private static void requireNoSpecialUse(IMAPFolder folder) throws MessagingException {
        if (hasOtherSpecialUse(folder)) {
            throw systemFolder(folder.getFullName());
        }
    }

    /**
     * In one LIST, so that a folder of many subfolders costs no command for each.
     */
    private static void requireNoSpecialUseBelow(IMAPFolder folder) throws MessagingException {
        if (folder.getSeparator() == '\0') {
            return;
        }
        for (Folder below : folder.list("*")) {
            if (below instanceof IMAPFolder imapFolder && hasOtherSpecialUse(imapFolder)) {
                throw holdsSystemFolder(folder.getFullName());
            }
        }
    }

    private static void requireNoSystemFolderAmong(List<FolderResponse> listed, List<String> affected) {
        if (listed.stream().anyMatch(f -> f.role() != FolderRole.USER && affected.contains(f.folderRef()))) {
            throw holdsSystemFolder(affected.getFirst());
        }
    }

    private static boolean hasOtherSpecialUse(IMAPFolder folder) throws MessagingException {
        return Arrays.stream(folder.getAttributes())
                .anyMatch(attribute -> OTHER_SPECIAL_USE.contains(attribute.toLowerCase(Locale.ROOT)));
    }

    private static ValidationException holdsSystemFolder(String folderRef) {
        return new ValidationException("Folder " + folderRef + " holds a system folder.",
                "validation.folder.holdsSystemFolder");
    }

    private static ValidationException systemFolder(String folderRef) {
        return new ValidationException("Folder " + folderRef + " is a system folder.", "validation.folder.system");
    }

    private static void requireNoSubfolders(IMAPFolder folder) throws MessagingException {
        if (folder.getSeparator() != '\0' && folder.list("%").length > 0) {
            throw new ValidationException("Folder " + folder.getFullName() + " has subfolders.",
                    "validation.folder.hasSubfolders");
        }
    }

    private static MailOperationException busy(String folderRef) {
        return new MailOperationException(ErrorCode.FOLDER_BUSY,
                "Folder " + folderRef + " is being synced, or a move out of it or into it waits for the server.",
                HttpStatus.CONFLICT, "error.folder.busy");
    }

    /**
     * The folder's new listing entry; the listing is what the client reads next.
     */
    private static IMAPFolder folder(Store store, String fullName) throws MessagingException {
        if (store.getFolder(fullName) instanceof IMAPFolder folder) {
            return folder;
        }
        throw new MailOperationException(ErrorCode.INTERNAL_ERROR, "Folder " + fullName + " is not an IMAP folder.");
    }

    @FunctionalInterface
    private interface FolderCommand {
        void send(IMAPProtocol protocol) throws ProtocolException;
    }

    /**
     * Sends the command and tells a server that said no from a connection that
     * failed. Not {@code Folder.create}, {@code renameTo} and {@code delete}: they
     * answer {@code false} to a NO and drop what the server said.
     */
    private static void command(IMAPFolder folder, String folderRef, FolderCommand command) {
        try {
            folder.doCommand(protocol -> {
                command.send(protocol);
                return null;
            });
        } catch (MessagingException e) {
            Exception refused = e.getNextException();
            if (refused instanceof CommandFailedException || refused instanceof BadCommandException) {
                throw new MailOperationException(ErrorCode.FOLDER_REFUSED_BY_SERVER,
                        "The server refused the change of folder " + folderRef + ": " + refused.getMessage(),
                        HttpStatus.CONFLICT, "error.folder.refusedByServer");
            }
            throw new MailOperationException(ErrorCode.MAIL_CONNECTION_ERROR,
                    "The change of folder " + folderRef + " failed", e);
        }
    }

    /**
     * Other mail programs and some webmails show only subscribed folders, and a
     * server moves no subscription with a rename. This app lists every folder, so a
     * failure costs it nothing and is only logged.
     */
    private static void subscribe(Store store, String folderRef) {
        try {
            folder(store, folderRef).setSubscribed(true);
        } catch (MessagingException | IllegalStateException e) {
            // The second is what a store that lost its connection answers with.
            log.debug("{} Folder {} could not be subscribed to: {}", LogCategory.IMAP, folderRef, e.getMessage());
        }
    }

    private static void unsubscribe(IMAPFolder folder, String folderRef) {
        try {
            folder.setSubscribed(false);
        } catch (MessagingException e) {
            log.debug("{} Folder {} could not be unsubscribed from: {}", LogCategory.IMAP, folderRef, e.getMessage());
        }
    }

    private static <R> R audited(String action, AccountEntity account, String folder, Supplier<R> change) {
        String maskedEmail = LogMasker.maskEmail(account.getEmail());
        try {
            R result = change.get();
            AuditLog.success(action, maskedEmail, "folder=" + folder
                    + (result instanceof FolderResponse response ? " ref=" + response.folderRef() : ""));
            return result;
        } catch (RuntimeException e) {
            AuditLog.failure(action, maskedEmail, "folder=" + folder + " " + e.getClass().getSimpleName());
            throw e;
        }
    }
}
