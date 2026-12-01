package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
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
import org.voxrox.mailbackend.feature.mail.dto.MessageFlag;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.entity.PendingFlagWriteEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingFlagWriteRepository;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * A flag the user changes while the server cannot take it (#1063). The local
 * row is written first and the server write is dispatched after it
 * ({@link MailFacade#updateMessageFlag}), so an outage meets only the server
 * half. On 2026-11-30 an outlook.com account answered every new connection
 * "User is authenticated but not connected." for about 26 seconds, and the
 * {@code SEEN=true} of one Inbox message was logged and dropped that way; the
 * next pass then put the message back to unread, and the server never learned
 * it had been read. The first version of
 * {@link #readDuringOutageReachesTheServer}, without the assertions on the
 * mark, failed in exactly that shape against the code before the fix: unread on
 * the server and unread here.
 * <p>
 * GreenMail advertises no CONDSTORE, so every pass takes the full flag compare,
 * the path Exchange Online and seznam.cz take as well, and the one on which the
 * server's value used to overwrite the user's. The backend reaches it through
 * {@link TcpFaultProxy}, so the outage is a real socket failure in the real
 * service graph.
 * <p>
 * The user mail executor is replaced by one that runs a task on the caller's
 * thread, so the flag write has finished, one way or the other, when
 * {@code updateMessageFlag} returns. Each test has an account of its own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // The only sync runs are the explicit ones below.
        "mail.client.sync.initial-delay=PT1H", "mail.client.imap.read-timeout=3s",
        "mail.client.imap.connection-timeout=3s", "mail.client.retry.initial-delay=100ms",
        "mail.client.retry.max-delay=300ms",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=FlagWriteOutageGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class FlagWriteOutageGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "FlagWriteOutageGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String PASSWORD = "flag-outage-it-password";
    private static final String INBOX = "INBOX";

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
    @Autowired
    private MessageService messageService;
    @Autowired
    private PendingFlagWriteRepository pendingFlagWrites;

    @BeforeEach
    void setUp() throws Exception {
        if (proxy == null) {
            proxy = new TcpFaultProxy("127.0.0.1", greenMail.getImaps().getPort());
        }
        proxy.restore();
    }

    @Test
    @DisplayName("A message read during an outage is read on the server, and still read here, after the next pass")
    void readDuringOutageReachesTheServer() throws Exception {
        AccountEntity account = accountWithOneMessage("outage");

        // The provider stops opening sessions: the pooled one is gone, new ones fail.
        proxy.dropConnections();
        proxy.refuse();
        mailFacade.updateMessageFlag(onlyRow(account).getStableId(), MessageFlag.SEEN, true);
        assertThat(onlyRow(account).isSeen()).as("local seen right after the click").isTrue();
        assertThat(seenWaits(onlyRow(account))).as("waiting for the server after the failed write").isTrue();

        // The outage ends before the next scheduled pass.
        proxy.restore();
        assertThat(pass(account)).as("error after the pass that followed the outage").isNull();

        boolean seenOnServer = seenOnServer("outage");
        MessageEntity row = onlyRow(account);
        assertSoftly(softly -> {
            softly.assertThat(seenOnServer).as("seen on the server after the next pass").isTrue();
            softly.assertThat(row.isSeen()).as("local seen after the next pass").isTrue();
            softly.assertThat(seenWaits(row)).as("still waiting after the next pass").isFalse();
        });
    }

    @Test
    @DisplayName("A change whose write never ran, as when the app stops first, is written by the next pass")
    void changeWhoseWriteNeverRanReachesTheServer() throws Exception {
        AccountEntity account = accountWithOneMessage("stopped");

        // What updateMessageFlag commits before it dispatches the write that never
        // runs.
        messageService.updateFlagByUser(onlyRow(account).getStableId(), MessageFlag.SEEN, true);

        assertThat(pass(account)).as("error after the next pass").isNull();

        boolean seenOnServer = seenOnServer("stopped");
        MessageEntity row = onlyRow(account);
        assertSoftly(softly -> {
            softly.assertThat(seenOnServer).as("seen on the server after the next pass").isTrue();
            softly.assertThat(row.isSeen()).as("local seen after the next pass").isTrue();
            softly.assertThat(seenWaits(row)).as("still waiting after the next pass").isFalse();
        });
    }

    @Test
    @DisplayName("A change the server takes at once is stored there and leaves nothing waiting")
    void changeTheServerTakesLeavesNothingWaiting() throws Exception {
        AccountEntity account = accountWithOneMessage("online");

        mailFacade.updateMessageFlag(onlyRow(account).getStableId(), MessageFlag.SEEN, true);

        assertThat(seenOnServer("online")).as("seen on the server right after the click").isTrue();
        assertThat(seenWaits(onlyRow(account))).as("waiting after the write").isFalse();
        assertThat(pass(account)).as("error after the next pass").isNull();
        assertThat(onlyRow(account).isSeen()).as("local seen after the next pass").isTrue();
    }

    @Test
    @DisplayName("A message read and moved before its write ran arrives read in the target folder")
    void readThenMovedArrivesRead() throws Exception {
        AccountEntity account = accountWithOneMessage("moved", "Archive");

        // What updateMessageFlag commits before it dispatches the write, which has not
        // run yet when the user moves the message: the move deletes the row, and the
        // mark with it.
        String stableId = onlyRow(account).getStableId();
        messageService.updateFlagByUser(stableId, MessageFlag.SEEN, true);
        mailFacade.moveToFolder(stableId, "Archive");

        assertThat(seenOnServer("moved", "Archive")).as("seen on the server in the target folder").isTrue();
    }

    /**
     * An account of its own for the test, reaching GreenMail through the proxy,
     * with one unread message the first pass has mirrored, and the given folders
     * created on the server before that pass lists them.
     */
    private AccountEntity accountWithOneMessage(String name, String... folders) throws Exception {
        String email = name + "@greenmail.local";
        greenMail.setUser(email, name, PASSWORD).deliver(GreenMailUtil.createTextEmail(email, "sender@example.com",
                "Message of " + name, "body", greenMail.getImaps().getServerSetup()));
        for (String folder : folders) {
            Store store = directStore(name);
            try {
                assertThat(store.getFolder(folder).create(Folder.HOLDS_MESSAGES)).as("folder %s created", folder)
                        .isTrue();
            } finally {
                store.close();
            }
        }
        MailServerSettings server = new MailServerSettings("127.0.0.1", proxy.port(), true);
        accountService.createAccount(
                new AccountCreateRequest("Flag IT " + name, null, email, null, server, server, name, PASSWORD));
        AccountEntity account = accountRepository.findByEmail(email).orElseThrow();

        assertThat(pass(account)).as("error after the first pass").isNull();
        assertThat(onlyRow(account).isSeen()).as("local seen after the first pass").isFalse();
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

    /** Whether the message's read state waits for the server (#1063). */
    private boolean seenWaits(MessageEntity row) {
        return pendingFlagWrites.findById(row.getId()).map(PendingFlagWriteEntity::isSeenPending).orElse(false);
    }

    private MessageEntity onlyRow(AccountEntity account) {
        List<MessageEntity> rows = messageRepository
                .findByAccountIdAndFolderName(account.getId(), INBOX, PageRequest.of(0, 10)).getContent();
        assertThat(rows).as("rows in %s", INBOX).hasSize(1);
        return rows.getFirst();
    }

    /** What a second client sees: its own session, straight to GreenMail. */
    private static boolean seenOnServer(String login) throws Exception {
        return seenOnServer(login, INBOX);
    }

    private static boolean seenOnServer(String login, String folderName) throws Exception {
        Store store = directStore(login);
        try {
            Folder folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            try {
                assertThat(folder.getMessageCount()).as("messages on the server in %s", folderName).isEqualTo(1);
                return folder.getMessage(1).isSet(Flags.Flag.SEEN);
            } finally {
                folder.close(false);
            }
        } finally {
            store.close();
        }
    }

    private static Store directStore(String login) throws Exception {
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
