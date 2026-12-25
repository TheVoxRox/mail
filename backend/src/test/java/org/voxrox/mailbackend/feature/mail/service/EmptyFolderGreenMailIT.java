package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.util.AopTestUtils;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.exception.ValidationException;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderEmptyPreviewResponse;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * Emptying the trash and the junk folder against a real IMAP server (#1078):
 * the folder as the preview counted it goes, on the server and locally, and
 * mail that arrived after the preview stays.
 *
 * <p>
 * GreenMail advertises UIDPLUS, so the expunge here is {@code UID EXPUNGE} over
 * the messages the emptying marked. Its roles come by name ("Trash", "Junk"),
 * which the account's pass records before anything is emptied, as the app's own
 * first sync does.
 *
 * <p>
 * The other client is a second Jakarta Mail session of the test's own, as in
 * {@code ForeignDeletedFlagGreenMailIT}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // Keep the background scheduler out of the test; the actions are explicit.
        "mail.client.sync.initial-delay=PT1H",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=EmptyFolderGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class EmptyFolderGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "EmptyFolderGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String EMAIL = "empty-folder-it@greenmail.local";
    private static final String LOGIN = "empty-folder-user";
    private static final String PASSWORD = "empty-folder-password";
    private static final String INBOX = "INBOX";
    private static final String TRASH = "Trash";
    private static final String JUNK = "Junk";
    /** Where a message is moved from the trash, until another client deletes it. */
    private static final String TARGET = "Target";

    /** Arrives after the preview, so the emptying leaves it. */
    private static final String ARRIVED_SINCE = "Arrived after the preview";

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
    private MailFacade mailFacade;
    @Autowired
    private MailSyncService mailSyncService;
    @Autowired
    private ImapConnectionManager connectionManager;
    @Autowired
    private MessageRepository messageRepository;
    @Autowired
    private MessageService messageService;
    @Autowired
    private ImapActionService imapActionService;
    @Autowired
    private PendingServerMoveRepository pendingMoves;
    @Autowired
    private FolderListCache folderListCache;

    private AccountEntity account;

    @BeforeEach
    void setUp() throws Exception {
        greenMail.setUser(EMAIL, LOGIN, PASSWORD);
        greenMail.purgeEmailFromAllMailboxes();
        account = accountRepository.findByEmail(EMAIL).orElseGet(() -> {
            MailServerSettings server = new MailServerSettings("127.0.0.1", greenMail.getImaps().getPort(), true);
            accountService.createAccount(
                    new AccountCreateRequest("Empty folder IT", null, EMAIL, null, server, server, LOGIN, PASSWORD));
            return accountRepository.findByEmail(EMAIL).orElseThrow();
        });
        withStore(store -> {
            for (String name : List.of(TRASH, JUNK, TARGET)) {
                Folder folder = store.getFolder(name);
                if (!folder.exists()) {
                    folder.create(Folder.HOLDS_MESSAGES);
                }
            }
            return null;
        });
    }

    @Test
    @DisplayName("Emptying the trash removes what the preview counted, on the server and locally, and keeps later mail")
    void emptiesTheTrash() throws Exception {
        assertEmptiesKeepingLaterMail(TRASH);
    }

    @Test
    @DisplayName("Emptying the junk folder deletes for good, without moving anything to the trash")
    void emptiesTheJunkFolder() throws Exception {
        assertEmptiesKeepingLaterMail(JUNK);

        assertThat(subjectsIn(TRASH)).as("nothing went to the trash").isEmpty();
    }

    /*
     * Emptying is the one action that removes what another client only marked
     * \Deleted (#1067 keeps every other action from it): the user asked for the
     * folder to be empty.
     */
    @Test
    @DisplayName("Emptying the trash also removes a message another client only marked deleted")
    void removesAMessageMarkedDeletedElsewhere() throws Exception {
        append(TRASH, "Kept by the user", "Marked deleted elsewhere");
        withStore(store -> {
            Folder trash = store.getFolder(TRASH);
            trash.open(Folder.READ_WRITE);
            try {
                for (Message candidate : trash.getMessages()) {
                    if ("Marked deleted elsewhere".equals(candidate.getSubject())) {
                        candidate.setFlag(Flags.Flag.DELETED, true);
                    }
                }
            } finally {
                trash.close(false);
            }
            return null;
        });
        mirrorTheAccount();

        FolderEmptyPreviewResponse preview = mailFacade.previewEmptyFolder(account.getId(), TRASH);
        EmptyFolderResponse response = mailFacade.emptyFolder(account.getId(),
                new EmptyFolderRequest(TRASH, preview.uidValidity(), preview.uidNext()));

        assertThat(response.removed()).isEqualTo(2);
        assertThat(response.unreadCount()).isZero();
        assertThat(response.refusedLeft()).isZero();
        assertThat(subjectsIn(TRASH)).isEmpty();
    }

    /*
     * The user took the message out of the trash, and the server said no: it is
     * still in the trash there, is not on screen, and is to come back. Emptying the
     * trash before it does would destroy a message the user asked to keep.
     */
    @Test
    @DisplayName("Emptying the trash keeps a message whose move out of it the server refused, and the next sync brings it back")
    void keepsAMessageWhoseMoveOutWasRefused() throws Exception {
        moveOutToAFolderThatIsGone("Taken out of the trash");
        imapActionService.replayPendingMoves(account.getId(), TRASH);
        assertThat(pendingMoves.countWaiting(account.getId(), TRASH)).as("the server has refused the move").isZero();

        assertEmptyingKeeps("Taken out of the trash");
    }

    @Test
    @DisplayName("Emptying the trash keeps a message whose move the server refuses as the emptying begins")
    void keepsAMessageWhoseMoveIsRefusedByTheEmptyingsOwnReplay() throws Exception {
        moveOutToAFolderThatIsGone("Taken out of the trash");
        assertThat(pendingMoves.countWaiting(account.getId(), TRASH)).as("the move still waits").isOne();

        assertEmptyingKeeps("Taken out of the trash");
    }

    /*
     * The two ways the audit pass of 2026-12-23 lost the message after the fix of
     * B1-31: a sync deleted the record of the refused move, which is all the
     * emptying knows the message by.
     */
    @Test
    @DisplayName("Emptying the trash keeps the message although a sync of the trash gets in ahead of its first share")
    void keepsAMessageASyncBroughtBackAheadOfTheEmptying() throws Exception {
        append(TRASH, "Older, so that the sync itself brings the other back");
        moveOutToAFolderThatIsGone("Taken out of the trash");
        imapActionService.replayPendingMoves(account.getId(), TRASH);
        FolderEmptyPreviewResponse preview = mailFacade.previewEmptyFolder(account.getId(), TRASH);

        Runnable release = holdTheLane(Lane.BACKGROUND);
        Thread sync = queuedInTheLane(() -> syncTheTrash());
        AtomicReference<EmptyFolderResponse> response = new AtomicReference<>();
        Thread emptying = queuedInTheLane(() -> response.set(mailFacade.emptyFolder(account.getId(),
                new EmptyFolderRequest(TRASH, preview.uidValidity(), preview.uidNext()))));
        release.run();
        sync.join(30_000);
        emptying.join(30_000);

        assertThat(response.get().removed()).isEqualTo(2);
        assertThat(response.get().refusedLeft()).as("told of").isOne();
        assertThat(subjectsIn(TRASH)).as("left on the server").containsExactly("Taken out of the trash");
        assertComesBack("Taken out of the trash");
    }

    @Test
    @DisplayName("Emptying the trash keeps the message although a sync that did not bring it back has run")
    void keepsAMessageOlderThanTheMirrorAfterASync() throws Exception {
        moveOutToAFolderThatIsGone("Taken out of the trash");
        imapActionService.replayPendingMoves(account.getId(), TRASH);
        syncTheTrash();
        assertThat(rowsIn(TRASH)).as("not back yet: older than every row").extracting(MessageEntity::getSubject)
                .containsExactly("Thrown away");

        assertThat(emptyTheTrash()).isEqualTo(new EmptyFolderResponse(1, 1, 1));

        assertThat(subjectsIn(TRASH)).as("left on the server").containsExactly("Taken out of the trash");
        assertComesBack("Taken out of the trash");
    }

    /*
     * Back in the list, but nothing said so: it stands wherever its date puts it,
     * and may have come while the question was open (found by the audit passes of
     * 2026-12-23).
     */
    @Test
    @DisplayName("A message that came back before the emptying, or while the user was asked, is left in the folder once")
    void keepsAMessageThatIsBackInTheListOnce() throws Exception {
        append(TRASH, "Older, so that the sync itself brings the other back");
        moveOutToAFolderThatIsGone("Taken out of the trash");
        imapActionService.replayPendingMoves(account.getId(), TRASH);
        FolderEmptyPreviewResponse preview = mailFacade.previewEmptyFolder(account.getId(), TRASH);
        syncTheTrash();
        syncTheTrash();
        assertThat(rowsIn(TRASH)).as("back in the list").hasSize(3);

        EmptyFolderResponse response = mailFacade.emptyFolder(account.getId(),
                new EmptyFolderRequest(TRASH, preview.uidValidity(), preview.uidNext()));

        assertThat(response.removed()).isEqualTo(2);
        assertThat(response.refusedLeft()).as("told of").isOne();
        assertThat(subjectsIn(TRASH)).as("left on the server").containsExactly("Taken out of the trash");
        assertComesBack("Taken out of the trash");
    }

    /*
     * A move reads the message's row and then lists the folders to check its
     * target. The two ways the row went in between (audit B1-32), with the lane
     * held in place of a slow listing. Nothing was recorded then, and the move was
     * answered as done.
     */
    @Test
    @DisplayName("A move that an emptying of the folder overtakes is answered as failed, not as done")
    void aMoveAnEmptyingOvertakesFails() throws Exception {
        append(TRASH, "Taken out of the trash", "Thrown away");
        mirrorTheAccount();
        FolderEmptyPreviewResponse preview = mailFacade.previewEmptyFolder(account.getId(), TRASH);

        Throwable failure = failureOfAMoveWhile("Taken out of the trash", () -> assertThat(mailFacade
                .emptyFolder(account.getId(), new EmptyFolderRequest(TRASH, preview.uidValidity(), preview.uidNext()))
                .removed()).isEqualTo(2));

        assertThat(failure).isInstanceOf(ResourceNotFoundException.class);
        assertThat(pendingMoves.findAll()).as("recorded moves").isEmpty();
    }

    @Test
    @DisplayName("A move of a message the local window drops meanwhile is answered as failed, and leaves it on the server")
    void aMoveOfAMessageTheWindowDropsFails() throws Exception {
        append(TRASH, "Taken out of the trash", "Thrown away");
        mirrorTheAccount();

        Throwable failure = failureOfAMoveWhile("Taken out of the trash",
                () -> messageService.deleteByStableId(stableIdInTrash("Taken out of the trash")));

        assertThat(failure).isInstanceOf(ResourceNotFoundException.class);
        assertThat(pendingMoves.findAll()).as("recorded moves").isEmpty();
        assertThat(subjectsIn(TRASH)).as("left on the server").containsExactly("Taken out of the trash", "Thrown away");
    }

    /**
     * Moves the message out of the trash and runs `meanwhile` between the read of
     * its row and the check of the target; answers what the move failed with, or
     * null.
     */
    private @Nullable Throwable failureOfAMoveWhile(String subject, Runnable meanwhile) throws Exception {
        String stableId = stableIdInTrash(subject);
        folderListCache.invalidate(account.getId());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable release = holdTheLane(Lane.INTERACTIVE);
        Thread move;
        try {
            move = queuedInTheLane(() -> failure.set(catchThrowable(() -> mailFacade.moveToFolder(stableId, TARGET))));
            meanwhile.run();
        } finally {
            release.run();
        }
        move.join(30_000);
        assertThat(move.isAlive()).as("the move has been answered").isFalse();
        return failure.get();
    }

    /** Holds the account's lane until what it returns is run. */
    private Runnable holdTheLane(Lane lane) {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture
                .runAsync(() -> connectionManager.executeWithLock(account.getId(), lane, _ -> {
                    held.countDown();
                    await(release);
                    return null;
                }));
        await(held);
        return () -> {
            release.countDown();
            holder.orTimeout(30, TimeUnit.SECONDS).join();
        };
    }

    /*
     * The emptying itself starts the sync that puts the message on screen. Its
     * answer has told the user of the message, so the next emptying takes it.
     */
    private void assertComesBack(String... subjects) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (rowsIn(TRASH).size() < subjects.length && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(rowsIn(TRASH)).as("on screen, with no sync asked for here").extracting(MessageEntity::getSubject)
                .containsExactlyInAnyOrder(subjects);

        assertThat(emptyTheTrash()).as("the next emptying").isEqualTo(new EmptyFolderResponse(subjects.length, 0, 0));
        assertThat(subjectsIn(TRASH)).isEmpty();
        syncTheTrash();
        assertThat(pendingMoves.findAll()).as("the refused move is settled").isEmpty();
    }

    private EmptyFolderResponse emptyTheTrash() {
        FolderEmptyPreviewResponse preview = mailFacade.previewEmptyFolder(account.getId(), TRASH);
        return mailFacade.emptyFolder(account.getId(),
                new EmptyFolderRequest(TRASH, preview.uidValidity(), preview.uidNext()));
    }

    /** One cycle of the trash, without the backfill that a listing adds. */
    private void syncTheTrash() {
        AopTestUtils.<MailSyncService>getUltimateTargetObject(mailSyncService)
                .performFullSyncCycle(accountRepository.findById(account.getId()).orElseThrow(), TRASH);
    }

    /** Starts the work and returns once it waits for the account's lane. */
    private static Thread queuedInTheLane(Runnable work) throws InterruptedException {
        Thread thread = Thread.ofPlatform().start(work);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.getState() != Thread.State.WAITING && thread.getState() != Thread.State.TIMED_WAITING) {
            assertThat(System.nanoTime()).as("waits for the lane").isLessThan(deadline);
            Thread.sleep(10);
        }
        // Past any shorter wait on the way there, such as for a database connection.
        Thread.sleep(300);
        return thread;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    @DisplayName("The inbox cannot be emptied, and keeps its mail")
    void refusesTheInbox() throws Exception {
        append(INBOX, "Stays in the inbox");
        mirrorTheAccount();

        assertThatThrownBy(() -> mailFacade.previewEmptyFolder(account.getId(), INBOX))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(
                () -> mailFacade.emptyFolder(account.getId(), new EmptyFolderRequest(INBOX, 1L, Long.MAX_VALUE)))
                .isInstanceOf(ValidationException.class);

        assertThat(subjectsIn(INBOX)).containsExactly("Stays in the inbox");
    }

    /**
     * Fills the folder, mirrors it, takes the preview, lets one more message
     * arrive, and empties the folder with the preview's bounds: only the late
     * message is left on the server, and none of the mirrored rows here.
     */
    private void assertEmptiesKeepingLaterMail(String folderName) throws Exception {
        append(folderName, "First", "Second", "Third");
        mirrorTheAccount();
        assertThat(messageRepository.countByAccountIdAndFolderName(account.getId(), folderName))
                .as("the rows the pass mirrored").isEqualTo(3);

        FolderEmptyPreviewResponse preview = mailFacade.previewEmptyFolder(account.getId(), folderName);
        assertThat(preview.messageCount()).as("the server's count").isEqualTo(3);

        append(folderName, ARRIVED_SINCE);
        EmptyFolderResponse response = mailFacade.emptyFolder(account.getId(),
                new EmptyFolderRequest(folderName, preview.uidValidity(), preview.uidNext()));

        assertThat(response.removed()).isEqualTo(3);
        assertThat(response.unreadCount()).as("the late message, unread").isEqualTo(1);
        assertThat(subjectsIn(folderName)).as("left on the server").containsExactly(ARRIVED_SINCE);
        assertThat(messageRepository.countByAccountIdAndFolderName(account.getId(), folderName)).as("rows left here")
                .isZero();
    }

    /**
     * Mirrors a trash of the message and one more, then moves the message to a
     * folder another client has deleted meanwhile. The move is only recorded here.
     */
    private void moveOutToAFolderThatIsGone(String subject) throws Exception {
        append(TRASH, subject, "Thrown away");
        mirrorTheAccount();
        withStore(store -> store.getFolder(TARGET).delete(false));
        messageService.deleteByUser(stableIdInTrash(subject), TARGET);
    }

    private String stableIdInTrash(String subject) {
        return rowsIn(TRASH).stream().filter(row -> subject.equals(row.getSubject())).findFirst().orElseThrow()
                .getStableId();
    }

    /** Empties the trash, which leaves the message alone, there and then here. */
    private void assertEmptyingKeeps(String subject) throws Exception {
        FolderEmptyPreviewResponse preview = mailFacade.previewEmptyFolder(account.getId(), TRASH);
        append(TRASH, ARRIVED_SINCE);
        EmptyFolderResponse response = mailFacade.emptyFolder(account.getId(),
                new EmptyFolderRequest(TRASH, preview.uidValidity(), preview.uidNext()));

        assertThat(subjectsIn(TRASH)).as("left on the server").containsExactly(subject, ARRIVED_SINCE);
        assertThat(response.removed()).isEqualTo(1);
        assertThat(response.refusedLeft()).as("told of").isOne();
        assertComesBack(subject, ARRIVED_SINCE);
    }

    private List<MessageEntity> rowsIn(String folderName) {
        return messageRepository.findAll().stream().filter(row -> folderName.equals(row.getFolderName())).toList();
    }

    /** The account's pass, which records the folders' roles and mirrors them. */
    private void mirrorTheAccount() {
        AopTestUtils.<MailSyncService>getUltimateTargetObject(mailSyncService)
                .syncAllFolders(accountRepository.findById(account.getId()).orElseThrow(), SyncTrigger.SCHEDULED);
    }

    private void append(String folderName, String... subjects) throws Exception {
        withStore(store -> {
            List<Message> messages = new ArrayList<>();
            for (String subject : subjects) {
                messages.add(message(subject));
            }
            store.getFolder(folderName).appendMessages(messages.toArray(Message[]::new));
            return null;
        });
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
