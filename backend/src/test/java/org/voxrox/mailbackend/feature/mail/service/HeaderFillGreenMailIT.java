package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.util.AopTestUtils;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.MailSummaryResponse;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * The scheduled pass fills the headers of the folders it syncs, one step a
 * pass, until the mirror holds the whole folder or the local window limit
 * (#1128), against a live IMAP server. The window, the step and the limit are
 * small so a pass or two cover a folder; the arithmetic is the point. Each test
 * has a GreenMail user and an account of its own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // The only sync runs are the explicit ones below.
        "mail.client.sync.initial-delay=PT1H", "mail.client.sync.window-size=20",
        "mail.client.sync.header-fill-batch-size=30", "mail.client.sync.local-window-limit=70"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class HeaderFillGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "HeaderFillGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String PASSWORD = "fill-it-password";
    private static final String INBOX = "INBOX";
    private static final String ARCHIVE = "Archive";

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
    private MessageRepository messageRepository;
    @Autowired
    private MailSyncService mailSyncService;
    @Autowired
    private MailFacade mailFacade;

    @Test
    @DisplayName("A folder below the limit ends up mirrored whole, and search finds its oldest message")
    void aFolderBelowTheLimitIsMirroredWhole() throws Exception {
        AccountEntity account = accountOf("whole");
        // 65 messages, the oldest the only one about a quokka.
        append(account, INBOX, 65);

        pass(account);
        // The first window of 20, and one step of 30 below it.
        assertThat(localUids(account, INBOX)).containsExactlyElementsOf(serverUids(account, INBOX).subList(15, 65));
        assertThat(search(account, "quokka")).as("before the mirror reaches it").isEmpty();

        pass(account);
        assertThat(localUids(account, INBOX)).containsExactlyElementsOf(serverUids(account, INBOX));
        assertThat(search(account, "quokka")).extracting(MailSummaryResponse::subject)
                .containsExactly("Message 1 about a quokka");
    }

    @Test
    @DisplayName("The archive is synced and filled up to the limit, and then left as it is")
    void theArchiveIsFilledToTheLimit() throws Exception {
        AccountEntity account = accountOf("limit");
        createFolder(account, ARCHIVE);
        append(account, ARCHIVE, 100);
        List<Long> server = serverUids(account, ARCHIVE);

        pass(account);
        assertThat(localUids(account, ARCHIVE)).as("the archive's cycle and one step")
                .containsExactlyElementsOf(server.subList(50, 100));

        pass(account);
        // The step would reach 80; the limit of 70 stops it at the newest 70.
        assertThat(localUids(account, ARCHIVE)).containsExactlyElementsOf(server.subList(30, 100));

        pass(account);
        assertThat(localUids(account, ARCHIVE)).as("nothing brought only to be pruned")
                .containsExactlyElementsOf(server.subList(30, 100));
    }

    private AccountEntity accountOf(String name) {
        String login = "fill-" + name;
        String email = login + "@greenmail.local";
        greenMail.setUser(email, login, PASSWORD);
        MailServerSettings server = new MailServerSettings("127.0.0.1", greenMail.getImaps().getPort(), true);
        accountService.createAccount(
                new AccountCreateRequest("GreenMail fill IT", null, email, null, server, server, login, PASSWORD));
        return accountRepository.findByEmail(email).orElseThrow();
    }

    /** The account's pass, as the scheduler runs it. */
    private void pass(AccountEntity account) {
        AopTestUtils.<MailSyncService>getUltimateTargetObject(mailSyncService)
                .syncAllFolders(accountRepository.findById(account.getId()).orElseThrow(), SyncTrigger.SCHEDULED);
    }

    private List<Long> localUids(AccountEntity account, String folderName) {
        return messageRepository.findUidsByAccountAndFolder(account.getId(), folderName).stream().sorted().toList();
    }

    private List<MailSummaryResponse> search(AccountEntity account, String query) {
        return mailFacade.searchEmails(account.getId(), query, 0, 20).getContent();
    }

    @FunctionalInterface
    private interface FolderAction<T> {
        T apply(Folder folder) throws Exception;
    }

    /**
     * A second client of the account's mailbox, as webmail or a phone would be. The
     * login is the address's local part ({@link #accountOf}).
     */
    private <T> T withFolder(AccountEntity account, String name, FolderAction<T> action) throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        Store store = Session.getInstance(props).getStore("imaps");
        String login = account.getEmail().substring(0, account.getEmail().indexOf('@'));
        store.connect("127.0.0.1", greenMail.getImaps().getPort(), login, PASSWORD);
        try {
            return action.apply(store.getFolder(name));
        } finally {
            store.close();
        }
    }

    private void createFolder(AccountEntity account, String name) throws Exception {
        withFolder(account, name, folder -> folder.create(Folder.HOLDS_MESSAGES));
    }

    /**
     * {@code count} messages, oldest first; the first is the one about a quokka.
     */
    private void append(AccountEntity account, String folderName, int count) throws Exception {
        Session session = Session.getInstance(new Properties());
        List<Message> messages = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            MimeMessage message = new MimeMessage(session);
            message.setFrom(new InternetAddress("sender@example.com"));
            message.setRecipient(Message.RecipientType.TO, new InternetAddress(account.getEmail()));
            message.setSubject(i == 1 ? "Message 1 about a quokka" : "Message " + i);
            message.setText("Body " + i);
            message.saveChanges();
            messages.add(message);
        }
        withFolder(account, folderName, folder -> {
            folder.open(Folder.READ_WRITE);
            try {
                folder.appendMessages(messages.toArray(Message[]::new));
            } finally {
                folder.close(false);
            }
            return null;
        });
    }

    private List<Long> serverUids(AccountEntity account, String folderName) throws Exception {
        return withFolder(account, folderName, folder -> {
            folder.open(Folder.READ_ONLY);
            try {
                UIDFolder uids = (UIDFolder) folder;
                List<Long> result = new ArrayList<>();
                for (Message message : folder.getMessages()) {
                    result.add(uids.getUID(message));
                }
                return result;
            } finally {
                folder.close(false);
            }
        });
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
