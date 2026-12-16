package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.util.AopTestUtils;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.event.MailSyncCompletedEvent;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * The Inbox watch over IMAP IDLE (#971) against a real IMAP server, through
 * {@link TcpFaultProxy} so the faults are real socket failures: mail reaches
 * the app without a scheduled pass, over an IDLE that outlives the read
 * timeout, and a connection that drops or goes quiet under the watch is
 * replaced, with what arrived meanwhile fetched.
 * <p>
 * The scheduled pass never runs here, so every cycle is one the watch asked
 * for. The intervals are shortened so a fault costs seconds; what is asserted
 * does not depend on them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "mail.client.sync.initial-delay=PT1H", "mail.client.imap.read-timeout=1s",
        "mail.client.imap.connection-timeout=2s", "mail.client.retry.initial-delay=100ms",
        "mail.client.retry.max-delay=300ms", "mail.client.imap.idle.reissue-interval=4s",
        "mail.client.imap.idle.check-interval=200ms", "mail.client.imap.idle.debounce=200ms",
        "mail.client.imap.idle.reconnect-delay=300ms", "mail.client.imap.idle.reconnect-max-delay=1s",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=InboxIdleGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
@Import(InboxIdleGreenMailIT.Recorder.class)
class InboxIdleGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "InboxIdleGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String EMAIL = "idle-it@greenmail.local";
    private static final String LOGIN = "idle-it-user";
    private static final String PASSWORD = "idle-it-password";
    private static final String INBOX = "INBOX";

    /** Well above what a watched arrival takes with the intervals above. */
    private static final Duration ARRIVAL_LIMIT = Duration.ofSeconds(15);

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
     * The folder cycles the app completes, as the client's refresh hears of them.
     */
    @TestConfiguration
    static class Recorder {

        final List<MailSyncCompletedEvent> cycles = new CopyOnWriteArrayList<>();

        @EventListener
        void record(MailSyncCompletedEvent event) {
            if (INBOX.equals(event.folderName())) {
                cycles.add(event);
            }
        }
    }

    @Autowired
    private AccountService accountService;
    @Autowired
    private AccountRepository accountRepository;
    @Autowired
    private MailSyncService mailSyncService;
    @Autowired
    private InboxIdleService inboxIdleService;
    @Autowired
    private Recorder recorder;

    private GreenMailUser user;
    private AccountEntity account;

    @BeforeEach
    void setUp() throws Exception {
        if (proxy == null) {
            proxy = new TcpFaultProxy("127.0.0.1", greenMail.getImaps().getPort());
        }
        proxy.restore();
        user = greenMail.setUser(EMAIL, LOGIN, PASSWORD);
        account = accountRepository.findByEmail(EMAIL).orElseGet(() -> {
            /*
             * The Inbox has never held a message when the account's first pass below syncs
             * it, so whichever test delivers first delivers into a mirror that is empty:
             * that mail has arrived as much as any later one.
             */
            MailServerSettings server = new MailServerSettings("127.0.0.1", proxy.port(), true);
            accountService.createAccount(
                    new AccountCreateRequest("IDLE IT", null, EMAIL, null, server, server, LOGIN, PASSWORD));
            return accountRepository.findByEmail(EMAIL).orElseThrow();
        });
        /*
         * The mirror exists before the watch begins, empty or not, so what comes later
         * is mail that arrived, not the first sync's window. Through the scheduled
         * pass, on the service itself rather than its @Async proxy: that pass is what
         * records the Inbox as the folder that delivers new mail, and only mail
         * delivered there is announced.
         */
        MailSyncService direct = AopTestUtils.getUltimateTargetObject(mailSyncService);
        direct.syncAllFolders(accountRepository.findById(account.getId()).orElseThrow(), SyncTrigger.SCHEDULED);
    }

    @AfterEach
    void stopWatching() {
        proxy.restore();
        inboxIdleService.stop(account.getId());
        await(() -> !inboxIdleService.isWatching(account.getId()), Duration.ofSeconds(10), "the watch to end");
        // The crash guard's marker goes with the watch (V5), unless the account went.
        await(() -> accountRepository.findById(account.getId()).map(a -> a.getIdleStartedAt() == null).orElse(true),
                Duration.ofSeconds(10), "the watch's marker to be cleared");
    }

    @Test
    @DisplayName("Mail that reaches the Inbox is downloaded and announced without a pass, over an IDLE that outlives the read timeout")
    void mailArrivesOverIdle() throws Exception {
        startWatching();
        assertThat(accountRepository.findById(account.getId()).orElseThrow().getIdleStartedAt())
                .as("the crash guard's marker while the watch runs").isNotNull();
        int connections = proxy.acceptedConnections();
        // Two and a half read timeouts, inside one IDLE: Angus reads on past them.
        Thread.sleep(2_500);
        assertThat(proxy.acceptedConnections()).as("connections opened while the IDLE ran").isEqualTo(connections);
        int mark = recorder.cycles.size();

        deliver("Over IDLE");

        awaitArrival(mark, "Over IDLE");
    }

    @Test
    @DisplayName("A connection dropped under the watch is replaced, and the mail that came meanwhile is fetched")
    void droppedConnectionIsReplaced() {
        startWatching();
        int mark = recorder.cycles.size();

        proxy.dropConnections();
        deliver("While dropped");

        awaitArrival(mark, "While dropped");
    }

    @Test
    @DisplayName("A connection that went quiet is given up once its IDLE is sent again, and replaced when the network is back")
    void quietConnectionIsGivenUp() {
        startWatching();
        int connections = proxy.acceptedConnections();
        int mark = recorder.cycles.size();

        proxy.silence();
        deliver("While quiet");
        // The re-issue interval and one read timeout, with room for the check's own
        // interval: the watch then tries a connection of its own again.
        await(() -> proxy.acceptedConnections() > connections, Duration.ofSeconds(10),
                "a new connection after the quiet one was given up");
        proxy.restore();

        awaitArrival(mark, "While quiet");
    }

    @Test
    @DisplayName("Deleting the account ends its watch without waiting for a pass")
    void deletingTheAccountEndsTheWatch() {
        startWatching();

        accountService.deleteAccount(account.getId());

        await(() -> !inboxIdleService.isWatching(account.getId()), Duration.ofSeconds(10), "the watch to end");
    }

    /**
     * Starts the watch and waits for the cycle it asks for once it has the Inbox
     * open, so the IDLE is running when this returns.
     */
    private void startWatching() {
        int mark = recorder.cycles.size();
        inboxIdleService.watch(List.of(account));
        await(() -> recorder.cycles.size() > mark, ARRIVAL_LIMIT, "the cycle the watch asks for when it opens");
        try {
            // The IDLE starts right after the request; the cycle takes longer.
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void awaitArrival(int mark, String subject) {
        await(() -> recorder.cycles.subList(mark, recorder.cycles.size()).stream()
                .anyMatch(cycle -> cycle.arrivedMessagesCount() == 1), ARRIVAL_LIMIT,
                "a cycle that announces \"" + subject + "\" as arrived");
    }

    private void deliver(String subject) {
        user.deliver(GreenMailUtil.createTextEmail(EMAIL, "sender@example.com", subject, "body of " + subject,
                greenMail.getImaps().getServerSetup()));
    }

    private static void await(BooleanSupplier condition, Duration limit, String what) {
        long deadline = System.nanoTime() + limit.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out after " + limit + " waiting for " + what);
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted waiting for " + what, e);
            }
        }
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
