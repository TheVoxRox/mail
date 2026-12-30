package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.mail.dto.MailSummaryResponse;
import org.voxrox.mailbackend.feature.mail.repository.MessageCopyRow;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;

/**
 * Unit tests for {@link MessageService}.
 *
 * Main focus: full-text search ({@code search}) — input sanitization (strips
 * everything except letters/digits/whitespace as protection against FTS5
 * injection and DoS via special syntax), building the prefix-match query for
 * FTS5 ({@code "foo bar"} -> {@code "foo* bar*"}), and the two-step id → DTO
 * load that keeps {@code @Lob} bodies out of the search path while preserving
 * the FTS result order.
 */
@ExtendWith(MockitoExtension.class)
class MessageServiceTest {

    private static final Long ACCOUNT_ID = 5L;

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private PendingServerMoveRepository pendingServerMoveRepository;

    @Mock
    private ExpectedArrivals expectedArrivals;

    @Mock
    private AwaitedAnswers awaitedAnswers;

    @InjectMocks
    private MessageService service;

    private static MailSummaryResponse summary(long id) {
        return new MailSummaryResponse(id, "stable-" + id, "INBOX", "subject-" + id, "sender-" + id, null,
                LocalDateTime.now(), false, false, false, false, null, null, id);
    }

    /** The terms argument of {@code fullTextSearchIds} for these words. */
    private static String terms(String... words) {
        return Arrays.stream(words).map(word -> "\"\\\"" + word + "\\\"*\"").collect(Collectors.joining(",", "[", "]"));
    }

    @Test
    @DisplayName("An answer to a message no folder of the account holds is noted for when it is back, and to one stored there it is not")
    void notesAnAnswerOnlyWhileTheAccountHoldsNoCopy() {
        when(messageRepository.findCopies("<moved@example.com>")).thenReturn(List.of());
        when(messageRepository.findCopies("<here@example.com>"))
                .thenReturn(List.of(new MessageCopyRow("here", ACCOUNT_ID, "INBOX", true)));
        when(messageRepository.findCopies("<elsewhere@example.com>"))
                .thenReturn(List.of(new MessageCopyRow("there", ACCOUNT_ID + 1, "INBOX", true)));

        assertThat(service.markAnsweredByUser(ACCOUNT_ID, "<moved@example.com>")).isEmpty();
        assertThat(service.markAnsweredByUser(ACCOUNT_ID, "<here@example.com>")).isEmpty();

        assertThat(service.markAnsweredByUser(ACCOUNT_ID, "<elsewhere@example.com>")).isEmpty();

        verify(awaitedAnswers).await(ACCOUNT_ID, "<moved@example.com>");
        verify(awaitedAnswers).await(ACCOUNT_ID, "<elsewhere@example.com>");
        verifyNoMoreInteractions(awaitedAnswers);
    }

    @Nested
    @DisplayName("deleteByUser — the record of a move and the row it is taken from")
    class DeleteByUser {

        @Test
        @DisplayName("A recorded move or delete takes the row with it")
        void deletesTheRowOnceRecorded() {
            when(pendingServerMoveRepository.recordMove("moved", "Archive")).thenReturn(1);
            when(pendingServerMoveRepository.recordPurge("purged")).thenReturn(1);

            service.deleteByUser("moved", "Archive");
            service.deleteByUser("purged", null);

            verify(messageRepository).deleteByStableId("moved");
            verify(messageRepository).deleteByStableId("purged");
        }

        @Test
        @DisplayName("A move is noted for the sync of its target, after its record and while the row is there")
        void notesTheMoveForTheSyncOfItsTarget() {
            when(pendingServerMoveRepository.recordMove("moved", "INBOX")).thenReturn(1);
            when(pendingServerMoveRepository.recordPurge("purged")).thenReturn(1);

            service.deleteByUser("moved", "INBOX");
            service.deleteByUser("purged", null);

            InOrder order = inOrder(pendingServerMoveRepository, expectedArrivals, messageRepository);
            order.verify(pendingServerMoveRepository).recordMove("moved", "INBOX");
            order.verify(expectedArrivals).expect("moved");
            order.verify(messageRepository).deleteByStableId("moved");
            verify(expectedArrivals, never()).expect("purged");
        }

        @Test
        @DisplayName("Nothing recorded, because the row has gone, is a message not found, for a move and for a delete")
        void failsWhenNothingWasRecorded() {
            assertThatThrownBy(() -> service.deleteByUser("gone", "Archive"))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> service.deleteByUser("gone", null)).isInstanceOf(ResourceNotFoundException.class);

