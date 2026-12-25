package org.voxrox.mailbackend.feature.mail.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

/**
 * In-memory TTL cache of the folder list (structure + unread counts) per
 * account. Companion of {@link FolderCountCache}, same design.
 *
 * <p>
 * A cold {@code getFolders} costs one IMAP LIST plus one STATUS round-trip per
 * folder ({@code getUnreadMessageCount} on a closed folder), all serialized
 * behind the per-account connection lock — seconds on accounts with many
 * folders. The list is requested often: the sidebar refreshes after every
 * {@code sync_completed} and after every delete/move, and
 * {@code MailFacade.moveToFolder} re-lists folders to validate the target — a
 * bulk move fires that validation once per message. The cache collapses those
 * bursts into a single IMAP round-trip per TTL window.
 *
 * <p>
 * Freshness: {@code MailSyncEventListener} invalidates the account's entry on
 * every completed folder cycle <em>before</em> broadcasting the SSE event, so
 * the client-triggered refresh always re-reads from IMAP after a sync.
 * {@code ImapActionService} invalidates after server-side moves and flag
 * changes land, so the next natural refresh reflects them. Within the TTL a
 * badge can lag behind by at most {@code DEFAULT_TTL} — the pre-cache behavior
 * was already racy there, because the STATUS read raced the asynchronous
 * server-side action.
 *
 * <p>
 * A folder the user made, renamed or deleted here is kept in mind for
 * {@link #CHANGE_KNOWN_FOR}, and every listing stored meanwhile is corrected by
 * it: Gmail shows such a change at once only to the connection that made it. A
 * listing over the account's other connection still held the old name of a
 * folder just renamed (measured 2026-12-25, #973).
 *
 * <p>
 * Lost on restart by design; repopulated by the first folder listing.
 */
@Component
public class FolderListCache {

    private static final Duration DEFAULT_TTL = Duration.ofSeconds(30);

    /** Within 39 s of the rename measured, the other connection had it. */
    static final Duration CHANGE_KNOWN_FOR = Duration.ofMinutes(2);

    private final ConcurrentHashMap<Long, Map<String, Change>> changes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Snapshot> snapshots = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;

    public FolderListCache() {
        this(Clock.systemUTC(), DEFAULT_TTL);
    }

    // Package-private constructor for tests with injectable Clock + TTL.
    FolderListCache(Clock clock, Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    /**
     * Returns the cached folder list if a recent snapshot exists, otherwise empty.
     * Expired entries are not removed eagerly — they are overwritten on the next
     * {@link #put} or simply ignored on read.
     */
    public Optional<List<FolderResponse>> get(long accountId) {
        Snapshot snap = snapshots.get(accountId);
        if (snap == null) {
            return Optional.empty();
        }
        if (Duration.between(snap.timestamp(), clock.instant()).compareTo(ttl) > 0) {
            return Optional.empty();
        }
        return Optional.of(snap.folders());
    }

    /**
     * Stores or refreshes the folder list snapshot. The list is defensively copied
     * to an immutable view so a later caller cannot mutate a shared snapshot.
     *
     * @return the list as stored, with the folders changed here lately as they are
     */
    public List<FolderResponse> put(long accountId, List<FolderResponse> folders) {
        List<FolderResponse> corrected = corrected(accountId, folders);
        snapshots.put(accountId, new Snapshot(corrected, clock.instant()));
        return corrected;
    }

    /**
     * The server has carried out a change of folders: {@code gone} are the names it
     * no longer has, {@code present} the folders it has instead. Call it once per
     * change; for a name in both, {@code present} holds.
     */
    public void changed(long accountId, Collection<String> gone, Collection<FolderResponse> present) {
        Instant now = clock.instant();
        changes.compute(accountId, (_, known) -> {
            Map<String, Change> updated = known == null ? new HashMap<>() : new HashMap<>(known);
            updated.values().removeIf(change -> isOver(change, now));
            gone.forEach(folderRef -> updated.put(folderRef, new Change(null, now)));
            present.forEach(folder -> updated.put(folder.folderRef(), new Change(folder, now)));
            return Map.copyOf(updated);
        });
        snapshots.remove(accountId);
    }

    /**
     * Whether another connection of the account may still show the folders as they
     * were.
     */
    public boolean isChangedLately(long accountId) {
        Instant now = clock.instant();
        return changes.getOrDefault(accountId, Map.of()).values().stream().anyMatch(change -> !isOver(change, now));
    }

    /**
     * The lane to read a message of the folder on while the user waits. A folder
     * made or renamed here lately is read over the connection that changed it: the
     * other one may not know the name yet, or still know another folder by it,
     * whose message with the same UID would then be shown and stored as this one's.
     * So it is not tried first. The price is a wait behind a running sync.
     */
    Lane laneToRead(long accountId, String folderRef) {
        Change change = changes.getOrDefault(accountId, Map.of()).get(folderRef);
        return change == null || isOver(change, clock.instant()) ? Lane.INTERACTIVE : Lane.BACKGROUND;
    }

    private List<FolderResponse> corrected(long accountId, List<FolderResponse> listed) {
        Instant now = clock.instant();
        List<FolderResponse> result = new ArrayList<>(listed);
        changes.getOrDefault(accountId, Map.of()).forEach((folderRef, change) -> {
            FolderResponse present = change.folder();
            if (isOver(change, now)) {
                return;
            }
            if (present == null) {
                result.removeIf(folder -> folder.folderRef().equals(folderRef));
            } else if (result.stream().noneMatch(folder -> folder.folderRef().equals(folderRef))) {
                result.add(present);
            }
        });
        return List.copyOf(result);
    }

    private static boolean isOver(Change change, Instant now) {
        return Duration.between(change.at(), now).compareTo(CHANGE_KNOWN_FOR) > 0;
    }

    /**
     * Drops the cached entry, e.g. after a sync cycle or a server-side action that
     * changed folder contents. What was changed here lately stays known.
     */
    public void invalidate(long accountId) {
        snapshots.remove(accountId);
    }

    /** Drops everything about the account, when it is deleted. */
    public void forget(long accountId) {
        snapshots.remove(accountId);
        changes.remove(accountId);
    }

    /**
     * A folder as the server has it since the change, or {@code null} for a name it
     * no longer has.
     */
    private record Change(@Nullable FolderResponse folder, Instant at) {
    }

    private record Snapshot(List<FolderResponse> folders, Instant timestamp) {
    }
}
