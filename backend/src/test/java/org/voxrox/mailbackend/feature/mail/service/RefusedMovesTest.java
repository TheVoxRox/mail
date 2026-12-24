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

        tellOfBoth();

        assertThat(spared()).as("told; 11 is not back, 12 waits").containsExactlyInAnyOrder(11L, 12L);
    }

    @Test
    @DisplayName("A message a sync brings back while the emptying runs is left alone, told or not")
    void sparesWhatCameBackMeanwhile() {
        tellOfBoth();
        Set<Long> seen = refusedMoves.seen(ACCOUNT_ID, TRASH);
        when(pendingMoves.findRefusedWithRow(ACCOUNT_ID, TRASH)).thenReturn(List.of(back, missing));

        assertThat(refusedMoves.uidsToSpare(ACCOUNT_ID, TRASH, UID_VALIDITY, seen)).containsExactlyInAnyOrder(11L, 12L);
    }

    @Test
    @DisplayName("Moved out and refused once more, the message is left alone once more")
    void aSecondRefusalIsToldAgain() {
        tellOfBoth();

        refusedMoves.refuse(back.getId());

        verify(pendingMoves).markRefused(back.getId());
        assertThat(spared()).contains(10L);
        assertThat(refusedMoves.isSettledByItsRow(back)).isFalse();
    }

    @Test
    @DisplayName("The user is told of the messages the emptying met, and of no other")
    void countsWhatItTells() {
        PendingServerMoveEntity purge = new PendingServerMoveEntity(3L, ACCOUNT_ID, TRASH, UID_VALIDITY, 13L, null);
        PendingServerMoveEntity renumbered = new PendingServerMoveEntity(4L, ACCOUNT_ID, TRASH, UID_VALIDITY - 1, 14L,
                "Archive");
        when(pendingMoves.findRefused(ACCOUNT_ID, TRASH)).thenReturn(List.of(back, missing, purge, renumbered));
        when(pendingMoves.findRefusedWithRow(ACCOUNT_ID, TRASH)).thenReturn(List.of(back, missing));

        assertThat(refusedMoves.tellOfLeft(ACCOUNT_ID, TRASH, UID_VALIDITY, Set.of(10L, 13L, 14L))).isOne();

        assertThat(refusedMoves.seen(ACCOUNT_ID, TRASH)).containsExactly(back.getId());
    }

    @Test
    @DisplayName("A message moved and refused again while the emptying runs is left alone")
    void sparesWhatWasMovedAgainMeanwhile() {
        tellOfBoth();
        Set<Long> seen = refusedMoves.seen(ACCOUNT_ID, TRASH);
        refusedMoves.refuse(back.getId());

        assertThat(refusedMoves.uidsToSpare(ACCOUNT_ID, TRASH, UID_VALIDITY, seen)).contains(10L);
    }

    private void tellOfBoth() {
        refusedMoves.tellOfLeft(ACCOUNT_ID, TRASH, UID_VALIDITY, Set.of(10L, 11L));
    }

    private Set<Long> spared() {
        return refusedMoves.uidsToSpare(ACCOUNT_ID, TRASH, UID_VALIDITY, refusedMoves.seen(ACCOUNT_ID, TRASH));
    }

    private static PendingServerMoveEntity move(long id, long uid) {
        return new PendingServerMoveEntity(id, ACCOUNT_ID, TRASH, UID_VALIDITY, uid, "Archive");
    }
}