            verifyNoInteractions(messageRepository);
        }
    }

    @Nested
    @DisplayName("search — full-text search")
    class Search {

        @Test
        @DisplayName("Empty query returns an empty page without hitting the DB")
        void shouldReturnEmptyPageForNullQuery() {
            Page<MailSummaryResponse> result = service.search(ACCOUNT_ID, null, 0, 20);

            assertThat(result.getContent()).isEmpty();
            assertThat(result.getTotalElements()).isZero();
            verifyNoInteractions(messageRepository);
        }

        @Test
        @DisplayName("Whitespace-only query returns an empty page without hitting the DB")
        void shouldReturnEmptyPageForBlankQuery() {
            Page<MailSummaryResponse> result = service.search(ACCOUNT_ID, "   ", 0, 20);

            assertThat(result.getContent()).isEmpty();
            verifyNoInteractions(messageRepository);
        }

        @Test
        @DisplayName("Query with only special characters is emptied by sanitization -> empty page, DB not called")
        void shouldReturnEmptyPageWhenSanitizedQueryIsEmpty() {
            // Everything is non-alphanumeric -> sanitization erases everything ->
            // empty string. Behaves like an empty query.
            Page<MailSummaryResponse> result = service.search(ACCOUNT_ID, "!@#$%^&*()", 0, 20);

            assertThat(result.getContent()).isEmpty();
            verify(messageRepository, never()).fullTextSearchIds(any(String.class), any(Long.class),
                    any(Pageable.class));
        }

        @Test
        @DisplayName("Single-word query -> one prefix term")
        void shouldBuildPrefixQueryForSingleWord() {
            when(messageRepository.fullTextSearchIds(eq(terms("faktura")), eq(ACCOUNT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<Number>(List.of(11L)));
            when(messageRepository.findSummariesByIds(List.of(11L))).thenReturn(List.of(summary(11L)));

            Page<MailSummaryResponse> result = service.search(ACCOUNT_ID, "faktura", 0, 20);

            assertThat(result.getContent()).hasSize(1);
            verify(messageRepository).fullTextSearchIds(eq(terms("faktura")), eq(ACCOUNT_ID),
                    eq(PageRequest.of(0, 20)));
        }

        @Test
        @DisplayName("Multi-word query -> one prefix term per word")
        void shouldBuildPrefixQueryForMultipleWords() {
            when(messageRepository.fullTextSearchIds(any(String.class), eq(ACCOUNT_ID), any(Pageable.class)))
                    .thenReturn(Page.empty());

            service.search(ACCOUNT_ID, "novak faktura", 0, 10);

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(messageRepository).fullTextSearchIds(captor.capture(), eq(ACCOUNT_ID), any(Pageable.class));
            assertThat(captor.getValue()).isEqualTo(terms("novak", "faktura"));
        }

        @Test
        @DisplayName("Special characters are stripped, and an FTS5 operator stays a quoted word")
        void shouldStripSpecialCharactersBeforeBuildingQuery() {
            when(messageRepository.fullTextSearchIds(any(String.class), eq(ACCOUNT_ID), any(Pageable.class)))
                    .thenReturn(Page.empty());

            service.search(ACCOUNT_ID, "foo AND \"bar\"*", 0, 10);

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(messageRepository).fullTextSearchIds(captor.capture(), eq(ACCOUNT_ID), any(Pageable.class));
            assertThat(captor.getValue()).isEqualTo(terms("foo", "AND", "bar"));
        }

        @Test
        @DisplayName("Diacritics (Czech glyphs) are preserved")
        void shouldPreserveUnicodeLetters() {
            when(messageRepository.fullTextSearchIds(any(String.class), eq(ACCOUNT_ID), any(Pageable.class)))
                    .thenReturn(Page.empty());

            service.search(ACCOUNT_ID, "Novák žluťoučký", 0, 10);

            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(messageRepository).fullTextSearchIds(captor.capture(), eq(ACCOUNT_ID), any(Pageable.class));
            // \p{L} in sanitization preserves all Unicode letters including diacritics.
            assertThat(captor.getValue()).isEqualTo(terms("Novák", "žluťoučký"));
        }

        @Test
        @DisplayName("Pagination propagates into Pageable: page=2, size=50")
        void shouldPropagatePagination() {
            when(messageRepository.fullTextSearchIds(any(String.class), eq(ACCOUNT_ID), any(Pageable.class)))
                    .thenReturn(Page.empty());

            service.search(ACCOUNT_ID, "test", 2, 50);

            verify(messageRepository).fullTextSearchIds(eq(terms("test")), eq(ACCOUNT_ID), eq(PageRequest.of(2, 50)));
        }

        @Test
        @DisplayName("Summaries come back in the FTS id order, not the IN-clause order")
        void shouldRestoreFtsOrder() {
            // FTS says newest-first: 30, 10, 20 — returned as Integers, the way the
            // SQLite driver boxes small ids. The IN load returns them in an
            // arbitrary (here ascending) order — the service must normalize the
            // boxes to Long and re-sort.
            when(messageRepository.fullTextSearchIds(eq(terms("test")), eq(ACCOUNT_ID), any(Pageable.class)))
                    .thenReturn(new PageImpl<Number>(List.of(30, 10, 20), PageRequest.of(0, 20), 3));
            when(messageRepository.findSummariesByIds(List.of(30L, 10L, 20L)))
                    .thenReturn(List.of(summary(10L), summary(20L), summary(30L)));

            Page<MailSummaryResponse> result = service.search(ACCOUNT_ID, "test", 0, 20);

            assertThat(result.getContent()).extracting(MailSummaryResponse::id).containsExactly(30L, 10L, 20L);
            assertThat(result.getTotalElements()).isEqualTo(3);
        }
    }
}
