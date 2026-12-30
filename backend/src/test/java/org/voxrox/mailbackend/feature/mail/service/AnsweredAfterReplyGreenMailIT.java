package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Supplier;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.HeaderTerm;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.DraftRequest;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.MailRequest;
import org.voxrox.mailbackend.feature.mail.repository.AwaitedAnswerRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageCopyRow;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * A message is marked answered once a reply to it has gone out, here and on the
 * server. The flag was only ever read from the server, so a reply written in
 * this app left the message looking unanswered in every client.
 * <p>
 * Both send paths deliver over SMTPS to GreenMail: a composed reply
 * ({@code sendEmailAsync}) and an untouched draft of one
 * ({@code sendDraftAsync}), which knows the message it answers only by its
 * {@code In-Reply-To}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "mail.client.sync.initial-delay=PT1H", "mail.test-context=AnsweredAfterReplyGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class AnsweredAfterReplyGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "AnsweredAfterReplyGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String FIRST = "first-it@greenmail.local";
    private static final String SECOND = "second-it@greenmail.local";
    private static final String PASSWORD = "answered-it-password";
    private static final String CORRESPONDENT = "correspondent@greenmail.local";
    private static final String INBOX = "INBOX";
    private static final Duration AWAIT_TIMEOUT = Duration.ofSeconds(15);

    static {
        try {
            // Before the extension below opens GreenMail's TLS listeners: the backend
            // reaches a mail server over TLS only, and checks its name (audit B1-4).
            TestTls.install();
            deleteRecursively(DATA_DIR);
            Files.createDirectories(DATA_DIR.resolve("logs"));
            System.setProperty("app.data-dir", DATA_DIR.toString());
            System.setProperty("logging.file.name", DATA_DIR.resolve("logs").resolve("mail.log").toString());
            System.setProperty("spring.security.oauth2.client.registration.google.client-id", "dummy-client-id");
            System.setProperty("spring.security.oauth2.client.registration.google.client-secret",
                    "dummy-client-secret");
            System.setProperty("spring.security.oauth2.client.registration.microsoft.client-id", "dummy-client-id");
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @RegisterExtension
    static GreenMailExtension greenMail = new GreenMailExtension(
            new ServerSetup[]{new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_IMAPS),
                    new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTPS)})
            .withPerMethodLifecycle(false);

    @AfterAll
    static void clearSystemProperties() {
        System.clearProperty("app.data-dir");
        System.clearProperty("logging.file.name");
        System.clearProperty("spring.security.oauth2.client.registration.google.client-id");
        System.clearProperty("spring.security.oauth2.client.registration.google.client-secret");
        System.clearProperty("spring.security.oauth2.client.registration.microsoft.client-id");
    }

    @Autowired
    private AccountService accountService;
    @Autowired
    private AccountRepository accountRepository;
    @Autowired
    private SmtpMessageService smtpMessageService;
    @Autowired
    private DraftPersistenceService draftPersistenceService;
    @Autowired
    private MessageService messageService;
    @Autowired
    private MailSyncService mailSyncService;
    @Autowired
    private MessageRepository messageRepository;
    @Autowired
    private MailFacade mailFacade;
    @Autowired
    private AwaitedAnswerRepository awaitedAnswers;

    private AccountEntity first;
    private AccountEntity second;

    @BeforeEach
    void setUpAccounts() throws Exception {
        first = account(FIRST);
        second = account(SECOND);
    }

    @Test
    @DisplayName("A reply marks the message it answers, here and on the server, and no other")
    void replyMarksTheOriginal() throws Exception {
        String original = arrives(first, INBOX);
        String other = arrives(first, INBOX);

        smtpMessageService.sendEmailAsync(first.getId(), reply(original), "send-reply", null);

        awaitAnsweredOnServer(FIRST, INBOX, original);
        assertThat(answeredHere(original)).containsExactly(true);
        assertThat(answeredHere(other)).containsExactly(false);
        assertThat(answeredOnServer(FIRST, INBOX, other)).isFalse();
    }

    @Test
    @DisplayName("A reply saved as a draft and sent untouched marks the message too")
    void draftReplyMarksTheOriginal() throws Exception {
        String original = arrives(first, INBOX);
        MailRequest reply = reply(original);
        DraftPersistenceService.DraftIdentity draft = draftPersistenceService.acceptDraftSave(first.getId(),
                new DraftRequest(reply.to(), null, null, reply.subject(), reply.body(), List.of(), reply.inReplyTo(),
                        reply.references()),
                null);
        draftPersistenceService.saveDraftAsync(first.getId(), null, draft);
        await(() -> messageService.getByStableId(draft.stableId()).isPresent() ? Optional.of(true) : Optional.empty());
        assertThat(answeredHere(original)).as("a reply only saved answers nothing").containsExactly(false);

        smtpMessageService.sendDraftAsync(first.getId(), draft.stableId(), "send-draft-reply");

        awaitAnsweredOnServer(FIRST, INBOX, original);
        assertThat(answeredHere(original)).containsExactly(true);
    }

    @Test
    @DisplayName("Every copy in the sending account is marked, and the other account's copy is left alone")
    void copiesOfTheSendingAccountOnly() throws Exception {
        String original = arrives(first, INBOX);
        store(first, "Archive", original);
        store(second, INBOX, original);

        smtpMessageService.sendEmailAsync(first.getId(), reply(original), "send-copies", null);

        awaitAnsweredOnServer(FIRST, INBOX, original);
        awaitAnsweredOnServer(FIRST, "Archive", original);
        assertThat(messageRepository.findCopies(original)).allSatisfy(
                copy -> assertThat(copy.answered()).as("%s of account %s", copy.folderName(), copy.accountId())
                        .isEqualTo(copy.accountId().equals(first.getId())))
                .hasSize(3);
        assertThat(answeredOnServer(SECOND, INBOX, original)).isFalse();
    }

    @Test
    @DisplayName("A reply sent from another account marks the message in the account it came to")
    void replyFromAnotherAccount() throws Exception {
        String original = arrives(first, INBOX);

        smtpMessageService.sendEmailAsync(second.getId(), reply(original), "send-from-second", null);

        awaitAnsweredOnServer(FIRST, INBOX, original);
        assertThat(answeredHere(original)).containsExactly(true);
    }

    @Test
    @DisplayName("A message moved before its reply goes out is marked once it is back, here and on the server")
    void movedBeforeTheReply() throws Exception {
        String original = arrives(first, INBOX);
        String other = arrives(first, INBOX);
        move(original, "Archive");
        move(other, "Archive");
        assertThat(messageRepository.findCopies(original)).as("on its way").isEmpty();

        smtpMessageService.sendEmailAsync(first.getId(), reply(original), "send-moved", null);
        await(() -> awaitedAnswers.findAwaited(List.of(original)).isEmpty() ? Optional.empty() : Optional.of(true));

        await(() -> {
            mailSyncService.performFullSyncCycle(first, "Archive", FolderRole.ARCHIVE);
            return answeredHere(original).isEmpty() || answeredHere(other).isEmpty()
                    ? Optional.empty()
                    : Optional.of(true);
        });
        assertThat(answeredHere(original)).containsExactly(true);
        assertThat(answeredHere(other)).containsExactly(false);
        assertThat(awaitedAnswers.findAwaited(List.of(original))).as("met").isEmpty();

        // The next pass stores it on the server, as any mark that waits.
        assertThat(mailSyncService.performFullSyncCycle(first, "Archive", FolderRole.ARCHIVE)).isTrue();
        awaitAnsweredOnServer(FIRST, "Archive", original);
        assertThat(answeredHere(original)).containsExactly(true);
        assertThat(answeredOnServer(FIRST, "Archive", other)).isFalse();
    }

    @Test
    @DisplayName("A message moved before its reply goes out is marked also when another account holds a copy")
    void movedBeforeTheReplyWithACopyElsewhere() throws Exception {
        String original = arrives(first, INBOX);
        store(second, INBOX, original);
        String moved = messageRepository.findCopies(original).stream()
                .filter(copy -> copy.accountId().equals(first.getId())).findFirst().orElseThrow().stableId();
        mailFacade.moveToFolder(moved, "Archive");

        smtpMessageService.sendEmailAsync(first.getId(), reply(original), "send-moved-copy", null);
        await(() -> awaitedAnswers.findAwaited(List.of(original)).isEmpty() ? Optional.empty() : Optional.of(true));

        await(() -> {
            mailSyncService.performFullSyncCycle(first, "Archive", FolderRole.ARCHIVE);
            return answeredHere(original).size() < 2 ? Optional.empty() : Optional.of(true);
        });
        assertThat(messageRepository.findCopies(original)).filteredOn(copy -> copy.accountId().equals(first.getId()))
                .singleElement().satisfies(copy -> assertThat(copy.answered()).isTrue());
    }

    @Test
    @DisplayName("The note of a message that never comes back goes with a later answer, and with its account")
    void noteOfAMessageGoneForGood() {
        long old = System.currentTimeMillis() - AwaitedAnswers.KEPT_FOR.toMillis() - 1_000;
        awaitedAnswers.record("<old@example.com>", first.getId(), old);
        awaitedAnswers.record("<again@example.com>", first.getId(), old);

        assertThat(messageService.markAnsweredByUser(first.getId(), "<gone@example.com>")).isEmpty();
        assertThat(
                awaitedAnswers.findAwaited(List.of("<old@example.com>", "<again@example.com>", "<gone@example.com>")))
                .containsExactly("<gone@example.com>");

        assertThat(messageService.markAnsweredByUser(second.getId(), "<gone@example.com>")).as("answered twice")
                .isEmpty();
        accountRepository.deleteById(first.getId());
        assertThat(awaitedAnswers.findAwaited(List.of("<gone@example.com>"))).isEmpty();
    }

    private void move(String messageId, String folder) {
        String stableId = messageRepository.findCopies(messageId).getFirst().stableId();
        mailFacade.moveToFolder(stableId, folder);
    }

    private static MailRequest reply(String original) {
        return new MailRequest(CORRESPONDENT, null, null, "Re: Question " + UUID.randomUUID(), "The answer", List.of(),
                original, original);
    }

    private List<Boolean> answeredHere(String messageId) {
        return messageRepository.findCopies(messageId).stream().map(MessageCopyRow::answered).toList();
    }

    private String arrives(AccountEntity account, String folder) throws Exception {
        String messageId = "<" + UUID.randomUUID() + "@greenmail.local>";
        store(account, folder, messageId);
        return messageId;
    }

    /** Puts a message into the folder on the server and downloads it. */
    private void store(AccountEntity account, String folderName, String messageId) throws Exception {
        String raw = String.join("\r\n", "From: " + CORRESPONDENT, "To: " + account.getEmail(), "Subject: Question",
                "Message-ID: " + messageId, "Date: Sat, 28 Nov 2026 12:00:00 +0100", "MIME-Version: 1.0",
                "Content-Type: text/plain; charset=UTF-8", "", "A question.", "");
        try (Store store = connect(account.getEmail())) {
            MimeMessage message = new MimeMessage(Session.getInstance(new Properties()),
                    new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)));
            store.getFolder(folderName).appendMessages(new Message[]{message});
        }
        FolderRole role = INBOX.equals(folderName) ? FolderRole.INBOX : FolderRole.ARCHIVE;
        assertThat(mailSyncService.performFullSyncCycle(account, folderName, role)).isTrue();
    }

    private static void awaitAnsweredOnServer(String email, String folderName, String messageId) {
        await(() -> answeredOnServer(email, folderName, messageId) ? Optional.of(true) : Optional.empty());
    }

    private static boolean answeredOnServer(String email, String folderName, String messageId) {
        try (Store store = connect(email); Folder folder = store.getFolder(folderName)) {
            folder.open(Folder.READ_ONLY);
            Message[] found = folder.search(new HeaderTerm("Message-ID", messageId));
            assertThat(found).hasSize(1);
            return found[0].isSet(Flags.Flag.ANSWERED);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private AccountEntity account(String email) throws Exception {
        greenMail.setUser(email, email, PASSWORD);
        // Before any folder listing, so the roles resolve by name (GreenMail
        // advertises no SPECIAL-USE).
        try (Store store = connect(email)) {
            for (String name : List.of("Drafts", "Sent", "Archive")) {
                Folder folder = store.getFolder(name);
                if (!folder.exists()) {
                    folder.create(Folder.HOLDS_MESSAGES);
                }
            }
        }
        return accountRepository.findByEmail(email).orElseGet(() -> {
            MailServerSettings imap = new MailServerSettings("127.0.0.1", greenMail.getImaps().getPort(), true);
            MailServerSettings smtp = new MailServerSettings("127.0.0.1", greenMail.getSmtps().getPort(), true);
            accountService.createAccount(
                    new AccountCreateRequest("Answered IT", null, email, null, imap, smtp, email, PASSWORD));
            return accountRepository.findByEmail(email).orElseThrow();
        });
    }

    private static Store connect(String login) throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        Store store = Session.getInstance(props).getStore("imaps");
        store.connect("127.0.0.1", greenMail.getImaps().getPort(), login, PASSWORD);
        return store;
    }

    private static <T> T await(Supplier<Optional<T>> probe) {
        long deadline = System.nanoTime() + AWAIT_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Optional<T> value = probe.get();
            if (value.isPresent()) {
                return value.get();
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while awaiting a send", e);
            }
        }
        throw new AssertionError("Not seen within " + AWAIT_TIMEOUT);
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (Files.notExists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(item -> {
                try {
                    Files.deleteIfExists(item);
                } catch (Exception e) {
                    throw new IllegalStateException("Failed to delete test path " + item, e);
                }
            });
        }
    }
}
