package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Comparator;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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

/**
 * A server that ends the session under a folder's EXAMINE, on the wire and
 * through the whole pass. On 2026-12-16 Outlook.com answered the EXAMINE of
 * Drafts with {@code * BYE Session invalidated - AccessTokenExpired} once the
 * account's OAuth token had expired, and seznam.cz dropped a pooled connection
 * at the EXAMINE of its spam folder. Angus reports either as a plain
 * MessagingException from {@code IMAPFolder.open}, which the folder cycle's
 * retry did not take for a closed connection, so the pass failed and the
 * account showed an error until the next one, five minutes later.
 * <p>
 * {@link HostileImapServer} sends that BYE, which GreenMail cannot be made to
 * send, and closes the connection. Outlook's text is the one used; a dropped
 * connection reaches the same code, since Angus reads the end of the stream as
 * a BYE of its own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // The only sync runs are the explicit ones below.
        "mail.client.sync.initial-delay=PT1H", "mail.client.imap.read-timeout=3s",
        "mail.client.imap.connection-timeout=3s", "mail.client.retry.initial-delay=100ms",
        "mail.client.retry.max-delay=300ms",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=SessionEndedAtFolderOpenIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class SessionEndedAtFolderOpenIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "SessionEndedAtFolderOpenIT").toAbsolutePath()
            .normalize();

    private static final String EMAIL = "session-ended-it@example.test";

    private static final HostileImapServer SERVER;

    static {
        try {
            // Before the server starts: it presents the test certificate, and the
            // backend trusts only that one.
            TestTls.install();
            deleteRecursively(DATA_DIR);
            Files.createDirectories(DATA_DIR.resolve("logs"));
            System.setProperty("app.data-dir", DATA_DIR.toString());
            System.setProperty("logging.file.name", DATA_DIR.resolve("logs").resolve("mail.log").toString());
            System.setProperty("spring.security.oauth2.client.registration.google.client-id", "dummy-client-id");
            System.setProperty("spring.security.oauth2.client.registration.google.client-secret",
                    "dummy-client-secret");
            System.setProperty("spring.security.oauth2.client.registration.microsoft.client-id", "dummy-client-id");
            SERVER = new HostileImapServer();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @AfterAll
    static void tearDown() throws Exception {
        SERVER.close();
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
    private MailSyncService mailSyncService;

    private AccountEntity account;

    @BeforeEach
    void setUp() {
        account = accountRepository.findByEmail(EMAIL).orElseGet(() -> {
            MailServerSettings server = new MailServerSettings("127.0.0.1", SERVER.port(), true);
            accountService.createAccount(new AccountCreateRequest("Session ended IT", null, EMAIL, null, server, server,
                    "user", "password"));
            return accountRepository.findByEmail(EMAIL).orElseThrow();
        });
        accountRepository.clearLastError(account.getId(), LocalDateTime.now());
    }

    @Test
    @DisplayName("A session the server ends at a folder's EXAMINE is rebuilt within the pass, which ends without an error")
    void aSessionEndedAtTheOpenIsRebuiltWithinThePass() {
        // An ordinary pass first, so the BYE meets a pooled connection, as it did.
        assertThat(pass().getLastErrorCode()).as("error after an ordinary pass").isNull();
        SERVER.endSessionAtNextOpen("Session invalidated - AccessTokenExpired");
        int opensBefore = SERVER.opens();

        AccountEntity after = pass();

        assertThat(after.getLastErrorCode()).as("error after the pass that met the BYE").isNull();
        // The open the BYE ended, and the one on the connection that replaced it.
        assertThat(SERVER.opens() - opensBefore).as("opens of INBOX").isEqualTo(2);
    }

    /**
     * One whole-account pass, the one the scheduler runs, called on the service
     * itself rather than through its {@code @Async} proxy so it finishes before
     * this returns.
     */
    private AccountEntity pass() {
        MailSyncService direct = AopTestUtils.getUltimateTargetObject(mailSyncService);
        direct.syncAllFolders(accountRepository.findById(account.getId()).orElseThrow(), SyncTrigger.SCHEDULED);
        return accountRepository.findById(account.getId()).orElseThrow();
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (!Files.exists(path)) {
            return;
        }
        try (var walk = Files.walk(path)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
