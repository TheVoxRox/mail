package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * Two connections writing at once, on the production context: its database
 * settings (WAL, four connections, {@code busy_timeout}) and its transaction
 * manager. The {@code it} profile has one connection and no WAL, where a second
 * writer waits for the pool and no lock conflict can arise.
 * <p>
 * A transaction that reads and then writes used to begin as a reader. When
 * another connection committed between the two, SQLite refused the write at
 * once with {@code SQLITE_BUSY_SNAPSHOT}, without waiting out
 * {@code busy_timeout}; so it did when that connection still held the lock. One
 * account's sync finishing a move was enough to fail another account's
 * download, seen once in a full build. A transaction that may write now takes
 * the write lock as it begins ({@code WriteLockFirstTransactionManager}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // The only sync runs are the explicit ones below.
        "mail.client.sync.initial-delay=PT1H",
        // A context of its own, so the data dir below is the one in use.
        "mail.test-context=ConcurrentWriteGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class ConcurrentWriteGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "ConcurrentWriteGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String PASSWORD = "concurrent-write-it-password";
    private static final String INBOX = "INBOX";
    /** spring.datasource.hikari.maximum-pool-size */
    private static final int POOL_SIZE = 4;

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
    /** Real, spied for whether a call has reached it. */
    @MockitoSpyBean
    private MessageRepository messageRepository;
    @Autowired
    private MailboxMaintenanceService maintenanceService;
    @Autowired
    private MailSyncService mailSyncService;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private DataSource dataSource;

    /**
     * Real, spied for a moment between the reads of a batch and its first write.
     */
    @MockitoSpyBean
    private PendingServerMoveRepository pendingMoves;

    private AccountEntity account;
    private GreenMailUser user;

    @BeforeEach
    void setUpAccount() {
        String email = "busy@greenmail.local";
        user = greenMail.setUser(email, "busy", PASSWORD);
        account = accountRepository.findByEmail(email).orElseGet(() -> {
            MailServerSettings server = new MailServerSettings("127.0.0.1", greenMail.getImaps().getPort(), true);
            accountService.createAccount(
                    new AccountCreateRequest("Busy IT", null, email, null, server, server, "busy", PASSWORD));
            return accountRepository.findByEmail(email).orElseThrow();
        });
    }

    @Test
    @DisplayName("A downloaded batch is stored although another connection writes between its reads and its writes")
    void aBatchIsStoredBesideAnotherWriter() {
        user.deliver(GreenMailUtil.createTextEmail(account.getEmail(), "sender@example.com", "Hello", "body",
                greenMail.getImaps().getServerSetup()));
        // The spy wraps the repository's proxy, whose method callRealMethod() cannot
        // reach; its default answer calls the proxy.
        Answer<?> repository = mockingDetails(pendingMoves).getMockCreationSettings().getDefaultAnswer();
        AtomicInteger meetings = new AtomicInteger();
        AtomicReference<CompletableFuture<Void>> otherWrite = new AtomicReference<>();
        doAnswer(invocation -> {
            Object waiting = repository.answer(invocation);
            meetings.incrementAndGet();
            CompletableFuture<Void> write = CompletableFuture.runAsync(() -> writeElsewhere("beside the batch"));
            otherWrite.set(write);
            givenTimeToCommit(write);
            return waiting;
        }).when(pendingMoves).findWaitingUids(anyLong(), anyString(), anyLong(), any());

        boolean succeeded = mailSyncService.performFullSyncCycle(account, INBOX);

        assertThat(meetings).as("batches the other connection wrote beside").hasValue(1);
        assertThat(succeeded).as("the cycle ended without an error").isTrue();
        assertThat(accountRepository.findLastErrorCode(account.getId())).as("the error the user is told of").isEmpty();
        assertThat(messageRepository.countByAccountIdAndFolderName(account.getId(), INBOX)).isEqualTo(1);
        assertThat(otherWrite.get()).as("the other connection's write").succeedsWithin(10, TimeUnit.SECONDS);
        assertThat(displayName()).isEqualTo("beside the batch");
    }

    @Test
    @DisplayName("A transaction that may write waits for the writer before it reads, so it reads what that one wrote")
    void aWritingTransactionWaitsBeforeItReads() throws Exception {
        CompletableFuture<String> seen;
        try (Connection holder = holdingTheWriteLock("written first")) {
            seen = CompletableFuture.supplyAsync(() -> transactionTemplate.execute(_ -> displayName()));
            assertThatThrownBy(() -> seen.get(300, TimeUnit.MILLISECONDS)).as("waits while the lock is held")
                    .isInstanceOf(TimeoutException.class);
            holder.commit();
        }

        assertThat(seen).succeedsWithin(10, TimeUnit.SECONDS).isEqualTo("written first");
    }

    @Test
    @DisplayName("A read-only transaction does not wait for the writer")
    void aReadOnlyTransactionDoesNotWait() throws Exception {
        TransactionTemplate readOnly = new TransactionTemplate(transactionTemplate.getTransactionManager());
        readOnly.setReadOnly(true);
        writeElsewhere("committed");
        try (Connection holder = holdingTheWriteLock("not committed")) {
            assertThat(CompletableFuture.supplyAsync(() -> readOnly.execute(_ -> displayName())))
                    .succeedsWithin(2, TimeUnit.SECONDS).isEqualTo("committed");
            holder.rollback();
        }
    }

    @Test
    @DisplayName("The clean-up of a folder within its limit does not wait for the writer")
    void aCleanUpWithNothingToDeleteDoesNotWait() throws Exception {
        try (Connection holder = holdingTheWriteLock("held")) {
            maintenanceService.enforceLocalWindowLimitAsync(account.getId(), "Never synced");
            verify(messageRepository, timeout(2_000)).countByAccountIdAndFolderName(account.getId(), "Never synced");
            holder.rollback();
        }
    }

    /*
     * The type is what dbWriteRetryTemplate retries on and what callers catch, so a
     * lock lost at the beginning has to look like one lost at a statement. The
     * second half is the connection: it goes back to the pool fit for use.
     */
    @Test
    @DisplayName("A lock held past busy_timeout fails as a lost lock and leaves the pool usable")
    void aLockHeldTooLongIsReportedAsOne() throws Exception {
        writeElsewhere("before");
        try (Connection holder = holdingTheWriteLock("held")) {
            assertThatThrownBy(() -> transactionTemplate.execute(_ -> displayName()))
                    .isInstanceOf(CannotAcquireLockException.class);
            holder.rollback();
        }

        // Every connection of the pool at once, so the one that failed is among them.
        List<Connection> pool = new ArrayList<>();
        try {
            for (int i = 0; i < POOL_SIZE; i++) {
                Connection connection = dataSource.getConnection();
                pool.add(connection);
                connection.setAutoCommit(false);
                update(connection, "after the timeout " + i);
                connection.rollback();
            }
        } finally {
            for (Connection connection : pool) {
                connection.close();
            }
        }
        assertThat(displayName()).as("every connection rolled back what it wrote").isEqualTo("before");
    }

    private String displayName() {
        return accountRepository.findById(account.getId()).orElseThrow().getDisplayName();
    }

    private Connection holdingTheWriteLock(String displayName) throws SQLException {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        update(connection, displayName);
        return connection;
    }

    private void writeElsewhere(String displayName) {
        try (Connection connection = dataSource.getConnection()) {
            update(connection, displayName);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private void update(Connection connection, String displayName) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(
                    "UPDATE accounts SET display_name = '" + displayName + "' WHERE id = " + account.getId());
        }
    }

    /**
     * Waits for the other write to commit, or for as long as shows that it cannot:
     * it waits for the batch once the batch holds the write lock.
     */
    private static void givenTimeToCommit(CompletableFuture<Void> write) throws Exception {
        try {
            write.get(500, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // The batch holds the lock; the write lands after it.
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
