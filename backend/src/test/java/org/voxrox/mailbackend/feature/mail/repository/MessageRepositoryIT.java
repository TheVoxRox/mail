package org.voxrox.mailbackend.feature.mail.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.Sql.ExecutionPhase;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.entity.MailServerConfig;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.MailSummaryResponse;
import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;
import org.voxrox.mailbackend.feature.mail.entity.AttachmentEntity;
import org.voxrox.mailbackend.feature.mail.entity.ExpectedArrivalEntity;
import org.voxrox.mailbackend.feature.mail.entity.FolderSyncStateEntity;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.entity.PendingFlagWriteEntity;
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;
import org.voxrox.mailbackend.feature.mail.service.AwaitedAnswers;
import org.voxrox.mailbackend.feature.mail.service.ExpectedArrivals;
import org.voxrox.mailbackend.feature.mail.service.MessageService;

/**
 * Integration tests for {@link MessageRepository} against a real SQLite +
 * Flyway schema. They cover what mock-based unit tests structurally cannot: the
 * actual SQL of {@link MessageRepository#findMergeableOrphanThreadIds}, which
 * drives late-arriving-parent reconciliation in {@code ThreadingService}.
 * <p>
 * Regression context: the original query matched only
 * {@code thread_root_message_id = :messageId}. A genuine orphan child (a reply
 * that arrived before its parent) is rooted at its <em>own</em> Message-ID, so
 * that predicate never matched it and reconciliation silently no-opped for the
 * canonical case. {@link #inReplyToMatchFindsLateParentOrphan()} is the guard.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("it")
@Sql(statements = {"DELETE FROM messages", "DELETE FROM account_credentials", "DELETE FROM accounts",
        "DELETE FROM mail_providers"}, executionPhase = ExecutionPhase.BEFORE_TEST_METHOD)
class MessageRepositoryIT {

    private static final Path DB_DIR = Path
            .of("target", "test-tmp", "MessageRepositoryIT", UUID.randomUUID().toString()).toAbsolutePath().normalize();

    @DynamicPropertySource
    static void configureSqliteDatasource(DynamicPropertyRegistry registry) {
        try {
            Files.createDirectories(DB_DIR);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot create directory for SQLite test DB: " + DB_DIR, e);
        }
        Path dbFile = DB_DIR.resolve("test.db");
        registry.add("spring.datasource.url",
                () -> "jdbc:sqlite:" + dbFile.toAbsolutePath() + "?foreign_keys=ON&busy_timeout=5000");
    }

    @Autowired
    private MessageRepository messageRepository;
    @Autowired
    private AccountRepository accountRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PendingFlagWriteRepository pendingFlagWrites;
    @Autowired
    private PendingServerMoveRepository pendingMoves;
    @Autowired
    private ExpectedArrivalRepository expectedArrivals;
    @Autowired
    private FolderSyncStateRepository syncStates;

    @Test
    @DisplayName("In-Reply-To match finds a genuine late-arriving-parent orphan (the root-only query missed it)")
    void inReplyToMatchFindsLateParentOrphan() {
        AccountEntity account = newAccount("late@example.com");
        // Orphan child: it replied to <p@example.com> before that parent arrived, so
        // startNewThread rooted it at its OWN Message-ID, not at <p@example.com>. The
        // former threadRootMessageId-only lookup could never discover it.
        newMessage(account, 1L, "<c@example.com>", "<p@example.com>", "T-child", "<c@example.com>");

        List<String> mergeable = messageRepository.findMergeableOrphanThreadIds(account.getId(), "<p@example.com>",
                "T-parent");

        assertThat(mergeable).containsExactly("T-child");
    }

    @Test
    @DisplayName("Root match still finds a cross-folder duplicate sharing the same root Message-ID")
    void rootMatchFindsCrossFolderDuplicate() {
        AccountEntity account = newAccount("dupe@example.com");
        // A copy that became a root on its own (e.g. Gmail INBOX + All Mail), rooted
        // at <p@example.com> with no In-Reply-To.
        newMessage(account, 1L, "<p@example.com>", null, "T-dup", "<p@example.com>");

        List<String> mergeable = messageRepository.findMergeableOrphanThreadIds(account.getId(), "<p@example.com>",
                "T-new");

        assertThat(mergeable).containsExactly("T-dup");
    }

    @Test
    @DisplayName("Excludes the caller's own thread and never crosses account boundaries")
    void excludesOwnThreadAndOtherAccounts() {
        AccountEntity account = newAccount("scope@example.com");
        AccountEntity other = newAccount("other@example.com");

        // Matches In-Reply-To but lives in the excluded (new arrival's own) thread.
        newMessage(account, 1L, "<c@example.com>", "<p@example.com>", "T-self", "<c@example.com>");
        // Matches In-Reply-To but belongs to a different account → out of scope.
        newMessage(other, 1L, "<c2@example.com>", "<p@example.com>", "T-other-acct", "<c2@example.com>");

        List<String> mergeable = messageRepository.findMergeableOrphanThreadIds(account.getId(), "<p@example.com>",
                "T-self");

        assertThat(mergeable).isEmpty();
    }

    /**
     * FTS trigger guard: the V1 {@code messages_au} trigger is scoped via
     * {@code AFTER UPDATE OF subject, sender, body_text, recipients_*}, and the
     * entity carries {@code @DynamicUpdate} so flag-only flushes never mention
     * those columns. These tests pin both directions of that contract against the
     * real SQLite schema: a flag-only UPDATE leaves the index intact and
     * searchable, while a content UPDATE re-tokenizes it.
     */
    @Test
    @DisplayName("Flag-only UPDATE keeps the FTS index intact — the message stays searchable by its content")
    void flagOnlyUpdateKeepsFtsIndexConsistent() {
        AccountEntity account = newAccount("fts-flags@example.com");
        MessageEntity message = newMessage(account, 1L, "<f@example.com>", null, "T-fts", "<f@example.com>");
        message.setContent("unikatnislovo obsah zpravy");
        messageRepository.saveAndFlush(message);

        messageRepository.updateSeenStatus(message.getStableId(), true);

        List<Number> hits = messageRepository.fullTextSearchIds("[\"unikatnislovo*\"]", account.getId(),
                org.springframework.data.domain.PageRequest.of(0, 10)).getContent();
        assertThat(hits).extracting(Number::longValue).containsExactly(message.getId());
    }

    /*
     * A mailing brings many messages of one second. With the time alone to go by,
     * nothing said which of them comes first, so two pages could share one.
     */
    @Test
    @DisplayName("Messages received at the same moment are listed and found newest first, the later id ahead")
    void sameMomentIsOrderedById() {
        AccountEntity account = newAccount("ties@example.com");
        LocalDateTime moment = LocalDateTime.of(2026, 12, 1, 8, 0);
        List<Long> newestFirst = new ArrayList<>();
        for (long uid = 1; uid <= 6; uid++) {
            MessageEntity message = newMessage(account, uid, "<tie" + uid + "@example.com>", null, "T-tie" + uid,
                    "<tie" + uid + "@example.com>");
            message.setReceivedAt(moment);
            message.setContent("stejnachvile");
            messageRepository.saveAndFlush(message);
            newestFirst.addFirst(message.getId());
        }

        List<Long> listed = new ArrayList<>();
        List<Long> found = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            var pageable = org.springframework.data.domain.PageRequest.of(page, 2);
            messageRepository.findSummariesByAccountAndFolder(account.getId(), "INBOX", pageable)
                    .forEach(summary -> listed.add(summary.id()));
            messageRepository.fullTextSearchIds("[\"stejnachvile*\"]", account.getId(), pageable)
                    .forEach(id -> found.add(id.longValue()));
        }

        assertThat(listed).isEqualTo(newestFirst);
        assertThat(found).isEqualTo(newestFirst);
    }

    @Test
    @DisplayName("Content UPDATE re-tokenizes the FTS index — old term stops matching, new term matches")
    void contentUpdateReindexesFts() {
        AccountEntity account = newAccount("fts-content@example.com");
        MessageEntity message = newMessage(account, 1L, "<g@example.com>", null, "T-fts2", "<g@example.com>");
        message.setContent("staryobsah zpravy");
        messageRepository.saveAndFlush(message);

        message.setContent("novyobsah zpravy");
        messageRepository.saveAndFlush(message);

        var pageable = org.springframework.data.domain.PageRequest.of(0, 10);
        assertThat(messageRepository.fullTextSearchIds("[\"staryobsah*\"]", account.getId(), pageable).getContent())
                .isEmpty();
        assertThat(messageRepository.fullTextSearchIds("[\"novyobsah*\"]", account.getId(), pageable).getContent())
                .extracting(Number::longValue).containsExactly(message.getId());
    }

    @Test
    @DisplayName("An HTML body is searchable by its visible text only, not by its markup, links or inline images")
    void htmlBodyIsIndexedByVisibleTextOnly() {
        AccountEntity account = newAccount("fts-html@example.com");
        MessageEntity message = newMessage(account, 1L, "<h@example.com>", null, "T-fts3", "<h@example.com>");
        message.setContent("""
                <table width="100%" cellpadding="0"><tbody><tr>
                <td>prvnibunka</td><td>druhabunka</td>
                </tr></tbody></table>
                <p><a href="https://odkazdomena.example/cesta">textodkazu</a></p>
                <img src="data:image/png;base64,QmFzZTY0b2JyYXplaw==">
                """);
        messageRepository.saveAndFlush(message);

        var pageable = org.springframework.data.domain.PageRequest.of(0, 10);
        // The visible words are found, including the second of two adjacent cells,
        // which only works if the cells' text did not run together into one token.
        for (String visible : List.of("prvnibunka*", "druhabunka*", "textodkazu*")) {
            assertThat(messageRepository.fullTextSearchIds("[\"" + visible + "\"]", account.getId(), pageable)
                    .getContent()).as(visible).extracting(Number::longValue).containsExactly(message.getId());
        }
        // Element and attribute names, a link's address and an inline image's
        // base64 are not the message's words.
        for (String markup : List.of("tbody*", "cellpadding*", "width*", "odkazdomena*", "QmFzZTY0b2JyYXplaw*")) {
            assertThat(
                    messageRepository.fullTextSearchIds("[\"" + markup + "\"]", account.getId(), pageable).getContent())
                    .as(markup).isEmpty();
        }
        assertThat(message.getBodyText()).isEqualTo("prvnibunka druhabunka textodkazu");
    }

    /*
     * Attachment names in the search (#1129), through MessageService so that the
     * words go the whole way: its splitting, FTS5's own tokenizer and the count of
     * matched terms are what decide a hit, and a mocked repository has none of
     * them.
     */

    @Test
    @DisplayName("A message nobody opened is found by its attachment's name, by any part of it")
    void attachmentNameFindsItsMessage() {
        AccountEntity account = newAccount("fts-att@example.com");
        MessageEntity message = withAttachment(account, 1L, "Faktura_2025-001.pdf", "application/pdf");
        withAttachment(account, 2L, "smlouva.docx", "application/octet-stream");

        for (String query : List.of("faktura", "Faktura_2025-001.pdf", "2025", "001", "faktura.pdf", "FAKT")) {
            assertThat(searchIds(account, query)).as(query).containsExactly(message.getId());
        }
        assertThat(searchIds(account, "faktura docx")).isEmpty();
    }

    @Test
    @DisplayName("A word in an attachment's name and a word in the sender find the message together")
    void wordsMatchAcrossTheMessageAndItsAttachments() {
        AccountEntity account = newAccount("fts-across@example.com");
        MessageEntity message = withAttachment(account, 1L, "faktura.pdf", "application/pdf");
        message.setSender("Jan Novak <jan.novak@example.com>");
        attach(message, "priloha.pdf", "application/pdf");
        messageRepository.saveAndFlush(message);
        MessageEntity other = withAttachment(account, 2L, "faktura.pdf", "application/pdf");

        assertThat(searchIds(account, "faktura novak")).containsExactly(message.getId());
        // One word in one attachment, the other in another; "pdf" is in both and
        // still counts once.
        assertThat(searchIds(account, "priloha faktura pdf")).containsExactly(message.getId());
        assertThat(searchIds(account, "faktura")).containsExactlyInAnyOrder(message.getId(), other.getId());
        assertThat(searchIds(account, "faktura faktura")).containsExactlyInAnyOrder(message.getId(), other.getId());
        assertThat(searchIds(account, "novak nikdo")).isEmpty();
    }

    @Test
    @DisplayName("A picture named by the mail program is not searched; a photo the sender named is")
    void generatedPictureNamesAreNotSearched() {
        AccountEntity account = newAccount("fts-inline@example.com");
        withAttachment(account, 1L, "image001.png", "image/png");
        withAttachment(account, 2L, "Outlook-x1y2z3w4.png", "image/png");
        MessageEntity photo = withAttachment(account, 3L, "dovolena.png", "image/png");
        MessageEntity document = withAttachment(account, 4L, "image001.pdf", "application/pdf");

        assertThat(searchIds(account, "png")).containsExactly(photo.getId());
        assertThat(searchIds(account, "image001")).containsExactly(document.getId());
        assertThat(searchIds(account, "outlook")).isEmpty();
    }

    @Test
    @DisplayName("A picture a person named after Outlook is searched")
    void picturesNamedAfterOutlookAreSearched() {
        AccountEntity account = newAccount("fts-outlook@example.com");
        withAttachment(account, 1L, "Outlook-ab12cd34.PNG", "image/png");
        List<Long> named = new ArrayList<>();
        long uid = 2L;
        for (String name : List.of("outlook-chyba.png", "Outlook-2026.png", "outlook-chyba 2.png", "outlook-krok-1.png",
                "outlook-p\u0159ehled.png", "outlook-verze2.png", "outlook-screenshot2.png", "outlook-kalendar.png",
                "outlook-20261223.png", "outlook-verze2ab.v2.png")) {
            named.add(withAttachment(account, uid++, name, "image/png").getId());
        }

        assertThat(searchIds(account, "outlook")).containsExactlyInAnyOrderElementsOf(named);
        assertThat(searchIds(account, "chyba")).hasSize(2);
    }

    @Test
    @DisplayName("An attachment leaves the index with its message, and another account's is not found")
    void attachmentNamesFollowTheirMessage() {
        AccountEntity account = newAccount("fts-gone@example.com");
        AccountEntity other = newAccount("fts-other@example.com");
        MessageEntity message = withAttachment(account, 1L, "faktura.pdf", "application/pdf");
        attach(message, "image001.png", "image/png");
        messageRepository.saveAndFlush(message);
        withAttachment(other, 1L, "faktura.pdf", "application/pdf");
        assertThat(searchIds(account, "faktura")).containsExactly(message.getId());

        messageRepository.deleteByStableId(message.getStableId());
        entityManager.flush();

        assertThat(searchIds(account, "faktura")).isEmpty();
        assertThat(entityManager
                .createNativeQuery("SELECT count(*) FROM attachment_search WHERE attachment_search MATCH 'faktura'")
                .getSingleResult()).as("the other account's row alone").isEqualTo(1);
        // Fails when the index and attachment_names no longer say the same.
        entityManager
                .createNativeQuery(
                        "INSERT INTO attachment_search(attachment_search, rank) VALUES('integrity-check', 1)")
                .executeUpdate();
    }

    @Test
    @DisplayName("A word FTS5 reserves is searched for as a word")
    void reservedWordsAreWords() {
        AccountEntity account = newAccount("fts-reserved@example.com");
        MessageEntity message = newMessage(account, 1L, "<r@example.com>", null, "T-r", "<r@example.com>");
        message.setSubject("Rock and roll, or not near");
        messageRepository.saveAndFlush(message);

        assertThat(searchIds(account, "rock AND roll")).containsExactly(message.getId());
        assertThat(searchIds(account, "OR NOT NEAR")).containsExactly(message.getId());
    }

    private List<Long> searchIds(AccountEntity account, String query) {
        return new MessageService(messageRepository, pendingFlagWrites, pendingMoves,
                new ExpectedArrivals(expectedArrivals, messageRepository), mock(AwaitedAnswers.class))
                .search(account.getId(), query, 0, 10).map(MailSummaryResponse::id).getContent();
    }

    private MessageEntity withAttachment(AccountEntity account, long uid, String fileName, String contentType) {
        MessageEntity message = newMessage(account, uid, "<att" + uid + "@example.com>", null, "T-att" + uid,
                "<att" + uid + "@example.com>");
        attach(message, fileName, contentType);
        return messageRepository.saveAndFlush(message);
    }

    private static void attach(MessageEntity message, String fileName, String contentType) {
        AttachmentEntity attachment = new AttachmentEntity();
        attachment.setPartPath(String.valueOf(message.getAttachments().size() + 2));
        attachment.setFileName(fileName);
        attachment.setContentType(contentType);
        message.addAttachment(attachment);
    }

    @Test
    @DisplayName("Conversation grouping: newest representative per thread, folder-scoped counts, newest-first order")
    void conversationGroupingReturnsRepresentativesAndCounts() {
        AccountEntity account = newAccount("conv@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        // Thread A (INBOX): two messages, the newer one unread.
        MessageEntity aFirst = newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), true);
        MessageEntity aLatest = newConversationMessage(account, 2L, "INBOX", "TA", base.plusMinutes(5), false);
        // Thread B (INBOX): one read message.
        MessageEntity bOnly = newConversationMessage(account, 3L, "INBOX", "TB", base.plusMinutes(3), true);
        // Unthreaded singleton (thread_id NULL) — must group on its own stable id.
        MessageEntity singleton = newConversationMessage(account, 4L, "INBOX", null, base.plusMinutes(2), false);
        // Same thread A but a different folder — must not leak into the INBOX view.
        newConversationMessage(account, 5L, "Archive", "TA", base.plusMinutes(9), false);

        List<Object[]> rows = messageRepository.findConversationRepresentatives(account.getId(), "INBOX", 10, 0L);
        long total = messageRepository.countConversationsByAccountAndFolder(account.getId(), "INBOX");

        assertThat(total).isEqualTo(3L);
        assertThat(rows).hasSize(3);
        // Ordered by representative received_at DESC: A (+5), B (+3), singleton (+2).
        assertConversationRow(rows.get(0), aLatest.getId(), 2, 1);
        assertConversationRow(rows.get(1), bOnly.getId(), 1, 0);
        assertConversationRow(rows.get(2), singleton.getId(), 1, 1);
        // The messages behind each row: this folder's own, not the archived one.
        assertThat(((String) rows.get(0)[3]).split(",")).containsExactlyInAnyOrder(aFirst.getStableId(),
                aLatest.getStableId());
        assertThat(rows.get(1)[3]).isEqualTo(bOnly.getStableId());
        assertThat(rows.get(2)[3]).isEqualTo(singleton.getStableId());
    }

    @Test
    @DisplayName("Conversation grouping: an unthreaded message heads the page and the threads below it keep their ids")
    void unthreadedMessageHeadsThePage() {
        AccountEntity account = newAccount("conv-head@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        MessageEntity threaded = newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), true);
        MessageEntity singleton = newConversationMessage(account, 2L, "INBOX", null, base.plusMinutes(5), true);

        // The type of a column is read from its first row: a null there made the
        // ids below it a number, and the whole listing failed.
        List<Object[]> rows = messageRepository.findConversationRepresentatives(account.getId(), "INBOX", 10, 0L);

        assertThat(rows).extracting(r -> r[3]).containsExactly(singleton.getStableId(), threaded.getStableId());
    }

    @Test
    @DisplayName("Conversation grouping: LIMIT/OFFSET paginate conversations, not raw rows")
    void conversationGroupingPaginates() {
        AccountEntity account = newAccount("conv-page@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), false);
        newConversationMessage(account, 2L, "INBOX", "TA", base.plusMinutes(5), false); // A newest
        newConversationMessage(account, 3L, "INBOX", "TB", base.plusMinutes(3), false); // B
        newConversationMessage(account, 4L, "INBOX", "TC", base.plusMinutes(2), false); // C

        // Order by newest representative: A(+5), B(+3), C(+2).
        List<Object[]> page0 = messageRepository.findConversationRepresentatives(account.getId(), "INBOX", 2, 0L);
        List<Object[]> page1 = messageRepository.findConversationRepresentatives(account.getId(), "INBOX", 2, 2L);

        assertThat(page0).hasSize(2);
        assertThat(page1).hasSize(1);
        assertThat(messageRepository.countConversationsByAccountAndFolder(account.getId(), "INBOX")).isEqualTo(3L);
    }

    @Test
    @DisplayName("Conversation grouping: two unthreaded rows stay separate (COALESCE key never merges NULLs)")
    void unthreadedMessagesDoNotMerge() {
        AccountEntity account = newAccount("conv-null@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        newConversationMessage(account, 1L, "INBOX", null, base.plusMinutes(1), false);
        newConversationMessage(account, 2L, "INBOX", null, base.plusMinutes(2), false);

        List<Object[]> rows = messageRepository.findConversationRepresentatives(account.getId(), "INBOX", 10, 0L);

        assertThat(messageRepository.countConversationsByAccountAndFolder(account.getId(), "INBOX")).isEqualTo(2L);
        assertThat(rows).hasSize(2);
        // Each unthreaded row is its own singleton conversation of exactly one message.
        assertThat(rows).allSatisfy(r -> assertThat(((Number) r[1]).intValue()).isEqualTo(1));
    }

    @Test
    @DisplayName("Cross-folder listing: the page query stays folder-scoped, the size query spans folders minus trash")
    void crossFolderListingPairsFolderPageWithCrossFolderSize() {
        AccountEntity account = newAccount("xf@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        // Thread A: two INBOX messages, a newer sent reply, and a trashed member.
        newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), true);
        MessageEntity aInboxNewest = newConversationMessage(account, 2L, "INBOX", "TA", base.plusMinutes(5), false);
        newConversationMessage(account, 3L, "sent", "TA", base.plusMinutes(9), true);
        newConversationMessage(account, 4L, "trash", "TA", base.plusMinutes(11), false);
        // Thread B lives only in sent — must not appear in the INBOX view.
        newConversationMessage(account, 5L, "sent", "TB", base.plusMinutes(3), false);

        // The page is the plain folder-scoped query in cross-folder mode too: the
        // representative is the newest INBOX member (not the newer sent reply), the
        // sent-only thread stays out, and unread counts only this folder.
        List<Object[]> rows = messageRepository.findConversationRepresentatives(account.getId(), "INBOX", 10, 0L);
        assertThat(rows).hasSize(1);
        assertConversationRow(rows.get(0), aInboxNewest.getId(), 2, 1);

        // Only messageCount is recomputed across folders: 2 INBOX + 1 sent, trash out.
        assertThat(crossFolderSizes(account, List.of("TA", "TB"), List.of("", "trash"))).containsEntry("TA", 3);
    }

    @Test
    @DisplayName("Cross-folder sizes: only the requested threads come back, and only from allowed folders")
    void crossFolderSizesAreScopedToRequestedThreads() {
        AccountEntity account = newAccount("xf-scope@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), true);
        newConversationMessage(account, 2L, "sent", "TB", base.plusMinutes(2), true);
        // Thread C exists only in the trash — excluded, so it cannot answer at all.
        newConversationMessage(account, 3L, "trash", "TC", base.plusMinutes(3), true);

        Map<String, Integer> sizes = crossFolderSizes(account, List.of("TA", "TC"), List.of("", "trash"));

        assertThat(sizes).containsOnlyKeys("TA");
        assertThat(sizes).containsEntry("TA", 1);
    }

    @Test
    @DisplayName("Page order follows the in-folder representative, not a newer member in another folder")
    void conversationPageOrdersByFolderRepresentative() {
        AccountEntity account = newAccount("xf-order@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        // Thread A: INBOX member old, sent member newest overall.
        MessageEntity aInbox = newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), true);
        newConversationMessage(account, 2L, "sent", "TA", base.plusMinutes(10), true);
        // Thread B: only INBOX, newer than A's INBOX member.
        MessageEntity bInbox = newConversationMessage(account, 3L, "INBOX", "TB", base.plusMinutes(5), true);

        List<Object[]> rows = messageRepository.findConversationRepresentatives(account.getId(), "INBOX", 10, 0L);

        // This invariant is what lets the cross-folder mode reuse the folder-scoped
        // page: A's newer sent reply must not float A above B.
        assertThat(rows).hasSize(2);
        assertConversationRow(rows.get(0), bInbox.getId(), 1, 0);
        assertConversationRow(rows.get(1), aInbox.getId(), 1, 0);
    }

    @Test
    @DisplayName("Subject-norm lookup: newest same-norm threaded message inside the window, self excluded")
    void subjectNormLookupFindsNewestInWindow() {
        AccountEntity account = newAccount("norm@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 3, 1, 10, 0);
        MessageEntity older = newConversationMessage(account, 1L, "INBOX", "TA", base.minusDays(5), true);
        older.setSubjectNorm("vylet na hory");
        MessageEntity newer = newConversationMessage(account, 2L, "sent", "TA", base.minusDays(1), true);
        newer.setSubjectNorm("vylet na hory");
        // Same norm but outside the window — must not match.
        MessageEntity ancient = newConversationMessage(account, 3L, "INBOX", "TB", base.minusDays(90), true);
        ancient.setSubjectNorm("vylet na hory");
        messageRepository.saveAllAndFlush(List.of(older, newer, ancient));

        List<MessageEntity> hits = messageRepository.findNewestThreadedBySubjectNorm(account.getId(), "vylet na hory",
                -1L, base.minusDays(30), base.plusDays(30), org.springframework.data.domain.PageRequest.of(0, 1));

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).getId()).isEqualTo(newer.getId());
    }

    @Test
    @DisplayName("Cross-folder sizes: one mail stored in two folders (Gmail INBOX + All Mail) counts once")
    void crossFolderSizesCountCopiesOnce() {
        AccountEntity account = newAccount("gmail-dupe@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        // Same Message-ID, same thread, two folders — exactly what Gmail mirrors
        // once All Mail has been visited.
        withMessageId(newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), true), "<a@example.com>");
        withMessageId(newConversationMessage(account, 2L, "All Mail", "TA", base.plusMinutes(1), true),
                "<a@example.com>");
        withMessageId(newConversationMessage(account, 3L, "INBOX", "TA", base.plusMinutes(5), false),
                "<b@example.com>");
        withMessageId(newConversationMessage(account, 4L, "All Mail", "TA", base.plusMinutes(5), true),
                "<b@example.com>");

        assertThat(crossFolderSizes(account, List.of("TA"), List.of(""))).containsEntry("TA", 2);
    }

    @Test
    @DisplayName("Cross-folder sizes: a row without a Message-ID never merges with another")
    void crossFolderSizesKeepMessageIdLessRowsApart() {
        AccountEntity account = newAccount("no-mid@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        // The dedup key falls back to stable_id, which is unique per row.
        withMessageId(newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), true), null);
        withMessageId(newConversationMessage(account, 2L, "INBOX", "TA", base.plusMinutes(2), true), null);

        assertThat(crossFolderSizes(account, List.of("TA"), List.of(""))).containsEntry("TA", 2);
    }

    @Test
    @DisplayName("unreadCount stays folder-scoped while messageCount spans folders")
    void conversationUnreadStaysFolderScoped() {
        AccountEntity account = newAccount("xf-unread@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0);
        MessageEntity inboxSeen = newConversationMessage(account, 1L, "INBOX", "TA", base.plusMinutes(1), true);
        newConversationMessage(account, 2L, "Archive", "TA", base.plusMinutes(5), false);

        List<Object[]> rows = messageRepository.findConversationRepresentatives(account.getId(), "INBOX", 10, 0L);

        // Two messages across folders, but the only unread one sits in Archive.
        // Marking read from the inbox listing cannot reach it, so the row must not
        // claim it — the conversation would stay bold with nothing to clear.
        assertThat(rows).hasSize(1);
        assertConversationRow(rows.get(0), inboxSeen.getId(), 1, 0);
        assertThat(crossFolderSizes(account, List.of("TA"), List.of(""))).containsEntry("TA", 2);
    }

    private Map<String, Integer> crossFolderSizes(AccountEntity account, List<String> threadIds,
            List<String> excludedFolders) {
        Map<String, Integer> sizes = new HashMap<>();
        for (Object[] row : messageRepository.countCrossFolderConversationSizes(account.getId(), threadIds,
                excludedFolders)) {
            sizes.put((String) row[0], ((Number) row[1]).intValue());
        }
        return sizes;
    }

    @Test
    @DisplayName("Subject-fallback orphan lookup: every member of a candidate thread, own thread and stale window out")
    void subjectFallbackOrphanCandidatesReturnAllMembers() {
        AccountEntity account = newAccount("orphan-norm@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 3, 1, 10, 0);
        // T1 — a pure parentless reply cluster, the absorbable case.
        subjectMessage(account, 1L, "T1", base.plusDays(1), "Re: Vylet na hory", "vylet na hory", null);
        subjectMessage(account, 2L, "T1", base.plusDays(2), "Re: Vylet na hory", "vylet na hory", null);
        // T2 — matches by subject, but one member carries In-Reply-To. The query
        // must still hand that member back, or the caller cannot veto the thread.
        subjectMessage(account, 3L, "T2", base.plusDays(1), "Re: Vylet na hory", "vylet na hory", null);
        subjectMessage(account, 4L, "T2", base.plusDays(3), "Re: Vylet na hory", "vylet na hory", "<x@example.com>");
        // T3 — right subject, outside the window.
        subjectMessage(account, 5L, "T3", base.minusDays(90), "Re: Vylet na hory", "vylet na hory", null);
        // The arriving message's own thread is never a candidate for itself.
        subjectMessage(account, 6L, "TSELF", base, "Vylet na hory", "vylet na hory", null);

        List<Object[]> rows = messageRepository.findSubjectFallbackOrphanCandidates(account.getId(), "vylet na hory",
                "TSELF", base.minusDays(30), base.plusDays(30));

        assertThat(rows).hasSize(4);
        assertThat(rows).extracting(r -> (String) r[0]).containsOnly("T1", "T2");
        assertThat(rows).anySatisfy(row -> {
            assertThat((String) row[0]).isEqualTo("T2");
            assertThat((String) row[1]).isEqualTo("Re: Vylet na hory");
            assertThat((String) row[2]).isEqualTo("<x@example.com>");
        });
    }

    @Test
    @DisplayName("Thread-position probe counts only later members of the same thread, tiebreaking on id")
    void countThreadMembersAfterIsScopedAndTiebreaks() {
        AccountEntity account = newAccount("thread-order@example.com");
        AccountEntity otherAccount = newAccount("thread-order-other@example.com");
        LocalDateTime base = LocalDateTime.of(2026, 5, 29, 15, 10);

        newConversationMessage(account, 1L, "INBOX", "TA", base.minusDays(3), true);
        MessageEntity sameInstant = newConversationMessage(account, 2L, "INBOX", "TA", base, true);
        newConversationMessage(account, 3L, "INBOX", "TA", base.plusDays(2), true);
        // Neither of these may be counted — another thread, and another account.
        newConversationMessage(account, 4L, "INBOX", "TB", base.plusDays(5), true);
        newConversationMessage(otherAccount, 5L, "INBOX", "TA", base.plusDays(5), true);

        // An arrival timestamped at `base` but holding the thread's highest id: only
        // the plusDays(2) member sorts after it.
        assertThat(messageRepository.countThreadMembersAfter(account.getId(), "TA", base, Long.MAX_VALUE)).isEqualTo(1);
        // Same instant, lower id — the tiebreak now puts `sameInstant` after it too.
        // Without the id half of the comparison this would still read 1 and the
        // caller would append the row in front of its own equal-timestamped sibling.
        assertThat(messageRepository.countThreadMembersAfter(account.getId(), "TA", base, sameInstant.getId() - 1))
                .isEqualTo(2);
        // Newer than the whole thread: nothing sorts after it, so the caller appends.
        assertThat(messageRepository.countThreadMembersAfter(account.getId(), "TA", base.plusDays(9), Long.MAX_VALUE))
                .isZero();
    }

    private MessageEntity withMessageId(MessageEntity message, String messageId) {
        message.setMessageId(messageId);
        return messageRepository.saveAndFlush(message);
    }

    private MessageEntity subjectMessage(AccountEntity account, long uid, String threadId, LocalDateTime receivedAt,
            String subject, String subjectNorm, String inReplyTo) {
        MessageEntity message = newConversationMessage(account, uid, "INBOX", threadId, receivedAt, true);
        message.setSubject(subject);
        message.setSubjectNorm(subjectNorm);
        message.setInReplyTo(inReplyTo);
        return messageRepository.saveAndFlush(message);
    }

    private static void assertConversationRow(Object[] row, Long representativeId, int messageCount, int unreadCount) {
        assertThat(((Number) row[0]).longValue()).isEqualTo(representativeId);
        assertThat(((Number) row[1]).intValue()).isEqualTo(messageCount);
        assertThat(((Number) row[2]).intValue()).isEqualTo(unreadCount);
    }

    private MessageEntity newConversationMessage(AccountEntity account, long uid, String folder, String threadId,
            LocalDateTime receivedAt, boolean seen) {
        MessageEntity m = new MessageEntity();
        m.setStableId(UUID.randomUUID().toString().replace("-", ""));
        m.setAccount(account);
        m.setFolderName(folder);
        m.setUid(uid);
        m.setUidValidity(1L);
        m.setReceivedAt(receivedAt);
        m.setMessageId("<" + uid + "@example.com>");
        m.setThreadId(threadId);
        m.setThreadRootMessageId(threadId);
        m.setThreadPosition(1);
        m.setSeen(seen);
        return messageRepository.saveAndFlush(m);
    }

    /*
     * Flags waiting for the server (#1063). These run the real SQL: the EXISTS in
     * the reconciliation, the value condition on the clear and the cascade are what
     * decide whether a user's change survives, and a mocked repository cannot say
     * any of them.
     */

    @Test
    @DisplayName("Marking a flag adds a row for the message, and a second flag joins the same row")
    void markingAddsOneRowPerMessage() {
        AccountEntity account = newAccount("pending-mark@example.com");
        MessageEntity message = newMessage(account, 1L, "<pm@example.com>", null, "T-pm", "<pm@example.com>");

        messageRepository.updateFlaggedStatus(message.getStableId(), true);
        pendingFlagWrites.markFlagged(message.getStableId());
        pendingFlagWrites.markSeen(message.getStableId());

        PendingFlagWriteEntity row = pendingFlagWrites.findById(message.getId()).orElseThrow();
        assertThat(row.getMessageId()).isEqualTo(message.getId());
        assertThat(row.isFlaggedPending()).isTrue();
        assertThat(row.isSeenPending()).isTrue();
        assertThat(row.isAnsweredPending()).isFalse();
        assertThat(pendingFlagWrites.findPending(account.getId(), "INBOX")).singleElement().satisfies(pending -> {
            assertThat(pending.uid()).isEqualTo(1L);
            assertThat(pending.uidValidity()).isEqualTo(1L);
            assertThat(pending.flagged()).isTrue();
            assertThat(pending.flaggedPending()).isTrue();
            assertThat(pending.seen()).isFalse();
            assertThat(pending.seenPending()).isTrue();
        });
        assertThat(pendingFlagWrites.findPendingOfUid(account.getId(), "INBOX", 1L)).hasSize(1);
        assertThat(pendingFlagWrites.countPending(account.getId(), "INBOX")).isEqualTo(1L);
        assertThat(pendingFlagWrites.countPending(account.getId(), "Archive")).isZero();
    }

    @Test
    @DisplayName("The reconciliation leaves a waiting flag alone and still takes the server's others")
    void reconciliationLeavesWaitingFlagAlone() {
        AccountEntity account = newAccount("pending-reconcile@example.com");
        MessageEntity message = newMessage(account, 1L, "<pr@example.com>", null, "T-pr", "<pr@example.com>");
        messageRepository.updateSeenStatus(message.getStableId(), true);
        pendingFlagWrites.markSeen(message.getStableId());

        // The server still has the message unread, and another client flagged it.
        messageRepository.updateFlagsIfChanged(account.getId(), "INBOX", 1L, false, true, false);

        MessageEntity row = reload(message);
        assertThat(row.isSeen()).as("the user's read, which the server has not stored").isTrue();
        assertThat(row.isFlagged()).as("the server's flag, which nobody here changed").isTrue();
    }

    /**
     * The count is what tells the client to reload. A row whose only difference is
     * a change still on its way to the server reads the same afterwards, so it must
     * count nothing: it would otherwise reload the client on every cycle until the
     * write lands.
     */
    @Test
    @DisplayName("The reconciliation counts a row only when the user's copy of it changed")
    void reconciliationCountsOnlyAChangedRow() {
        AccountEntity account = newAccount("pending-count@example.com");
        MessageEntity message = newMessage(account, 1L, "<pcn@example.com>", null, "T-pcn", "<pcn@example.com>");

        assertThat(messageRepository.updateFlagsIfChanged(account.getId(), "INBOX", 1L, false, false, false))
                .as("the server's flags, which the row already holds").isZero();
        assertThat(messageRepository.updateFlagsIfChanged(account.getId(), "INBOX", 1L, false, true, false))
                .as("a flag another client set").isOne();

        messageRepository.updateSeenStatus(message.getStableId(), true);
        pendingFlagWrites.markSeen(message.getStableId());
        assertThat(messageRepository.updateFlagsIfChanged(account.getId(), "INBOX", 1L, false, true, false))
                .as("a difference only in the flag waiting for the server").isZero();
        assertThat(reload(message).isSeen()).as("the user's read, which the server has not stored").isTrue();
        assertThat(messageRepository.updateFlagsIfChanged(account.getId(), "INBOX", 1L, false, false, false))
                .as("a flag another client cleared beside the waiting one").isOne();
        assertThat(reload(message).isFlagged()).isFalse();
    }

    @Test
    @DisplayName("A mark protects its own message only: its neighbour in the folder takes the server's value")
    void markProtectsItsOwnMessageOnly() {
        AccountEntity account = newAccount("pending-neighbour@example.com");
        MessageEntity marked = newMessage(account, 1L, "<pk1@example.com>", null, "T-pk1", "<pk1@example.com>");
        MessageEntity neighbour = newMessage(account, 2L, "<pk2@example.com>", null, "T-pk2", "<pk2@example.com>");
        messageRepository.updateSeenStatus(marked.getStableId(), true);
        pendingFlagWrites.markSeen(marked.getStableId());
        messageRepository.updateSeenStatus(neighbour.getStableId(), true);

        // The server has both unread.
        messageRepository.updateFlagsIfChanged(account.getId(), "INBOX", 1L, false, false, false);
        messageRepository.updateFlagsIfChanged(account.getId(), "INBOX", 2L, false, false, false);

        assertThat(reload(marked).isSeen()).as("the marked message").isTrue();
        assertThat(reload(neighbour).isSeen()).as("the neighbour without a mark").isFalse();
    }

    @Test
    @DisplayName("A folder with a waiting flag is found among the account's, and only while one waits")
    void foldersWithWaitingFlags() {
        AccountEntity account = newAccount("pending-lookup@example.com");
        MessageEntity inbox = newMessage(account, 1L, "<pl1@example.com>", null, "T-pl1", "<pl1@example.com>");
        MessageEntity archived = newMessage(account, 2L, "<pl2@example.com>", null, "T-pl2", "<pl2@example.com>");
        archived.setFolderName("Archive");
        archived = messageRepository.saveAndFlush(archived);
        newMessage(account, 3L, "<pl3@example.com>", null, "T-pl3", "<pl3@example.com>");
        messageRepository.updateFlaggedStatus(inbox.getStableId(), true);
        pendingFlagWrites.markFlagged(inbox.getStableId());
        pendingFlagWrites.markSeen(archived.getStableId());

        assertThat(pendingFlagWrites.findFoldersWithPending(account.getId())).containsExactly("Archive", "INBOX");

        // A row whose marks are all cleared no longer names its folder.
        pendingFlagWrites.clearSeen(account.getId(), "Archive", List.of(2L), false);
        assertThat(pendingFlagWrites.findFoldersWithPending(account.getId())).containsExactly("INBOX");
    }

    @Test
    @DisplayName("Once the mark is cleared the reconciliation takes the server's value, as before")
    void reconciliationTakesServerValueWithoutMark() {
        AccountEntity account = newAccount("pending-none@example.com");
        MessageEntity message = newMessage(account, 1L, "<pn@example.com>", null, "T-pn", "<pn@example.com>");
        messageRepository.updateSeenStatus(message.getStableId(), true);
        pendingFlagWrites.markSeen(message.getStableId());
        pendingFlagWrites.clearSeen(account.getId(), "INBOX", List.of(1L), true);

        messageRepository.updateFlagsIfChanged(account.getId(), "INBOX", 1L, false, false, false);

        assertThat(reload(message).isSeen()).isFalse();
    }

    @Test
    @DisplayName("A mark is cleared only while the message still holds the value the server stored")
    void clearOnlyForTheStoredValue() {
        AccountEntity account = newAccount("pending-clear@example.com");
        MessageEntity message = newMessage(account, 1L, "<pc@example.com>", null, "T-pc", "<pc@example.com>");
        // Read, then unread again before the write of the read came back.
        messageRepository.updateSeenStatus(message.getStableId(), true);
        pendingFlagWrites.markSeen(message.getStableId());
        messageRepository.updateSeenStatus(message.getStableId(), false);
        pendingFlagWrites.markSeen(message.getStableId());

        assertThat(pendingFlagWrites.clearSeen(account.getId(), "INBOX", List.of(1L), true)).isZero();
        pendingFlagWrites.deleteSettled();
        assertThat(pendingFlagWrites.findPending(account.getId(), "INBOX")).as("after the stale clear").hasSize(1);

        assertThat(pendingFlagWrites.clearSeen(account.getId(), "INBOX", List.of(1L), false)).isOne();
        assertThat(pendingFlagWrites.deleteSettled()).isOne();
        assertThat(pendingFlagWrites.findById(message.getId())).as("after the clear of the newest value").isEmpty();
    }

    /*
     * Loading each message to remove it would hold a whole folder's bodies in
     * memory, and the write lock for as long as that takes. What hangs on a message
     * goes by the schema's cascades and triggers.
     */
    @Test
    @DisplayName("A folder is deleted in one statement that loads no message, with its attachments and both search indexes")
    void aFolderIsDeletedWithoutLoadingItsMessages() {
        AccountEntity account = newAccount("folder-delete@example.com");
        AccountEntity other = newAccount("folder-kept@example.com");
        for (long uid = 1; uid <= 3; uid++) {
            withAttachment(
                    newMessage(account, uid, "<fd" + uid + "@example.com>", null, "T-fd" + uid, "<fd@example.com>"));
        }
        MessageEntity elsewhere = newMessage(account, 4L, "<fd4@example.com>", null, "T-fd4", "<fd4@example.com>");
        // The name of a folder is told apart by its case.
        elsewhere.setFolderName("Inbox");
        withAttachment(elsewhere);
        MessageEntity ofAnother = withAttachment(
                newMessage(other, 1L, "<fd5@example.com>", null, "T-fd5", "<fd5@example.com>"));
        entityManager.clear();
        Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            messageRepository.deleteByAccountIdAndFolderName(account.getId(), "INBOX");

            assertThat(statistics.getEntityLoadCount()).as("entities loaded").isZero();
            assertThat(statistics.getPrepareStatementCount()).as("statements").isOne();
        } finally {
            statistics.setStatisticsEnabled(false);
        }

        assertThat(messageRepository.findAll()).extracting(MessageEntity::getId)
                .containsExactlyInAnyOrder(elsewhere.getId(), ofAnother.getId());
        assertThat(ids("SELECT message_id FROM attachments")).containsExactlyInAnyOrder(elsewhere.getId(),
                ofAnother.getId());
        assertThat(ids("SELECT rowid FROM message_search WHERE message_search MATCH 'mazanaslozka'"))
                .containsExactlyInAnyOrder(elsewhere.getId(), ofAnother.getId());
        assertThat(ids("SELECT rowid FROM attachment_search WHERE attachment_search MATCH 'priloha'")).hasSize(2);
    }

    private MessageEntity withAttachment(MessageEntity message) {
        message.setContent("mazanaslozka");
        AttachmentEntity attachment = new AttachmentEntity();
        attachment.setPartPath("2");
        attachment.setFileName("priloha.pdf");
        attachment.setContentType("application/pdf");
        message.addAttachment(attachment);
        return messageRepository.saveAndFlush(message);
    }

    @SuppressWarnings("unchecked")
    private List<Long> ids(String sql) {
        return ((List<Number>) entityManager.createNativeQuery(sql).getResultList()).stream().map(Number::longValue)
                .toList();
    }

    @Test
    @DisplayName("A message's waiting flags go with it, and a deletion by UID takes only the ones named")
    void waitingFlagsGoWithTheirMessage() {
        AccountEntity account = newAccount("pending-cascade@example.com");
        MessageEntity first = newMessage(account, 1L, "<pd1@example.com>", null, "T-pd1", "<pd1@example.com>");
        MessageEntity second = newMessage(account, 2L, "<pd2@example.com>", null, "T-pd2", "<pd2@example.com>");
        MessageEntity third = newMessage(account, 3L, "<pd3@example.com>", null, "T-pd3", "<pd3@example.com>");
        pendingFlagWrites.markSeen(first.getStableId());
        pendingFlagWrites.markSeen(second.getStableId());
        pendingFlagWrites.markSeen(third.getStableId());

        messageRepository.deleteAllByAccountIdAndFolderNameAndUidIn(account.getId(), "INBOX", List.of(1L));
        assertThat(pendingFlagWrites.deleteForUids(account.getId(), "INBOX", List.of(2L))).isOne();

        assertThat(pendingFlagWrites.findPending(account.getId(), "INBOX")).extracting(PendingFlagRow::uid)
                .containsExactly(3L);
    }

    @Test
    @DisplayName("A move or a delete says whether it was recorded, which it is not once the message's row has gone")
    void aMoveSaysWhetherItWasRecorded() {
        AccountEntity account = newAccount("move-count@example.com");
        MessageEntity message = newMessage(account, 7L, "<mc1@example.com>", null, "T-mc1", "<mc1@example.com>");

        assertThat(pendingMoves.recordMove(message.getStableId(), "Archive")).isOne();
        assertThat(pendingMoves.recordMove(message.getStableId(), "Trash")).as("in place of the older one").isOne();
        assertThat(pendingMoves.recordPurge(message.getStableId())).isOne();

        messageRepository.deleteByStableId(message.getStableId());
        assertThat(pendingMoves.recordMove(message.getStableId(), "Archive")).isZero();
        assertThat(pendingMoves.recordPurge(message.getStableId())).isZero();
    }

    @Test
    @DisplayName("A recorded move names the message as the server does, and outlives the row it was taken from")
    void aRecordedMoveOutlivesItsRow() {
        AccountEntity account = newAccount("move-record@example.com");
        MessageEntity message = newMessage(account, 7L, "<mv1@example.com>", null, "T-mv1", "<mv1@example.com>");

        pendingMoves.recordMove(message.getStableId(), "Trash");
        messageRepository.deleteByStableId(message.getStableId());
        entityManager.clear();

        List<PendingServerMoveEntity> waiting = pendingMoves.findWaiting(account.getId(), "INBOX");
        assertThat(waiting).singleElement().satisfies(move -> {
            assertThat(move.getUid()).isEqualTo(7L);
            assertThat(move.getUidValidity()).isEqualTo(1L);
            assertThat(move.getTargetFolder()).isEqualTo("Trash");
            for (MessageFlag flag : MessageFlag.values()) {
                assertThat(move.waitingFlag(flag)).as("no flag waited: %s", flag).isNull();
            }
        });
        assertThat(pendingMoves.findFoldersWithWaiting(account.getId())).containsExactly("INBOX");
    }

    @Test
    @DisplayName("A recorded move takes the flags that wait for the server, whose mark goes with the row, and only those")
    void aRecordedMoveTakesTheWaitingFlags() {
        AccountEntity account = newAccount("move-flags@example.com");
        MessageEntity message = newMessage(account, 7L, "<mvf@example.com>", null, "T-mvf", "<mvf@example.com>");
        // Read here and not yet on the server; flagged on the server, which nobody here
        // changed.
        messageRepository.updateSeenStatus(message.getStableId(), true);
        pendingFlagWrites.markSeen(message.getStableId());
        messageRepository.updateFlaggedStatus(message.getStableId(), true);

        assertThat(pendingFlagWrites.existsById(message.getId())).as("the mark before the move").isTrue();

        pendingMoves.recordMove(message.getStableId(), "Archive");
        messageRepository.deleteByStableId(message.getStableId());
        // The derived delete removes through the persistence context; flush it before
        // the context is dropped, or the row is never deleted.
        entityManager.flush();
        entityManager.clear();

        assertThat(pendingFlagWrites.existsById(message.getId())).as("the mark went with the row").isFalse();
        assertThat(pendingMoves.findWaiting(account.getId(), "INBOX")).singleElement().satisfies(move -> {
            assertThat(move.waitingFlag(MessageFlag.SEEN)).isTrue();
            assertThat(move.waitingFlag(MessageFlag.FLAGGED)).as("the server's own value").isNull();
            assertThat(move.waitingFlag(MessageFlag.ANSWERED)).isNull();
        });
    }

    @Test
    @DisplayName("A recorded delete inside the trash has no target, and takes the waiting flags as a move does")
    void aRecordedPurgeHasNoTarget() {
        AccountEntity account = newAccount("purge-record@example.com");
        MessageEntity message = newMessage(account, 7L, "<pg1@example.com>", null, "T-pg1", "<pg1@example.com>");
        messageRepository.updateSeenStatus(message.getStableId(), true);
        pendingFlagWrites.markSeen(message.getStableId());

        pendingMoves.recordPurge(message.getStableId());
        entityManager.clear();

        assertThat(pendingMoves.findWaiting(account.getId(), "INBOX")).singleElement().satisfies(move -> {
            assertThat(move.getUid()).isEqualTo(7L);
            assertThat(move.getTargetFolder()).isNull();
            assertThat(move.waitingFlag(MessageFlag.SEEN)).isTrue();
            assertThat(move.waitingFlag(MessageFlag.FLAGGED)).isNull();
        });
    }

    @Test
    @DisplayName("A move into the inbox is noted by its Message-ID, a move into a folder that announces nothing is not")
    void aMoveIntoAnAnnouncedFolderIsNoted() {
        AccountEntity account = newAccount("expected@example.com");
        syncStates.saveAndFlush(new FolderSyncStateEntity(account, "Inbox", FolderRole.INBOX));
        syncStates.saveAndFlush(new FolderSyncStateEntity(account, "Archive", FolderRole.USER));
        MessageEntity back = newMessage(account, 7L, "<ex1@example.com>", null, "T-ex1", "<ex1@example.com>");
        MessageEntity archived = newMessage(account, 8L, "<ex2@example.com>", null, "T-ex2", "<ex2@example.com>");
        MessageEntity nameless = newMessage(account, 9L, null, null, "T-ex3", null);
        Set<String> roles = Set.of("INBOX", "NEWSLETTERS");

        pendingMoves.recordMove(back.getStableId(), "Inbox");
        pendingMoves.recordMove(archived.getStableId(), "Archive");
        pendingMoves.recordMove(nameless.getStableId(), "Inbox");
        assertThat(expectedArrivals.recordMovedIn(back.getStableId(), roles)).isOne();
        assertThat(expectedArrivals.recordMovedIn(archived.getStableId(), roles)).as("no new mail there").isZero();
        assertThat(expectedArrivals.recordMovedIn(nameless.getStableId(), roles)).as("no Message-ID").isZero();
        // Recorded again, as after a refused move that brought the message back.
        assertThat(expectedArrivals.recordMovedIn(back.getStableId(), roles)).isOne();
        entityManager.clear();

        Long moveId = pendingMoves.findWaitingOfUid(account.getId(), "INBOX", 7L).getFirst().getId();
        assertThat(expectedArrivals.findOfFolder(account.getId(), "Inbox")).singleElement().satisfies(arrival -> {
            assertThat(arrival.getMoveId()).isEqualTo(moveId);
            assertThat(arrival.getMessageId()).isEqualTo("<ex1@example.com>");
        });
        assertThat(expectedArrivals.findStillWaiting(account.getId(), "Inbox")).containsExactly(moveId);

        pendingMoves.markRefused(moveId);
        assertThat(expectedArrivals.findStillWaiting(account.getId(), "Inbox")).as("refused").isEmpty();
        pendingMoves.settle(moveId);
        assertThat(expectedArrivals.findStillWaiting(account.getId(), "Inbox")).as("carried out").isEmpty();
        assertThat(expectedArrivals.findOfFolder(account.getId(), "Inbox")).as("outlives the move").hasSize(1);

        assertThat(expectedArrivals.deleteMoves(List.of(moveId))).isOne();
        assertThat(expectedArrivals.findOfFolder(account.getId(), "Inbox")).isEmpty();
    }

    @Test
    @DisplayName("The move noted is the one of the message's own UIDVALIDITY, not an earlier one of the same UID")
    void theMoveOfAnotherUidValidityIsNotNoted() {
        AccountEntity account = newAccount("expected-validity@example.com");
        syncStates.saveAndFlush(new FolderSyncStateEntity(account, "Inbox", FolderRole.INBOX));
        Set<String> roles = Set.of("INBOX", "NEWSLETTERS");
        MessageEntity earlier = newMessage(account, 7L, "<ev1@example.com>", null, "T-ev1", "<ev1@example.com>");
        recordAndDelete(earlier, "Inbox");
        MessageEntity current = newMessage(account, 7L, "<ev2@example.com>", null, "T-ev2", "<ev2@example.com>");
        current.setUidValidity(2L);
        messageRepository.saveAndFlush(current);
        pendingMoves.recordMove(current.getStableId(), "Inbox");

        assertThat(expectedArrivals.recordMovedIn(current.getStableId(), roles)).isOne();
        entityManager.clear();

        Long moveId = pendingMoves.findWaitingOfUid(account.getId(), "INBOX", 7L).stream()
                .filter(move -> move.getUidValidity() == 2L).findFirst().orElseThrow().getId();
        assertThat(expectedArrivals.findOfFolder(account.getId(), "Inbox")).singleElement()
                .extracting(ExpectedArrivalEntity::getMoveId).isEqualTo(moveId);
    }

    @Test
    @DisplayName("A folder is asked for its own notes and its own messages, not for another folder's")
    void notesAndMessagesOfAnotherFolderAreLeftOut() {
        AccountEntity account = newAccount("expected-folders@example.com");
        syncStates.saveAndFlush(new FolderSyncStateEntity(account, "Inbox", FolderRole.INBOX));
        syncStates.saveAndFlush(new FolderSyncStateEntity(account, "News", FolderRole.NEWSLETTERS));
        Set<String> roles = Set.of("INBOX", "NEWSLETTERS");
        MessageEntity toInbox = newMessage(account, 7L, "<ef1@example.com>", null, "T-ef1", "<ef1@example.com>");
        MessageEntity toNews = newMessage(account, 8L, "<ef2@example.com>", null, "T-ef2", "<ef2@example.com>");
        pendingMoves.recordMove(toInbox.getStableId(), "Inbox");
        pendingMoves.recordMove(toNews.getStableId(), "News");
        expectedArrivals.recordMovedIn(toInbox.getStableId(), roles);
        expectedArrivals.recordMovedIn(toNews.getStableId(), roles);
        MessageEntity elsewhere = newMessage(account, 9L, "<ef1@example.com>", null, "T-ef1", "<ef1@example.com>");
        elsewhere.setFolderName("Archive");
        messageRepository.saveAndFlush(elsewhere);
        entityManager.clear();

        assertThat(expectedArrivals.findOfFolder(account.getId(), "Inbox"))
                .extracting(ExpectedArrivalEntity::getMessageId).containsExactly("<ef1@example.com>");
        assertThat(expectedArrivals.findStillWaiting(account.getId(), "Inbox")).hasSize(1);
        assertThat(messageRepository.findMessageIdsAbove(account.getId(), "INBOX", 7L, List.of("<ef1@example.com>")))
                .isEmpty();
    }

    @Test
    @DisplayName("Message-IDs are looked for above the UID only, one entry per message")
    void messageIdsAboveAUid() {
        AccountEntity account = newAccount("ids-above@example.com");
        newMessage(account, 7L, "<ab1@example.com>", null, "T-ab1", "<ab1@example.com>");
        newMessage(account, 8L, "<ab1@example.com>", null, "T-ab1", "<ab1@example.com>");
        newMessage(account, 9L, "<ab1@example.com>", null, "T-ab1", "<ab1@example.com>");
        newMessage(account, 10L, "<ab2@example.com>", null, "T-ab2", "<ab2@example.com>");

        assertThat(messageRepository.findMessageIdsAbove(account.getId(), "INBOX", 7L,
                List.of("<ab1@example.com>", "<ab3@example.com>")))
                .containsExactly("<ab1@example.com>", "<ab1@example.com>");
    }

    @Test
    @DisplayName("Recording the same message again replaces the move, and clears a refusal and the COPY marks")
    void aSecondRecordReplacesTheFirst() {
        AccountEntity account = newAccount("move-again@example.com");
        MessageEntity message = newMessage(account, 7L, "<mv2@example.com>", null, "T-mv2", "<mv2@example.com>");
        pendingMoves.recordMove(message.getStableId(), "Trash");
        Long id = pendingMoves.findWaiting(account.getId(), "INBOX").getFirst().getId();
        pendingMoves.recordCopyTarget(id, 5L, 50L);
        pendingMoves.markRefused(id);

        // The message came back after the refusal, and the user moves it again.
        pendingMoves.recordMove(message.getStableId(), "Archive");
        entityManager.clear();

        assertThat(pendingMoves.findAll()).singleElement().satisfies(move -> {
            assertThat(move.getTargetFolder()).isEqualTo("Archive");
            assertThat(move.isRefused()).isFalse();
            assertThat(move.getCopyUidNext()).isNull();
        });
    }

    @Test
    @DisplayName("The download guard sees a waiting move of the same UIDVALIDITY only; a refused one is to come back")
    void theDownloadGuardSeesWaitingMovesOfTheSameUidValidity() {
        AccountEntity account = newAccount("move-guard@example.com");
        MessageEntity message = newMessage(account, 7L, "<mv3@example.com>", null, "T-mv3", "<mv3@example.com>");
        pendingMoves.recordMove(message.getStableId(), "Trash");
        Long id = pendingMoves.findWaiting(account.getId(), "INBOX").getFirst().getId();

        assertThat(pendingMoves.findWaitingUids(account.getId(), "INBOX", 1L, List.of(7L, 8L))).containsExactly(7L);
        assertThat(pendingMoves.findWaitingUids(account.getId(), "INBOX", 2L, List.of(7L))).as("another UIDVALIDITY")
                .isEmpty();

        pendingMoves.markRefused(id);

        assertThat(pendingMoves.findWaitingUids(account.getId(), "INBOX", 1L, List.of(7L))).as("after the refusal")
                .isEmpty();
        assertThat(pendingMoves.countWaiting(account.getId(), "INBOX")).isZero();
        assertThat(pendingMoves.findRefused(account.getId(), "INBOX")).extracting(PendingServerMoveEntity::getUid)
                .containsExactly(7L);
        assertThat(pendingMoves.deleteRefused(account.getId(), "INBOX", List.of(7L))).isOne();
    }

    @Test
    @DisplayName("Emptying a folder spares a waiting and a refused move out of it, under its own UIDVALIDITY, and no delete")
    void theEmptyingSparesMovesOutOfTheFolder() {
        AccountEntity account = newAccount("moved-out@example.com");
        MessageEntity waiting = newMessage(account, 7L, "<mo7@example.com>", null, "T-mo7", "<mo7@example.com>");
        MessageEntity refused = newMessage(account, 8L, "<mo8@example.com>", null, "T-mo8", "<mo8@example.com>");
        MessageEntity purged = newMessage(account, 9L, "<mo9@example.com>", null, "T-mo9", "<mo9@example.com>");
        pendingMoves.recordMove(waiting.getStableId(), "Archive");
        pendingMoves.recordMove(refused.getStableId(), "Archive");
        pendingMoves.recordPurge(purged.getStableId());
        pendingMoves.markRefused(
                pendingMoves.findWaitingOfUid(account.getId(), "INBOX", refused.getUid()).getFirst().getId());

        assertThat(pendingMoves.findUidsMovedOut(account.getId(), "INBOX", 1L)).containsExactlyInAnyOrder(7L, 8L);
        assertThat(pendingMoves.findUidsMovedOut(account.getId(), "INBOX", 2L)).as("another UIDVALIDITY").isEmpty();
        assertThat(pendingMoves.findUidsMovedOut(account.getId(), "Archive", 1L)).as("the target").isEmpty();
    }

    @Test
    @DisplayName("Of the refused moves those whose message has a row again are told apart, under the same UIDVALIDITY")
    void refusedMovesWithTheirRowBack() {
        AccountEntity account = newAccount("settled@example.com");
        MessageEntity back = newMessage(account, 7L, "<st7@example.com>", null, "T-st7", "<st7@example.com>");
        MessageEntity missing = newMessage(account, 8L, "<st8@example.com>", null, "T-st8", "<st8@example.com>");
        MessageEntity waiting = newMessage(account, 9L, "<st9@example.com>", null, "T-st9", "<st9@example.com>");
        for (MessageEntity message : List.of(back, missing, waiting)) {
            pendingMoves.recordMove(message.getStableId(), "Archive");
        }
        for (MessageEntity refused : List.of(back, missing)) {
            pendingMoves.markRefused(
                    pendingMoves.findWaitingOfUid(account.getId(), "INBOX", refused.getUid()).getFirst().getId());
        }
        messageRepository.deleteByStableId(missing.getStableId());

        assertThat(pendingMoves.findRefused(account.getId(), "INBOX")).extracting(PendingServerMoveEntity::getUid)
                .containsExactly(7L, 8L);
        assertThat(pendingMoves.findRefusedWithRow(account.getId(), "INBOX"))
                .extracting(PendingServerMoveEntity::getUid).containsExactly(7L);
        assertThat(pendingMoves.findRefusedWithRow(account.getId(), "Archive")).isEmpty();
        messageRepository.findByStableId(back.getStableId()).ifPresent(row -> row.setUidValidity(2L));
        entityManager.flush();
        assertThat(pendingMoves.findRefusedWithRow(account.getId(), "INBOX")).as("another UIDVALIDITY").isEmpty();
    }

    /*
     * The local half of emptying a folder (#1078), as MessageService.deleteEmptied
     * composes it: the server has removed what the folder held below the bound.
     */
    @Test
    @DisplayName("Emptying deletes the folder's rows below the bound with their attachments, marks and search entries, "
            + "and the deletes it carried out; moves, later mail and other folders stay")
    void emptyingDeletesBelowTheBound() {
        AccountEntity account = newAccount("empty-folder@example.com");
        MessageEntity emptied = inTrash(
                newMessage(account, 5L, "<ef1@example.com>", null, "T-ef1", "<ef1@example.com>"));
        emptied.setContent("vysypanyobsah zpravy");
        AttachmentEntity attachment = new AttachmentEntity();
        attachment.setPartPath("2");
        attachment.setFileName("invoice.pdf");
        attachment.setContentType("application/pdf");
        attachment.setSize(10);
        emptied.addAttachment(attachment);
        messageRepository.saveAndFlush(emptied);
        pendingFlagWrites.markSeen(emptied.getStableId());
        MessageEntity arrivedSince = inTrash(
                newMessage(account, 9L, "<ef2@example.com>", null, "T-ef2", "<ef2@example.com>"));
        MessageEntity sameUidInInbox = newMessage(account, 5L, "<ef3@example.com>", null, "T-ef3", "<ef3@example.com>");
        // Deleted and moved out of the trash by the user, still waiting for the server.
        recordAndDelete(inTrash(newMessage(account, 6L, "<ef4@example.com>", null, "T-ef4", "<ef4@example.com>")),
                null);
        recordAndDelete(inTrash(newMessage(account, 7L, "<ef5@example.com>", null, "T-ef5", "<ef5@example.com>")),
                "INBOX");
        recordAndDelete(inTrash(newMessage(account, 10L, "<ef6@example.com>", null, "T-ef6", "<ef6@example.com>")),
                null);

        assertThat(pendingMoves.deleteWaitingPurgesBelow(account.getId(), "Trash", 1L, 9L)).isOne();
        assertThat(messageRepository.deleteOlderThan(account.getId(), "Trash", 9L)).isOne();
        entityManager.clear();

        assertThat(messageRepository.findById(arrivedSince.getId())).as("mail that arrived since").isPresent();
        assertThat(messageRepository.findById(sameUidInInbox.getId())).as("another folder").isPresent();
        assertThat(entityManager.createNativeQuery("SELECT COUNT(*) FROM attachments").getSingleResult())
                .asInstanceOf(InstanceOfAssertFactories.type(Number.class)).extracting(Number::longValue).isEqualTo(0L);
        assertThat(pendingFlagWrites.existsById(emptied.getId())).as("the waiting flag").isFalse();
        assertThat(messageRepository.fullTextSearchIds("[\"vysypanyobsah*\"]", account.getId(),
                org.springframework.data.domain.PageRequest.of(0, 10)).getContent()).as("the search entry").isEmpty();
        assertThat(pendingMoves.findWaiting(account.getId(), "Trash")).as("the move, and a delete above the bound")
                .extracting(PendingServerMoveEntity::getUid).containsExactly(7L, 10L);
    }

    private MessageEntity inTrash(MessageEntity message) {
        message.setFolderName("Trash");
        return messageRepository.saveAndFlush(message);
    }

    /** The user's move or delete of the message, recorded and its row gone. */
    private void recordAndDelete(MessageEntity message, @Nullable String target) {
        if (target == null) {
            pendingMoves.recordPurge(message.getStableId());
        } else {
            pendingMoves.recordMove(message.getStableId(), target);
        }
        messageRepository.deleteByStableId(message.getStableId());
        entityManager.flush();
    }

    @Test
    @DisplayName("A folder's moves from before its UIDVALIDITY moved go; the current ones and other folders' stay")
    void movesOfAnEarlierUidValidityGo() {
        AccountEntity account = newAccount("move-validity@example.com");
        MessageEntity older = newMessage(account, 7L, "<mv4@example.com>", null, "T-mv4", "<mv4@example.com>");
        MessageEntity current = newMessage(account, 8L, "<mv5@example.com>", null, "T-mv5", "<mv5@example.com>");
        current.setUidValidity(2L);
        messageRepository.saveAndFlush(current);
        pendingMoves.recordMove(older.getStableId(), "Trash");
        pendingMoves.recordMove(current.getStableId(), "Trash");

        assertThat(pendingMoves.deleteOfOtherUidValidity(account.getId(), "INBOX", 2L)).isOne();
        assertThat(pendingMoves.findWaiting(account.getId(), "INBOX")).extracting(PendingServerMoveEntity::getUid)
                .containsExactly(8L);
    }

    @Test
    @DisplayName("An account's waiting moves go with the account")
    void waitingMovesGoWithTheirAccount() {
        AccountEntity account = newAccount("move-cascade@example.com");
        MessageEntity message = newMessage(account, 7L, "<mv6@example.com>", null, "T-mv6", "<mv6@example.com>");
        pendingMoves.recordPurge(message.getStableId());

        entityManager.createNativeQuery("DELETE FROM accounts WHERE id = :id").setParameter("id", account.getId())
                .executeUpdate();

        assertThat(pendingMoves.findAll()).isEmpty();
    }

    private MessageEntity reload(MessageEntity message) {
        entityManager.clear();
        return messageRepository.findById(message.getId()).orElseThrow();
    }

    private AccountEntity newAccount(String email) {
        AccountEntity account = new AccountEntity();
        account.setAccountName("Acct " + email);
        account.setEmail(email);
        account.setDisplayName("User");
        account.setActive(true);
        account.setImapConfig(new MailServerConfig("imap.example.com", 993, true));
        account.setSmtpConfig(new MailServerConfig("smtp.example.com", 465, true));
        return accountRepository.saveAndFlush(account);
    }

    private MessageEntity newMessage(AccountEntity account, long uid, String messageId, String inReplyTo,
            String threadId, String threadRootMessageId) {
        MessageEntity m = new MessageEntity();
        m.setStableId(UUID.randomUUID().toString().replace("-", ""));
        m.setAccount(account);
        m.setFolderName("INBOX");
        m.setUid(uid);
        m.setUidValidity(1L);
        m.setReceivedAt(LocalDateTime.now());
        m.setMessageId(messageId);
        m.setInReplyTo(inReplyTo);
        m.setThreadId(threadId);
        m.setThreadRootMessageId(threadRootMessageId);
        m.setThreadPosition(1);
        return messageRepository.saveAndFlush(m);
    }
}
