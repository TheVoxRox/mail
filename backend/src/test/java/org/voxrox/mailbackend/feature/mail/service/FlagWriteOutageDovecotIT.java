package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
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

/**
 * {@link FlagWriteOutageGreenMailIT} on the other kind of flag sync (#1063): a
 * server that reports only what changed since the folder's MODSEQ. Gmail's
 * CONDSTORE and Dovecot's QRESYNC both work that way, and on both a write that
 * never reached the server left nothing to report — the message stayed read
 * here and unread on the server, in every other client and in the folder's
 * badge, for good. With the write kept and replayed, the STORE moves the
 * message's MODSEQ, and the resynchronized SELECT reports the flag back.
 * <p>
 * Runs against Dovecot, which advertises QRESYNC, through {@link TcpFaultProxy}
 * for a real socket outage; the spy on {@link FlagSyncService} pins that the
 * cycle after the outage took the QRESYNC path. Needs Docker and skips itself
 * without it, as {@link MailSyncQresyncDovecotIT} does.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // The only sync runs are the explicit ones below.
        "mail.client.sync.initial-delay=PT1H", "mail.client.imap.read-timeout=3s",
        "mail.client.imap.connection-timeout=3s", "mail.client.retry.initial-delay=100ms",
        "mail.client.retry.max-delay=300ms",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=FlagWriteOutageDovecotIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class FlagWriteOutageDovecotIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "FlagWriteOutageDovecotIT").toAbsolutePath()
            .normalize();

    private static final String EMAIL = "flag-outage-it@dovecot.test";
    private static final String LOGIN = "flag-outage-it";
    private static final String PASSWORD = "it-password";
    private static final String INBOX = "INBOX";

    static {
        try {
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

    @Container
    static final GenericContainer<?> DOVECOT = DovecotTestServer.container(PASSWORD);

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
     * The application's executor, replaced by one that runs a task on the caller's
     * thread, so the flag write has finished when {@code updateMessageFlag}
     * returns. Never read; Spring reads the annotation.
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
    private PendingFlagWriteRepository pendingFlagWrites;
    @MockitoSpyBean
    private FlagSyncService flagSyncService;

    @Test
    @DisplayName("A message read during an outage is read on the server, and here, after the next resynchronized cycle")
    void readDuringOutageReachesTheServer() throws Exception {
        proxy = new TcpFaultProxy(DOVECOT.getHost(), DOVECOT.getMappedPort(DovecotTestServer.IMAP_PORT));
        appendToInbox(message("Read during the outage"));
        // Through the proxy; SSL off, so the backend upgrades with STARTTLS, which the
        // test certificate's 127.0.0.1 satisfies.
        MailServerSettings server = new MailServerSettings("127.0.0.1", proxy.port(), false);
        accountService.createAccount(
                new AccountCreateRequest("Dovecot flag IT", null, EMAIL, null, server, server, LOGIN, PASSWORD));
        AccountEntity account = accountRepository.findByEmail(EMAIL).orElseThrow();

        // Cycle 1 stores the MODSEQ baseline the next SELECT resynchronizes from.
        assertThat(mailSyncService.performFullSyncCycle(account, INBOX)).as(() -> "cycle 1, " + lastError(account))
                .isTrue();
        assertThat(onlyRow(account).isSeen()).as("local seen after cycle 1").isFalse();

        proxy.dropConnections();
        proxy.refuse();
        mailFacade.updateMessageFlag(onlyRow(account).getStableId(), MessageFlag.SEEN, true);
        assertThat(seenWaits(onlyRow(account))).as("waiting for the server after the failed write").isTrue();

        proxy.restore();
        clearInvocations(flagSyncService);
        assertThat(mailSyncService.performFullSyncCycle(account, INBOX)).as(() -> "cycle 2, " + lastError(account))
                .isTrue();
        verify(flagSyncService).applyResyncEvents(any(), any());
        verify(flagSyncService, never()).syncMessageFlagsBatched(any());

        boolean seenOnServer = seenOnServer();
        MessageEntity row = onlyRow(account);
        assertSoftly(softly -> {
            softly.assertThat(seenOnServer).as("seen on the server after cycle 2").isTrue();
            softly.assertThat(row.isSeen()).as("local seen after cycle 2").isTrue();
            softly.assertThat(seenWaits(row)).as("still waiting after cycle 2").isFalse();
        });
    }

    private String lastError(AccountEntity account) {
        return "last_error: " + accountRepository.findById(account.getId()).orElseThrow().getLastError();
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

    /** A second client, straight to Dovecot ({@link DovecotTestServer#connect}). */
    private static void appendToInbox(Message message) throws Exception {
        Store store = DovecotTestServer.connect(DOVECOT, LOGIN, PASSWORD);
        try {
            Folder inbox = store.getFolder(INBOX);
            inbox.appendMessages(new Message[]{message});
        } finally {
            store.close();
        }
    }

    private static boolean seenOnServer() throws Exception {
        Store store = DovecotTestServer.connect(DOVECOT, LOGIN, PASSWORD);
        try {
            Folder inbox = store.getFolder(INBOX);
            inbox.open(Folder.READ_ONLY);
            try {
                assertThat(inbox.getMessageCount()).as("messages on the server").isEqualTo(1);
                return inbox.getMessage(1).isSet(Flags.Flag.SEEN);
            } finally {
                inbox.close(false);
            }
        } finally {
            store.close();
        }
    }

    private static MimeMessage message(String subject) throws Exception {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom(new InternetAddress("sender@example.com"));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(EMAIL));
        message.setSubject(subject);
        message.setText("Body of " + subject);
        message.setHeader("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC)));
        message.saveChanges();
        return message;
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
