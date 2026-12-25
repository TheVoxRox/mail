package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

class FolderListCacheTest {

    private static final Duration TTL = Duration.ofSeconds(30);
    private static final Instant T0 = Instant.parse("2026-05-29T10:00:00Z");

    private static final List<FolderResponse> FOLDERS = List.of(
            new FolderResponse("Inbox", "INBOX", 3, FolderRole.INBOX),
            new FolderResponse("Sent", "Sent", 0, FolderRole.SENT));

    @Test
    @DisplayName("Empty cache returns Optional.empty()")
    void missReturnsEmpty() {
        FolderListCache cache = new FolderListCache(Clock.fixed(T0, ZoneOffset.UTC), TTL);

        assertThat(cache.get(1L)).isEmpty();
    }

    @Test
    @DisplayName("put then get within TTL returns the stored folder list")
    void putThenGetReturnsFolders() {
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        FolderListCache cache = new FolderListCache(movingClock(now), TTL);

        cache.put(7L, FOLDERS);
        now.set(T0.plus(Duration.ofSeconds(15)));

        assertThat(cache.get(7L)).contains(FOLDERS);
    }

    @Test
    @DisplayName("Entry beyond TTL is reported as miss")
    void expiredEntryIsMiss() {
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        FolderListCache cache = new FolderListCache(movingClock(now), TTL);

        cache.put(7L, FOLDERS);
        now.set(T0.plus(TTL).plus(Duration.ofSeconds(1)));

        assertThat(cache.get(7L)).isEmpty();
    }

    /**
     * The boundary belongs in its own test because the comparison is {@code > ttl},
     * not {@code >= ttl} — an entry exactly TTL old is still a hit, and flipping
     * that operator would otherwise only show up as a cache that expires one clock
     * tick early.
     */
    @Test
    @DisplayName("Entry exactly TTL old is still a hit")
    void entryAtExactTtlIsHit() {
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        FolderListCache cache = new FolderListCache(movingClock(now), TTL);

        cache.put(7L, FOLDERS);
        now.set(T0.plus(TTL));

        assertThat(cache.get(7L)).contains(FOLDERS);
    }

    @Test
    @DisplayName("Separate account keys do not collide")
    void keysAreScopedPerAccount() {
        FolderListCache cache = new FolderListCache(Clock.fixed(T0, ZoneOffset.UTC), TTL);
        List<FolderResponse> other = List.of(new FolderResponse("Archive", "Archive", 9, FolderRole.ARCHIVE));

        cache.put(7L, FOLDERS);
        cache.put(8L, other);

        assertThat(cache.get(7L)).contains(FOLDERS);
        assertThat(cache.get(8L)).contains(other);
    }

    @Test
    @DisplayName("invalidate removes the entry")
    void invalidateClearsEntry() {
        FolderListCache cache = new FolderListCache(Clock.fixed(T0, ZoneOffset.UTC), TTL);
        cache.put(7L, FOLDERS);

        cache.invalidate(7L);

        assertThat(cache.get(7L)).isEmpty();
    }

    /**
     * The javadoc on {@code put} promises the snapshot cannot be mutated through
     * the caller's list. Both halves are asserted, because only the second one
     * fails if the defensive copy is dropped: the mutation would then be visible
     * through the cache.
     */
    @Test
    @DisplayName("put copies the caller's list, so a later mutation cannot reach the snapshot")
    void putDefensivelyCopiesTheList() {
        FolderListCache cache = new FolderListCache(Clock.fixed(T0, ZoneOffset.UTC), TTL);
        List<FolderResponse> mutable = new ArrayList<>(FOLDERS);

        cache.put(7L, mutable);
        mutable.add(new FolderResponse("Trash", "Trash", 1, FolderRole.TRASH));

        assertThat(cache.get(7L)).contains(FOLDERS);
        assertThatThrownBy(() -> cache.get(7L).orElseThrow().add(FOLDERS.get(0)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("A listing that does not show a change made here yet is corrected, for a while and for its account alone")
    void correctsAListingThatIsBehind() {
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        FolderListCache cache = new FolderListCache(movingClock(now), TTL);
        FolderResponse old = new FolderResponse("Work", "Work", 0, FolderRole.USER);
        FolderResponse renamed = new FolderResponse("Job", "Job", 0, FolderRole.USER);

        cache.changed(7L, List.of("Work"), List.of(renamed));

        assertThat(cache.isChangedLately(7L)).isTrue();
        assertThat(cache.isChangedLately(8L)).isFalse();
        assertThat(cache.put(7L, List.of(old))).containsExactly(renamed);
        assertThat(cache.get(7L)).contains(List.of(renamed));
        assertThat(cache.put(8L, List.of(old))).containsExactly(old);
        // The server's own answer wins once it has the folder: its count is newer.
        FolderResponse listed = new FolderResponse("Job", "Job", 3, FolderRole.USER);
        assertThat(cache.put(7L, List.of(listed))).containsExactly(listed);

        now.set(T0.plus(FolderListCache.CHANGE_KNOWN_FOR).plusSeconds(1));
        assertThat(cache.isChangedLately(7L)).isFalse();
        assertThat(cache.put(7L, List.of(old))).containsExactly(old);
    }

    @Test
    @DisplayName("The later change of a name holds: a name given back is there, a renamed folder deleted since is not")
    void theLaterChangeHolds() {
        FolderListCache cache = new FolderListCache(Clock.fixed(T0, ZoneOffset.UTC), TTL);
        FolderResponse work = new FolderResponse("Work", "Work", 0, FolderRole.USER);
        FolderResponse job = new FolderResponse("Job", "Job", 0, FolderRole.USER);

        cache.changed(7L, List.of("Work"), List.of(job));
        cache.changed(7L, List.of("Job"), List.of(work));
        assertThat(cache.put(7L, List.of(job))).containsExactly(work);

        cache.changed(7L, List.of("Work"), List.of());
        assertThat(cache.put(7L, List.of(job, work))).isEmpty();

        cache.forget(7L);
        assertThat(cache.put(7L, List.of(job, work))).containsExactly(job, work);
    }

    @Test
    @DisplayName("Only the messages of a folder just changed are read over the connection that changed it")
    void readsAChangedFolderOverTheLaneThatChangedIt() {
        AtomicReference<Instant> now = new AtomicReference<>(T0);
        FolderListCache cache = new FolderListCache(movingClock(now), TTL);

        cache.changed(7L, List.of("Work"), List.of(new FolderResponse("Job", "Job", 0, FolderRole.USER)));

        assertThat(cache.laneToRead(7L, "Job")).isEqualTo(Lane.BACKGROUND);
        assertThat(cache.laneToRead(7L, "INBOX")).as("behind a sync for nothing").isEqualTo(Lane.INTERACTIVE);
        assertThat(cache.laneToRead(8L, "Job")).isEqualTo(Lane.INTERACTIVE);

        now.set(T0.plus(FolderListCache.CHANGE_KNOWN_FOR).plusSeconds(1));
        assertThat(cache.laneToRead(7L, "Job")).isEqualTo(Lane.INTERACTIVE);
    }

    private static Clock movingClock(AtomicReference<Instant> now) {
        return new Clock() {
            @Override
            public Instant instant() {
                return now.get();
            }

            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }
        };
    }
}
