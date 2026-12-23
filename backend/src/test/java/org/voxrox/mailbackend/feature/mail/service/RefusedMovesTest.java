package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;

@DisplayName("RefusedMoves")
class RefusedMovesTest {

    private static final long ACCOUNT_ID = 7L;
    private static final long UID_VALIDITY = 3L;
    private static final String TRASH = "Trash";

    private final PendingServerMoveRepository pendingMoves = mock(PendingServerMoveRepository.class);
    private final RefusedMoves refusedMoves = new RefusedMoves(pendingMoves);

    private final PendingServerMoveEntity back = move(1L, 10L);
    private final PendingServerMoveEntity missing = move(2L, 11L);

    @BeforeEach
    void setUp() {
        when(pendingMoves.findUidsMovedOut(ACCOUNT_ID, TRASH, UID_VALIDITY)).thenReturn(List.of(10L, 11L, 12L));
        when(pendingMoves.findRefused(ACCOUNT_ID, TRASH)).thenReturn(List.of(back, missing));
        when(pendingMoves.findRefusedWithRow(ACCOUNT_ID, TRASH)).thenReturn(List.of(back));
    }

    @Test
    @DisplayName("An emptying takes only a message that is back and that the user was told of")
    void sparesUntilToldAndBack() {
        assertThat(spared()).as("nobody told").containsExactlyInAnyOrder(10L, 11L, 12L);

        refusedMoves.tell(ACCOUNT_ID, TRASH);

        assertThat(spared()).as("told; 11 is not back, 12 waits").containsExactlyInAnyOrder(11L, 12L);
    }

    @Test
    @DisplayName("A message a sync brings back while the emptying runs is left alone, told or not")
    void sparesWhatCameBackMeanwhile() {
        refusedMoves.tell(ACCOUNT_ID, TRASH);
        Set<Long> seen = refusedMoves.seen(ACCOUNT_ID, TRASH);
        when(pendingMoves.findRefusedWithRow(ACCOUNT_ID, TRASH)).thenReturn(List.of(back, missing));

        assertThat(refusedMoves.uidsToSpare(ACCOUNT_ID, TRASH, UID_VALIDITY, seen)).containsExactlyInAnyOrder(11L, 12L);
    }

    @Test
    @DisplayName("Moved out and refused once more, the message is left alone once more")
    void aSecondRefusalIsToldAgain() {
        refusedMoves.tell(ACCOUNT_ID, TRASH);

        refusedMoves.refuse(back.getId());

        verify(pendingMoves).markRefused(back.getId());
        assertThat(spared()).contains(10L);
        assertThat(refusedMoves.isSettledByItsRow(back)).isFalse();
    }

    @Test
    @DisplayName("Only a refused move the user has not seen the message of holds the folder, not a refused delete")
    void whatIsUnseen() {
        PendingServerMoveEntity purge = new PendingServerMoveEntity(3L, ACCOUNT_ID, TRASH, UID_VALIDITY, 13L, null);
        when(pendingMoves.findRefused(ACCOUNT_ID, TRASH)).thenReturn(List.of(back, purge));

        assertThat(refusedMoves.hasUnseen(ACCOUNT_ID, TRASH, Set.of())).isTrue();
        refusedMoves.tell(ACCOUNT_ID, TRASH);
        assertThat(refusedMoves.hasUnseen(ACCOUNT_ID, TRASH, Set.of(back.getId()))).isFalse();
    }

    @Test
    @DisplayName("A message moved and refused again while the emptying runs is left alone")
    void sparesWhatWasMovedAgainMeanwhile() {
        refusedMoves.tell(ACCOUNT_ID, TRASH);
        Set<Long> seen = refusedMoves.seen(ACCOUNT_ID, TRASH);
        refusedMoves.refuse(back.getId());

        assertThat(refusedMoves.uidsToSpare(ACCOUNT_ID, TRASH, UID_VALIDITY, seen)).contains(10L);
        assertThat(refusedMoves.hasUnseen(ACCOUNT_ID, TRASH, seen)).isTrue();
    }

    private Set<Long> spared() {
        return refusedMoves.uidsToSpare(ACCOUNT_ID, TRASH, UID_VALIDITY, refusedMoves.seen(ACCOUNT_ID, TRASH));
    }

    private static PendingServerMoveEntity move(long id, long uid) {
        return new PendingServerMoveEntity(id, ACCOUNT_ID, TRASH, UID_VALIDITY, uid, "Archive");
    }
}
