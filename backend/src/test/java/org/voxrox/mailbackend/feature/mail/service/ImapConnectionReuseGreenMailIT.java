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

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.util.AopTestUtils;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * The work an account's connection already carries does not log in another one.
 * <p>
 * Angus pools one connection per store by default, and an open folder holds it.
 * A command sent to the store while a folder was open, or a second folder
 * opened beside the first, therefore logged a new connection in, and the
 * folder's own was logged out when it closed. A sync pass did that once per
 * folder, through the capability check of its flag sync, and a move once per
 * message, through the target it opened. Measured in the running app on
 * 2026-12-01: every folder of every account of a pass opened a connection of
 * its own, and deleting 39 messages from a Gmail spam folder one by one cost
 * about 39 sign-ins in four minutes, after which Gmail answered slowly and
 * twice with {@code NO System Error}.
 * <p>
 * The backend reaches GreenMail through {@link TcpFaultProxy}, which counts the
 * connections it accepts, so what is asserted is the number of sessions the
 * server saw. GreenMail advertises MOVE and no CONDSTORE: the pass checks the
 * capabilities on every folder, the path Gmail, Exchange Online and seznam.cz
 * all take. The user mail executor runs a task on the caller's thread, so a
 * move has finished when the facade returns.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // The only sync runs are the explicit ones below.
        "mail.client.sync.initial-delay=PT1H",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=ImapConnectionReuseGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class ImapConnectionReuseGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "ImapConnectionReuseGreenMailIT")
            .toAbsolutePath().normalize();

    private static final String PASSWORD = "reuse-it-password";
    private static final String INBOX = "INBOX";
    private static final String TRASH = "Trash";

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

    private static TcpFaultProxy proxy;

    @AfterAll
    static void tearDown() throws Exception {
        if (proxy != null) {
            proxy.close();
        }
        System.clearProperty("app.data-dir");
        System.clearProperty("logging.file.name");
        System.clearProperty("spring.security.oauth2.client.registration.google.client-id");
        System.clearProperty("spring.security.oauth2.client.registration.google.client-secret");
        System.clearProperty("spring.security.oauth2.client.registration.microsoft.client-id");
    }

    /**
     * The application's executor, replaced; never read, Spring reads the
     * annotation.
     */
    @SuppressWarnings("UnusedVariable")
    @TestBean(name = "userMailExecutor")
    private AsyncTaskExecutor userMailExecutor;

    static AsyncTaskExecutor userMailExecutor() {
        return new TaskExecutorAdapter(Runnable::run);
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

    @BeforeEach
    void setUp() throws Exception {
        if (proxy == null) {
            proxy = new TcpFaultProxy("127.0.0.1", greenMail.getImaps().getPort());
        }
    }

    @Test
    @DisplayName("A pass over every folder runs on the connection the first pass opened")
    void passOpensNoConnection() throws Exception {
        AccountEntity account = accountWithMessages("pass", "first", "second");
        int before = proxy.acceptedConnections();

        assertThat(pass(account)).as("error after the second pass").isNull();

        assertThat(proxy.acceptedConnections() - before).as("connections the second pass opened").isZero();
    }

    @Test
    @DisplayName("A move by IMAP MOVE runs on the connection the source folder holds")
    void moveOpensNoConnection() throws Exception {
        AccountEntity account = accountWithMessages("move", "older", "moved");
        int before = proxy.acceptedConnections();

        mailFacade.moveToTrash(row(account, "moved").getStableId());

        assertThat(subjectsOnServer("move", TRASH)).as("trash on the server after the move").containsExactly("moved");
        assertThat(proxy.acceptedConnections() - before).as("connections the move opened").isZero();
    }

    /**
     * An account of its own for the test, reaching GreenMail through the proxy,
     * with a trash folder and the given messages in the inbox, all mirrored by a
     * first pass, which opens the connection the rest of the test should reuse.
     */
    private AccountEntity accountWithMessages(String name, String... subjects) throws Exception {
        String email = name + "@greenmail.local";
        GreenMailUser user = greenMail.setUser(email, name, PASSWORD);
        for (String subject : subjects) {
            user.deliver(GreenMailUtil.createTextEmail(email, "sender@example.com", subject, "body of " + subject,
                    greenMail.getImaps().getServerSetup()));
        }
        createFolderOnServer(name, TRASH);
        MailServerSettings server = new MailServerSettings("127.0.0.1", proxy.port(), true);
        accountService.createAccount(
                new AccountCreateRequest("Reuse IT " + name, null, email, null, server, server, name, PASSWORD));
        AccountEntity account = accountRepository.findByEmail(email).orElseThrow();

        assertThat(pass(account)).as("error after the first pass").isNull();
        assertThat(rows(account).stream().map(MessageEntity::getSubject).toList())
                .as("local inbox after the first pass").containsExactlyInAnyOrder(subjects);
        return account;
    }

    /**
     * One whole-account pass, the one the scheduler runs, on the service itself
     * rather than through its {@code @Async} proxy. Returns the account's error
     * code afterwards.
     */
    private @Nullable String pass(AccountEntity account) {
        MailSyncService direct = AopTestUtils.getUltimateTargetObject(mailSyncService);
        direct.syncAllFolders(accountRepository.findById(account.getId()).orElseThrow(), SyncTrigger.SCHEDULED);
        return accountRepository.findLastErrorCode(account.getId()).orElse(null);
    }

    private MessageEntity row(AccountEntity account, String subject) {
        return rows(account).stream().filter(row -> subject.equals(row.getSubject())).findFirst()
                .orElseThrow(() -> new AssertionError("no local row '" + subject + "' in " + INBOX));
    }

    private List<MessageEntity> rows(AccountEntity account) {
        return messageRepository.findByAccountIdAndFolderName(account.getId(), INBOX, PageRequest.of(0, 50))
                .getContent();
    }

    /** What a second client sees: its own session, straight to GreenMail. */
    private static List<String> subjectsOnServer(String login, String folderName) throws Exception {
        Store store = secondClient(login);
        try {
            Folder folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            try {
                List<String> subjects = new ArrayList<>();
                for (Message message : folder.getMessages()) {
                    subjects.add(message.getSubject());
                }
                return subjects;
            } finally {
                folder.close(false);
            }
        } finally {
            store.close();
        }
    }

    private static void createFolderOnServer(String login, String folderName) throws Exception {
        Store store = secondClient(login);
        try {
            Folder folder = store.getFolder(folderName);
            if (!folder.exists()) {
                assertThat(folder.create(Folder.HOLDS_MESSAGES)).as("%s created on the server", folderName).isTrue();
            }
        } finally {
            store.close();
        }
    }

    private static Store secondClient(String login) throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        Store store = Session.getInstance(props).getStore("imaps");
        store.connect("127.0.0.1", greenMail.getImaps().getPort(), login, PASSWORD);
        return store;
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (Files.notExists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            for (Path item : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(item);
            }
        }
    }
}
