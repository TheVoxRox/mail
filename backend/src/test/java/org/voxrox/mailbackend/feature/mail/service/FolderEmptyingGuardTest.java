package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;

/**
 * The lock a move out of a folder and the start of that folder's emptying share
 * (#1078): no move can be recorded unseen by the emptying.
 */
class FolderEmptyingGuardTest {

    private static final long ACCOUNT_ID = 7L;
    private static final String TRASH = "Trash";

    private final FolderEmptyingGuard guard = new FolderEmptyingGuard();

    @Test
    @DisplayName("Records a move out of a folder no emptying holds")
    void recordsAMoveWhileNoEmptyingRuns() {
        AtomicBoolean recorded = new AtomicBoolean();

        guard.recordMoveOut(ACCOUNT_ID, TRASH, () -> recorded.set(true));

        assertThat(recorded).isTrue();
    }

    @Test
    @DisplayName("Refuses a move out of a folder being emptied, and a second emptying of it, with a 409")
    void refusesWhileTheFolderEmpties() {
        guard.begin(ACCOUNT_ID, TRASH);

        assertThatThrownBy(() -> guard.recordMoveOut(ACCOUNT_ID, TRASH, () -> {
            throw new AssertionError("recorded");
        })).isInstanceOfSatisfying(MailOperationException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getCode()).isEqualTo(ErrorCode.FOLDER_BEING_EMPTIED);
            assertThat(e.getMessageKey()).isEqualTo("error.folder.beingEmptied");
        });
        assertThatThrownBy(() -> guard.begin(ACCOUNT_ID, TRASH)).isInstanceOf(MailOperationException.class);
    }

    @Test
    @DisplayName("Holds only that folder of that account, and only until the emptying ends")
    void holdsOnlyItsFolderAndOnlyMeanwhile() {
        guard.begin(ACCOUNT_ID, TRASH);
        AtomicBoolean otherFolder = new AtomicBoolean();
        AtomicBoolean otherAccount = new AtomicBoolean();
        AtomicBoolean afterwards = new AtomicBoolean();

        guard.recordMoveOut(ACCOUNT_ID, "INBOX", () -> otherFolder.set(true));
        guard.recordMoveOut(ACCOUNT_ID + 1, TRASH, () -> otherAccount.set(true));
        guard.end(ACCOUNT_ID, TRASH);
        guard.recordMoveOut(ACCOUNT_ID, TRASH, () -> afterwards.set(true));

        assertThat(otherFolder).isTrue();
        assertThat(otherAccount).isTrue();
        assertThat(afterwards).isTrue();
    }

    /*
     * The gap the guard closes: a move whose record is under way when the emptying
     * begins must have committed before the emptying reads the waiting moves.
     */
    @Test
    @DisplayName("An emptying begins only once a move already being recorded has committed")
    void beginWaitsForARecordInProgress() throws Exception {
        CountDownLatch recording = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean committed = new AtomicBoolean();
        CompletableFuture<Void> move = CompletableFuture.runAsync(() -> guard.recordMoveOut(ACCOUNT_ID, TRASH, () -> {
            recording.countDown();
            await(release);
            committed.set(true);
        }));
        assertThat(recording.await(5, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Boolean> emptying = CompletableFuture.supplyAsync(() -> {
            guard.begin(ACCOUNT_ID, TRASH);
            return committed.get();
        });

        assertThatThrownBy(() -> emptying.get(300, TimeUnit.MILLISECONDS)).as("begin waits for the record")
                .isInstanceOf(TimeoutException.class);
        release.countDown();
        move.get(5, TimeUnit.SECONDS);
        assertThat(emptying.get(5, TimeUnit.SECONDS)).as("the move had committed when the emptying began").isTrue();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("not released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
