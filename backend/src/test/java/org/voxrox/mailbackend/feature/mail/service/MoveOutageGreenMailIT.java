package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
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
import org.voxrox.mailbackend.feature.mail.entity.PendingServerMoveEntity;
import org.voxrox.mailbackend.feature.mail.event.MailSyncCompletedEvent;
import org.voxrox.mailbackend.feature.mail.repository.ExpectedArrivalRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * A move or delete the user makes while the server cannot take it (#1063). The
 * local row is deleted first and the server write is dispatched after it
 * ({@link MailFacade#moveToTrash}), so an outage meets only the server half.
 * Before the fix the write was logged and dropped. The message stayed in its
 * folder on the server, and the next pass either downloaded it back, undoing
 * the user's action without a word, or, for the newest message of the folder,
 * never did, leaving it gone here and still on the server.
 * <p>
 * Run against the code before the fix, the scenarios that need no new API
 * failed that way: the outage deletes of the newest message, of one inside the
 * window and of one in the trash, and the refused move.
 * <p>
 * GreenMail advertises MOVE and UIDPLUS and no CONDSTORE, so every pass takes
 * the full flag compare and looks for holes in the window on every cycle, the
 * path Exchange Online and seznam.cz take as well. The backend reaches it
 * through {@link TcpFaultProxy}, so the outage is a real socket failure in the
 * real service graph.
 * <p>
 * The user mail executor is replaced by one that runs a task on the caller's
 * thread, so the server write has finished, one way or the other, when the
 * facade returns. Each test has an account of its own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // The only sync runs are the explicit ones below.
        "mail.client.sync.initial-delay=PT1H", "mail.client.imap.read-timeout=3s",
        "mail.client.imap.connection-timeout=3s", "mail.client.retry.initial-delay=100ms",
        "mail.client.retry.max-delay=300ms",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=MoveOutageGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class MoveOutageGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "MoveOutageGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String PASSWORD = "move-outage-it-password";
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
    @Autowired
    private MessageService messageService;
    @Autowired
    private PendingServerMoveRepository pendingMoves;
    @Autowired
    private ExpectedArrivalRepository expectedArrivals;
    @Autowired
    private CompletedCycles completedCycles;

    /** The completion events, recorded on the publishing thread. */
    static final class CompletedCycles {
        private final List<MailSyncCompletedEvent> events = new CopyOnWriteArrayList<>();

        @EventListener
        void record(MailSyncCompletedEvent event) {
            events.add(event);
        }

        MailSyncCompletedEvent lastOfInbox(AccountEntity account) {
            return events.stream().filter(e -> e.accountId().equals(account.getId()) && e.folderName().equals(INBOX))
                    .reduce((_, later) -> later).orElseThrow();
        }
    }

    @TestConfiguration
    static class RecordCompletedCycles {
        @Bean
        CompletedCycles completedCycles() {
            return new CompletedCycles();
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        if (proxy == null) {
            proxy = new TcpFaultProxy("127.0.0.1", greenMail.getImaps().getPort());
        }
        proxy.restore();
    }

    @Test
    @DisplayName("The newest message deleted during an outage is in the trash on the server after the next pass")
    void deleteOfTheNewestDuringOutageReachesTheServer() throws Exception {
        AccountEntity account = accountWithMessages("newest", "older", "newest");

        // The provider stops opening sessions: the pooled one is gone, new ones fail.
        proxy.dropConnections();
        proxy.refuse();
        mailFacade.moveToTrash(row(account, INBOX, "newest").getStableId());
        assertThat(subjectsHere(account, INBOX)).as("local inbox right after the delete").containsExactly("older");
        assertThat(waitingMoves(account)).as("moves waiting after the failed write").hasSize(1);

        proxy.restore();
        assertThat(pass(account)).as("error after the pass that followed the outage").isNull();

        List<String> inboxOnServer = subjectsOnServer("newest", INBOX);
        List<String> trashOnServer = subjectsOnServer("newest", TRASH);
        List<String> inboxHere = subjectsHere(account, INBOX);
        List<String> trashHere = subjectsHere(account, TRASH);
        List<PendingServerMoveEntity> waiting = waitingMoves(account);
        assertSoftly(softly -> {
            softly.assertThat(inboxOnServer).as("inbox on the server after the next pass").containsExactly("older");
            softly.assertThat(trashOnServer).as("trash on the server after the next pass").containsExactly("newest");
            softly.assertThat(inboxHere).as("local inbox after the next pass").containsExactly("older");
            softly.assertThat(trashHere).as("local trash after the next pass").containsExactly("newest");
            softly.assertThat(waiting).as("moves waiting after the next pass").isEmpty();
        });
    }

    /*
     * Three messages by two are two pages, and the delete leaves one. The server
     * still holds all three, and the listing counted them.
     */
    @Test
    @DisplayName("A message whose delete waits for the server is not counted in the listing")
    void listingLeavesOutTheMessageWhoseDeleteWaits() throws Exception {
        AccountEntity account = accountWithMessages("counted", "first", "middle", "last");
        assertThat(pagesOfTwo(account)).as("pages before the delete").isEqualTo(2);

        proxy.dropConnections();
        proxy.refuse();
        mailFacade.moveToTrash(row(account, INBOX, "last").getStableId());

        assertThat(waitingMoves(account)).as("moves waiting after the failed write").hasSize(1);
        assertThat(pagesOfTwo(account)).as("pages while the delete waits").isEqualTo(1);
    }

    @Test
    @DisplayName("A message the server has moved is not counted from the count of the pass before")
    void listingLeavesOutTheMessageTheServerMoved() throws Exception {
        AccountEntity account = accountWithMessages("recount", "first", "middle", "last");
        assertThat(pagesOfTwo(account)).as("pages before the delete").isEqualTo(2);

        mailFacade.moveToTrash(row(account, INBOX, "last").getStableId());

        assertThat(waitingMoves(account)).as("moves waiting after the write").isEmpty();
        assertThat(pagesOfTwo(account)).as("pages after the delete").isEqualTo(1);
    }

    private int pagesOfTwo(AccountEntity account) {
        return mailFacade.getEmails(account.getId(), INBOX, 0, 2).getTotalPages();
    }

    @Test
    @DisplayName("A message deleted during an outage from inside the window is not downloaded back by the next pass")
    void deleteInsideTheWindowDuringOutageIsNotUndone() throws Exception {
        AccountEntity account = accountWithMessages("inside", "first", "middle", "last");

        proxy.dropConnections();
        proxy.refuse();
        mailFacade.moveToTrash(row(account, INBOX, "middle").getStableId());

        proxy.restore();
        assertThat(pass(account)).as("error after the pass that followed the outage").isNull();

        List<String> inboxOnServer = subjectsOnServer("inside", INBOX);
        List<String> trashOnServer = subjectsOnServer("inside", TRASH);
        List<String> inboxHere = subjectsHere(account, INBOX);
        assertSoftly(softly -> {
            softly.assertThat(inboxHere).as("local inbox after the next pass").containsExactlyInAnyOrder("first",
                    "last");
            softly.assertThat(inboxOnServer).as("inbox on the server after the next pass")
                    .containsExactlyInAnyOrder("first", "last");
            softly.assertThat(trashOnServer).as("trash on the server after the next pass").containsExactly("middle");
        });
    }

    /*
     * Both halves wait at once: the read's own write fails, and the move deletes
     * the row and the read's mark with it. The move's record carries the read
     * instead, so the next pass stores it before it moves the message.
     */
    @Test
    @DisplayName("A message read and then deleted during an outage arrives read in the trash after the next pass")
    void readThenDeletedDuringOutageArrivesRead() throws Exception {
        AccountEntity account = accountWithMessages("readmove", "older", "read");

        proxy.dropConnections();
        proxy.refuse();
        String stableId = row(account, INBOX, "read").getStableId();
        mailFacade.updateMessageFlag(stableId, MessageFlag.SEEN, true);
        mailFacade.moveToTrash(stableId);
        assertThat(waitingMoves(account)).as("the move waiting after the failed writes").singleElement()
                .satisfies(move -> assertThat(move.waitingFlag(MessageFlag.SEEN)).as("the read on it").isTrue());

        proxy.restore();
        assertThat(pass(account)).as("error after the pass that followed the outage").isNull();

        boolean seenInTrashOnServer = seenOnServer("readmove", TRASH, "read");
        boolean seenInTrashHere = row(account, TRASH, "read").isSeen();
        List<PendingServerMoveEntity> waiting = waitingMoves(account);
        assertSoftly(softly -> {
            softly.assertThat(seenInTrashOnServer).as("seen in the trash on the server after the next pass").isTrue();
            softly.assertThat(seenInTrashHere).as("seen in the local trash after the next pass").isTrue();
            softly.assertThat(waiting).as("moves waiting after the next pass").isEmpty();
        });
    }

    @Test
    @DisplayName("A message deleted in the trash during an outage is gone from the server after the next pass")
    void purgeDuringOutageReachesTheServer() throws Exception {
        AccountEntity account = accountWithMessages("purge", "doomed");
        mailFacade.moveToTrash(row(account, INBOX, "doomed").getStableId());
        assertThat(pass(account)).as("error after the pass that mirrored the trash").isNull();

        proxy.dropConnections();
        proxy.refuse();
        mailFacade.moveToTrash(row(account, TRASH, "doomed").getStableId());

        proxy.restore();
        assertThat(pass(account)).as("error after the pass that followed the outage").isNull();

        List<String> trashOnServer = subjectsOnServer("purge", TRASH);
        List<String> trashHere = subjectsHere(account, TRASH);
        List<PendingServerMoveEntity> waiting = waitingMoves(account);
        assertSoftly(softly -> {
            softly.assertThat(trashOnServer).as("trash on the server after the next pass").isEmpty();
            softly.assertThat(trashHere).as("local trash after the next pass").isEmpty();
            softly.assertThat(waiting).as("moves waiting after the next pass").isEmpty();
        });
    }

    @Test
    @DisplayName("A move the server refuses brings the message back to its folder here")
    void refusedMoveComesBack() throws Exception {
        AccountEntity account = accountWithMessages("refused", "older", "kept");

        proxy.dropConnections();
        proxy.refuse();
        mailFacade.moveToTrash(row(account, INBOX, "kept").getStableId());
        proxy.restore();
        // Another client deletes the trash meanwhile: the move cannot happen.
        deleteFolderOnServer("refused", TRASH);

        assertThat(pass(account)).as("error after the pass that followed the outage").isNull();

        List<String> inboxOnServer = subjectsOnServer("refused", INBOX);
        List<String> inboxHere = subjectsHere(account, INBOX);
        List<PendingServerMoveEntity> left = pendingMoves.findAll().stream()
                .filter(move -> move.getAccountId().equals(account.getId())).toList();
        assertSoftly(softly -> {
            softly.assertThat(inboxOnServer).as("inbox on the server after the next pass")
                    .containsExactlyInAnyOrder("older", "kept");
            softly.assertThat(inboxHere).as("local inbox after the next pass").containsExactlyInAnyOrder("older",
                    "kept");
            // Kept past the return: an emptying of the folder has to know of it (B1-31).
            softly.assertThat(left).as("records left after the next pass").hasSize(1)
                    .allMatch(PendingServerMoveEntity::isRefused);
        });
    }

    @Test
    @DisplayName("A move whose write never ran, as when the app stops first, is carried out by the next pass")
    void moveWhoseWriteNeverRanReachesTheServer() throws Exception {
        AccountEntity account = accountWithMessages("stopped", "older", "moved");

        // What moveToTrash commits before it dispatches the write that never runs.
        messageService.deleteByUser(row(account, INBOX, "moved").getStableId(), TRASH);

        assertThat(pass(account)).as("error after the next pass").isNull();

        List<String> inboxOnServer = subjectsOnServer("stopped", INBOX);
        List<String> trashOnServer = subjectsOnServer("stopped", TRASH);
        List<PendingServerMoveEntity> waiting = waitingMoves(account);
        assertSoftly(softly -> {
            softly.assertThat(inboxOnServer).as("inbox on the server after the next pass").containsExactly("older");
            softly.assertThat(trashOnServer).as("trash on the server after the next pass").containsExactly("moved");
            softly.assertThat(waiting).as("moves waiting after the next pass").isEmpty();
        });
    }

    @Test
    @DisplayName("A move that landed although its answer was lost is not made twice")
    void moveWhoseAnswerWasLostIsNotMadeTwice() throws Exception {
        AccountEntity account = accountWithMessages("lost", "older", "moved");

        // The record of the move, then the move itself on the server, with nothing
        // here learning of it: the shape a MOVE whose answer was lost leaves.
        messageService.deleteByUser(row(account, INBOX, "moved").getStableId(), TRASH);
        moveOnServer("lost", INBOX, "moved", TRASH);

        assertThat(pass(account)).as("error after the next pass").isNull();

        List<String> inboxOnServer = subjectsOnServer("lost", INBOX);
        List<String> trashOnServer = subjectsOnServer("lost", TRASH);
        List<String> inboxHere = subjectsHere(account, INBOX);
        List<PendingServerMoveEntity> waiting = waitingMoves(account);
        assertSoftly(softly -> {
            softly.assertThat(inboxOnServer).as("inbox on the server after the next pass").containsExactly("older");
            softly.assertThat(trashOnServer).as("trash on the server after the next pass").containsExactly("moved");
            softly.assertThat(inboxHere).as("local inbox after the next pass").containsExactly("older");
            softly.assertThat(waiting).as("moves waiting after the next pass").isEmpty();
        });
    }

    @Test
    @DisplayName("A move the server takes at once is made there and leaves nothing waiting")
    void moveTheServerTakesLeavesNothingWaiting() throws Exception {
        AccountEntity account = accountWithMessages("online", "older", "moved");

        mailFacade.moveToTrash(row(account, INBOX, "moved").getStableId());

        assertThat(subjectsOnServer("online", TRASH)).as("trash on the server right after the delete")
                .containsExactly("moved");
        assertThat(waitingMoves(account)).as("moves waiting after the write").isEmpty();
        assertThat(pass(account)).as("error after the next pass").isNull();
        assertThat(subjectsHere(account, INBOX)).as("local inbox after the next pass").containsExactly("older");
    }

    /*
     * A message moved into the inbox gets a new UID there and is downloaded like
     * any new one, and the app announced it to the user who had just put it back
     * (heard with NVDA on 2026-12-25). The mail that comes at the same moment is
     * what shows that only the moved messages are left out.
     */
    @Test
    @DisplayName("Messages the user moves back to the inbox have not arrived; one that came meanwhile has")
    void messagesMovedBackHaveNotArrived() throws Exception {
        AccountEntity account = accountWithMessages("back", "older", "first", "second");
        moveToTrashAndMirror(account, "first", "second");

        mailFacade.moveToFolder(row(account, TRASH, "first").getStableId(), INBOX);
        mailFacade.moveToFolder(row(account, TRASH, "second").getStableId(), INBOX);
        deliver("back", "from someone else");
        assertThat(pass(account)).as("error after the next pass").isNull();

        assertThat(subjectsHere(account, INBOX)).containsExactlyInAnyOrder("older", "first", "second",
                "from someone else");
        assertInboxCycle(account, 3, 1);
        assertThat(expectedArrivals.findOfFolder(account.getId(), INBOX)).as("notes left").isEmpty();
    }

    @Test
    @DisplayName("A message another client moves to the inbox has arrived, read or not")
    void aMessageMovedByAnotherClientHasArrived() throws Exception {
        AccountEntity account = accountWithMessages("elsewhere", "older", "moved");
        mailFacade.updateMessageFlag(row(account, INBOX, "moved").getStableId(), MessageFlag.SEEN, true);
        moveToTrashAndMirror(account, "moved");

        moveOnServer("elsewhere", TRASH, "moved", INBOX);
        assertThat(pass(account)).as("error after the next pass").isNull();

        assertThat(row(account, INBOX, "moved").isSeen()).as("read").isTrue();
        assertInboxCycle(account, 1, 1);
    }

    @Test
    @DisplayName("A message moved back during an outage has not arrived once the next pass carries the move out")
    void aMessageMovedBackDuringOutageHasNotArrived() throws Exception {
        AccountEntity account = accountWithMessages("backoutage", "older", "moved");
        moveToTrashAndMirror(account, "moved");
        String stableId = row(account, TRASH, "moved").getStableId();
        // The folder list is cached now, so the move below needs no server.
        mailFacade.getFolders(account.getId());

        proxy.dropConnections();
        proxy.refuse();
        mailFacade.moveToFolder(stableId, INBOX);
        assertThat(waitingMoves(account)).as("moves waiting after the failed write").hasSize(1);
        proxy.restore();
        assertThat(pass(account)).as("error after the pass that followed the outage").isNull();

        assertInboxCycle(account, 1, 0);
        assertThat(expectedArrivals.findOfFolder(account.getId(), INBOX)).as("notes left").isEmpty();
    }

    /*
     * The inbox alone is synced, as when the IDLE watch asks for it, so nothing has
     * yet found out that the move whose answer was lost was made.
     */
    @Test
    @DisplayName("A message moved back has not arrived although the answer to its move was lost")
    void aMessageMovedBackWhoseAnswerWasLostHasNotArrived() throws Exception {
        AccountEntity account = accountWithMessages("backlost", "older", "moved");
        moveToTrashAndMirror(account, "moved");

        messageService.deleteByUser(row(account, TRASH, "moved").getStableId(), INBOX);
        moveOnServer("backlost", TRASH, "moved", INBOX);
        assertThat(mailSyncService.performFullSyncCycle(account, INBOX)).isTrue();

        assertThat(waitingMoves(account)).as("the move still waits").hasSize(1);
        assertInboxCycle(account, 1, 0);
        assertThat(expectedArrivals.findOfFolder(account.getId(), INBOX)).as("notes left").isEmpty();
    }

    private void moveToTrashAndMirror(AccountEntity account, String... subjects) {
        for (String subject : subjects) {
            mailFacade.moveToTrash(row(account, INBOX, subject).getStableId());
        }
        assertThat(pass(account)).as("error after the pass that mirrors the trash").isNull();
        assertThat(subjectsHere(account, TRASH)).as("local trash").containsExactlyInAnyOrder(subjects);
    }

    private void assertInboxCycle(AccountEntity account, int downloaded, int arrived) {
        MailSyncCompletedEvent cycle = completedCycles.lastOfInbox(account);
        assertThat(cycle.newMessagesCount()).as("downloaded").isEqualTo(downloaded);
        assertThat(cycle.arrivedMessagesCount()).as("arrived").isEqualTo(arrived);
    }

    private static void deliver(String login, String subject) {
        String email = login + "@greenmail.local";
        greenMail.getUserManager().getUserByEmail(email).deliver(GreenMailUtil.createTextEmail(email,
                "sender@example.com", subject, "body of " + subject, greenMail.getImaps().getServerSetup()));
    }

    /**
     * An account of its own for the test, reaching GreenMail through the proxy,
     * with a trash folder and the given messages in the inbox, in that order (so
     * the last is the newest), all mirrored by a first pass.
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
                new AccountCreateRequest("Move IT " + name, null, email, null, server, server, name, PASSWORD));
        AccountEntity account = accountRepository.findByEmail(email).orElseThrow();

        assertThat(pass(account)).as("error after the first pass").isNull();
        assertThat(subjectsHere(account, INBOX)).as("local inbox after the first pass")
                .containsExactlyInAnyOrder(subjects);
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

    private List<PendingServerMoveEntity> waitingMoves(AccountEntity account) {
        return pendingMoves.findAll().stream()
                .filter(move -> move.getAccountId().equals(account.getId()) && !move.isRefused()).toList();
    }

    private MessageEntity row(AccountEntity account, String folder, String subject) {
        return rows(account, folder).stream().filter(row -> subject.equals(row.getSubject())).findFirst()
                .orElseThrow(() -> new AssertionError("no local row '" + subject + "' in " + folder));
    }

    private List<String> subjectsHere(AccountEntity account, String folder) {
        return rows(account, folder).stream().map(MessageEntity::getSubject).toList();
    }

    private List<MessageEntity> rows(AccountEntity account, String folder) {
        return messageRepository.findByAccountIdAndFolderName(account.getId(), folder, PageRequest.of(0, 50))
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

    /** Whether a second client sees the message with this subject as read. */
    private static boolean seenOnServer(String login, String folderName, String subject) throws Exception {
        Store store = secondClient(login);
        try {
            Folder folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            try {
                for (Message message : folder.getMessages()) {
                    if (subject.equals(message.getSubject())) {
                        return message.isSet(Flags.Flag.SEEN);
                    }
                }
                throw new AssertionError("no message '" + subject + "' in " + folderName + " on the server");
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

    private static void deleteFolderOnServer(String login, String folderName) throws Exception {
        Store store = secondClient(login);
        try {
            assertThat(store.getFolder(folderName).delete(true)).as("%s deleted on the server", folderName).isTrue();
        } finally {
            store.close();
        }
    }

    /** Another client moves the message, by IMAP MOVE, as this one would have. */
    private static void moveOnServer(String login, String sourceFolder, String subject, String targetFolder)
            throws Exception {
        Store store = secondClient(login);
        try {
            IMAPFolder source = (IMAPFolder) store.getFolder(sourceFolder);
            source.open(Folder.READ_WRITE);
            try {
                for (Message message : source.getMessages()) {
                    if (subject.equals(message.getSubject())) {
                        source.moveMessages(new Message[]{message}, store.getFolder(targetFolder));
                    }
                }
            } finally {
                source.close(false);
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
