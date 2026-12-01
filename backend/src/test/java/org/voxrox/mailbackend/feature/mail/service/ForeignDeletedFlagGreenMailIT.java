package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.util.AopTestUtils;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * A message another client marked {@code \Deleted} stays on the server through
 * everything this client does to the folder's other messages (#1067).
 *
 * <p>
 * "Mark as deleted" is a mode, not a failure: Thunderbird, mutt and Alpine can
 * leave a deleted message in its folder, struck through, until the user
 * compacts or expunges, and RFC 3501 gives the expunge to the client that asks
 * for it. This client used to ask on every folder it opened to write: the
 * folder executor closed a read-write folder with {@code close(true)}, which
 * Angus sends as {@code CLOSE}, and {@code CLOSE} removes every message
 * carrying {@code \Deleted} (RFC 3501 §6.4.2). Marking one message read, moving
 * one or deleting one in that folder therefore destroyed whatever the other
 * client had only marked. A permanent delete did it twice over, with a plain
 * {@code EXPUNGE} first.
 *
 * <p>
 * The other client here is a second Jakarta Mail session of the test's own, and
 * the server is GreenMail, whose {@code CLOSE} expunges as the RFC says.
 * GreenMail advertises {@code UIDPLUS} and {@code MOVE} but not
 * {@code UNSELECT}, so closing without an expunge takes Angus's other route,
 * {@code EXAMINE} then {@code CLOSE}; the route through {@code UNSELECT} is a
 * single command the same line of Angus chooses, and no server in these tests
 * offers it.
 *
 * <p>
 * Each action runs on the service's target rather than its proxy, so the
 * asynchronous ones run on the test thread: the assertion then follows the
 * folder's close instead of racing it, and the hop onto the executor is not
 * what this test is about.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // Keep the background scheduler out of the test; the actions are explicit.
        "mail.client.sync.initial-delay=PT1H",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=ForeignDeletedFlagGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class ForeignDeletedFlagGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "ForeignDeletedFlagGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String EMAIL = "foreign-deleted-it@greenmail.local";
    private static final String LOGIN = "foreign-deleted-user";
    private static final String PASSWORD = "foreign-deleted-password";
    private static final String INBOX = "INBOX";
    private static final String ARCHIVE = "Archive";

    /** The message the other client marked deleted and left in the folder. */
    private static final String MARKED_ELSEWHERE = "Marked deleted in another client";
    /** The message this client acts on. */
    private static final String ACTED_ON = "Acted on by VoxRox";

    static {
        try {
            // Before the extension below opens GreenMail's TLS listener: the backend
            // connects to it over TLS only (audit B1-4).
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
            new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_IMAPS)).withPerMethodLifecycle(false);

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
    private ImapActionService imapActionService;
    @Autowired
    private MailSyncService mailSyncService;
    @Autowired
    private MessageService messageService;
    @Autowired
    private MessageRepository messageRepository;

    private AccountEntity account;
    private ImapActionService actions;
    private long actedOnUid;

    @BeforeEach
    void setUp() throws Exception {
        greenMail.setUser(EMAIL, LOGIN, PASSWORD);
        greenMail.purgeEmailFromAllMailboxes();
        account = accountRepository.findByEmail(EMAIL).orElseGet(() -> {
            MailServerSettings server = new MailServerSettings("127.0.0.1", greenMail.getImaps().getPort(), true);
            accountService.createAccount(
                    new AccountCreateRequest("Foreign deleted IT", null, EMAIL, null, server, server, LOGIN, PASSWORD));
            return accountRepository.findByEmail(EMAIL).orElseThrow();
        });
        actions = AopTestUtils.getUltimateTargetObject(imapActionService);

        withStore(store -> {
            Folder archive = store.getFolder(ARCHIVE);
            if (!archive.exists()) {
                archive.create(Folder.HOLDS_MESSAGES);
            }
            Folder inbox = store.getFolder(INBOX);
            inbox.appendMessages(new Message[]{message(MARKED_ELSEWHERE), message(ACTED_ON)});

            /*
             * The other client marks one message deleted and leaves, without expunging —
             * close(false) — the way a client in "mark as deleted" mode does.
             */
            inbox.open(Folder.READ_WRITE);
            try {
                for (Message candidate : inbox.getMessages()) {
                    if (MARKED_ELSEWHERE.equals(candidate.getSubject())) {
                        candidate.setFlag(Flags.Flag.DELETED, true);
                    } else if (ACTED_ON.equals(candidate.getSubject())) {
                        actedOnUid = ((UIDFolder) inbox).getUID(candidate);
                    }
                }
            } finally {
                inbox.close(false);
            }
            return null;
        });
        assertThat(subjectsIn(INBOX)).as("the folder as the other client left it")
                .containsExactlyInAnyOrder(MARKED_ELSEWHERE, ACTED_ON);
    }

    @Test
    @DisplayName("Marking a message read keeps a message another client marked deleted")
    void markingReadKeepsAMessageMarkedDeletedElsewhere() throws Exception {
        /*
         * The click's path (#1063): a pass mirrors the folder, the click marks the row
         * as waiting for the server, and its dispatched write stores what waits.
         */
        mirrorTheFolder();
        messageService.updateFlagByUser(actedOnRow().getStableId(), MessageFlag.SEEN, true);
        actions.writePendingFlagsAsync(account.getId(), INBOX, actedOnUid);

        assertThat(seenIn(INBOX, ACTED_ON)).as("the flag write itself").isTrue();
        assertMarkedMessageKept();
    }

    private MessageEntity actedOnRow() {
        return messageRepository.findByAccountIdAndFolderName(account.getId(), INBOX, PageRequest.of(0, 50))
                .getContent().stream().filter(row -> row.getUid() == actedOnUid).findFirst()
                .orElseThrow(() -> new AssertionError("The pass mirrored no row for UID " + actedOnUid));
    }

    @Test
    @DisplayName("Moving a message keeps a message another client marked deleted")
    void movingKeepsAMessageMarkedDeletedElsewhere() throws Exception {
        // The move's path (#1063): the row goes with a record, and the dispatch carries
        // the record out.
        mirrorTheFolder();
        messageService.deleteByUser(actedOnRow().getStableId(), ARCHIVE);
        actions.moveOnServerAsync(account.getId(), INBOX, actedOnUid);

        assertThat(subjectsIn(ARCHIVE)).as("the move itself").containsExactly(ACTED_ON);
        assertMarkedMessageKept();
    }

    @Test
    @DisplayName("Deleting a message in the trash keeps a message another client marked deleted")
    void deleteInTrashKeepsAMessageMarkedDeletedElsewhere() throws Exception {
        // A delete inside the trash is a record without a target; the folder's name
        // does not enter into it.
        mirrorTheFolder();
        messageService.deleteByUser(actedOnRow().getStableId(), null);
        actions.hardDeleteAsync(account.getId(), INBOX, actedOnUid);

        assertThat(subjectsIn(INBOX)).as("the delete itself").doesNotContain(ACTED_ON);
        assertMarkedMessageKept();
    }

    private void mirrorTheFolder() {
        AopTestUtils.<MailSyncService>getUltimateTargetObject(mailSyncService)
                .syncAllFolders(accountRepository.findById(account.getId()).orElseThrow(), SyncTrigger.SCHEDULED);
    }

    @Test
    @DisplayName("Deleting a message permanently keeps a message another client marked deleted")
    void hardDeleteKeepsAMessageMarkedDeletedElsewhere() throws Exception {
        boolean deleted = actions.hardDelete(account.getId(), INBOX, actedOnUid);

        assertThat(deleted).as("the delete itself").isTrue();
        assertMarkedMessageKept();
    }

    /**
     * The folder holds exactly the message the other client marked, still marked:
     * the acted-on message is gone or kept as its own assertion says, and nothing
     * this client did removed or unmarked the other one.
     */
    private void assertMarkedMessageKept() throws Exception {
        List<String> subjects = subjectsIn(INBOX);
        assertThat(subjects).as("the message the other client only marked deleted").contains(MARKED_ELSEWHERE);
        assertThat(deletedFlagIn(INBOX, MARKED_ELSEWHERE)).as("and it is still marked").isTrue();
    }

    private List<String> subjectsIn(String folderName) throws Exception {
        return withStore(store -> {
            Folder folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            try {
                List<String> subjects = new ArrayList<>();
                for (Message m : folder.getMessages()) {
                    subjects.add(m.getSubject());
                }
                return subjects;
            } finally {
                folder.close(false);
            }
        });
    }

    private boolean seenIn(String folderName, String subject) throws Exception {
        return flagIn(folderName, subject, Flags.Flag.SEEN);
    }

    private boolean deletedFlagIn(String folderName, String subject) throws Exception {
        return flagIn(folderName, subject, Flags.Flag.DELETED);
    }

    private boolean flagIn(String folderName, String subject, Flags.Flag flag) throws Exception {
        return withStore(store -> {
            Folder folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            try {
                for (Message m : folder.getMessages()) {
                    if (subject.equals(m.getSubject())) {
                        return m.isSet(flag);
                    }
                }
                throw new AssertionError("No message '" + subject + "' in " + folderName);
            } finally {
                folder.close(false);
            }
        });
    }

    private static MimeMessage message(String subject) throws Exception {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom(new InternetAddress("sender@example.com"));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(EMAIL));
        message.setSubject(subject);
        message.setText("Body of " + subject);
        message.saveChanges();
        return message;
    }

    @FunctionalInterface
    private interface StoreAction<R> {
        R apply(Store store) throws Exception;
    }

    /**
     * Runs an action on a fresh IMAP session of the test's own, separate from the
     * backend's pooled connections: the other client.
     */
    private <R> R withStore(StoreAction<R> action) throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        Session session = Session.getInstance(props);
        try (Store store = session.getStore("imaps")) {
            store.connect("127.0.0.1", greenMail.getImaps().getPort(), LOGIN, PASSWORD);
            return action.apply(store);
        }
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
