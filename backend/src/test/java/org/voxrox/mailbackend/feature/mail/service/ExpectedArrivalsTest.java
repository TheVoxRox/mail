package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.voxrox.mailbackend.feature.mail.entity.ExpectedArrivalEntity;
import org.voxrox.mailbackend.feature.mail.repository.ExpectedArrivalRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;

@ExtendWith(MockitoExtension.class)
class ExpectedArrivalsTest {

    private static final Long ACCOUNT_ID = 7L;
    private static final String INBOX = "INBOX";
    private static final long MIRRORED_UP_TO = 41L;
    private static final String A = "<a@example.com>";
    private static final String B = "<b@example.com>";

    @Mock
    private ExpectedArrivalRepository repository;
    @Mock
    private MessageRepository messageRepository;

    @InjectMocks
    private ExpectedArrivals expectedArrivals;

    @Test
    @DisplayName("A move is noted for the folders whose new mail is announced, and for no other")
    void notesMovesIntoAnnouncedFolders() {
        expectedArrivals.expect("stable");

        verify(repository).recordMovedIn("stable", Set.of("INBOX", "NEWSLETTERS"));
    }

    @Test
    @DisplayName("Several messages moved at once are all left out, and their notes go")
    void countsEveryMovedMessage() {
        expected(move(1L, A), move(2L, B));
        downloaded(List.of(A, B), B, A);

        assertThat(count()).isEqualTo(2);
        verify(repository).deleteMoves(List.of(1L, 2L));
    }

    @Test
    @DisplayName("One move accounts for one message: another with the same Message-ID has arrived")
    void oneMoveAccountsForOneMessage() {
        expected(move(1L, A));
        downloaded(List.of(A), A, A);

        assertThat(count()).isOne();
    }

    @Test
    @DisplayName("Two moves of messages with the same Message-ID account for both")
    void twoMovesOfOneMessageIdAccountForBoth() {
        expected(move(1L, A), move(2L, A));
        downloaded(List.of(A), A, A);

        assertThat(count()).isEqualTo(2);
    }

    @Test
    @DisplayName("One message meets one note: the second move of its Message-ID, which waits, keeps its own")
    void oneMessageMeetsOneNote() {
        expected(move(1L, A), move(2L, A));
        downloaded(List.of(A), A);
        when(repository.findStillWaiting(ACCOUNT_ID, INBOX)).thenReturn(List.of(2L));

        assertThat(count()).isOne();
        verify(repository).deleteMoves(List.of(1L));
    }

    @Test
    @DisplayName("The note of a move that has ended goes although its message was not met, so it silences nothing later")
    void theNoteOfAnEndedMoveGoes() {
        expected(move(1L, A));
        downloaded(List.of(A));

        assertThat(count()).isZero();
        verify(repository).deleteMoves(List.of(1L));
    }

    @Test
    @DisplayName("The note of a move that waits for the server stays until its message comes")
    void theNoteOfAWaitingMoveStays() {
        expected(move(1L, A));
        downloaded(List.of(A));
        when(repository.findStillWaiting(ACCOUNT_ID, INBOX)).thenReturn(List.of(1L));

        assertThat(count()).isZero();
        verify(repository, never()).deleteMoves(any());
    }

    @Test
    @DisplayName("A message met while its move still waits, its answer lost, is left out, and the note goes")
    void aMessageMetBeforeItsMoveIsKnown() {
        expected(move(1L, A));
        downloaded(List.of(A), A);
        when(repository.findStillWaiting(ACCOUNT_ID, INBOX)).thenReturn(List.of(1L));

        assertThat(count()).isOne();
        verify(repository).deleteMoves(List.of(1L));
    }

    @Test
    @DisplayName("With nothing expected, nothing more is asked")
    void asksNothingMoreWithoutNotes() {
        expected();

        assertThat(count()).isZero();
        verifyNoInteractions(messageRepository);
        verify(repository, never()).deleteMoves(any());
    }

    @Test
    @DisplayName("A database that cannot be read does not fail the sync: the messages count as arrived")
    void aFailureCountsNothing() {
        when(repository.findOfFolder(ACCOUNT_ID, INBOX)).thenThrow(new CannotAcquireLockException("busy"));

        assertThat(count()).isZero();
    }

    /*
     * No connection free for the delete's transaction is a TransactionException,
     * which is no DataAccessException. It used to end the folder's cycle, and the
     * mail it had downloaded was never announced.
     */
    @Test
    @DisplayName("Nor does a delete of the notes that finds no free connection")
    void aDeleteWithoutAConnectionCountsNothing() {
        expected(move(1L, A));
        downloaded(List.of(A), A);
        when(repository.deleteMoves(List.of(1L)))
                .thenThrow(new CannotCreateTransactionException("Connection is not available, request timed out"));

        assertThat(count()).isZero();
    }

    private int count() {
        return expectedArrivals.countDownloaded(ACCOUNT_ID, INBOX, MIRRORED_UP_TO);
    }

    private void expected(ExpectedArrivalEntity... arrivals) {
        when(repository.findOfFolder(ACCOUNT_ID, INBOX)).thenReturn(List.of(arrivals));
    }

    private void downloaded(List<String> asked, String... found) {
        when(messageRepository.findMessageIdsAbove(ACCOUNT_ID, INBOX, MIRRORED_UP_TO, asked))
                .thenReturn(List.of(found));
    }

    private static ExpectedArrivalEntity move(Long moveId, String messageId) {
        return new ExpectedArrivalEntity(moveId, ACCOUNT_ID, INBOX, messageId);
    }
}
