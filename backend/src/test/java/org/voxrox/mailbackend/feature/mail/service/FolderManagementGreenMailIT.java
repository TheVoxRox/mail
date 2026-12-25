package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.MessageSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.exception.ValidationException;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.CreateFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.DeleteFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.FolderDeletePreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.RenameFolderRequest;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.FolderSyncStateRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.repository.PendingServerMoveRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * Creating, renaming and deleting a folder against a real IMAP server (#973):
 * the server's folders change, and the local copy follows without downloading
 * anything again.
 *
 * <p>
 * The other client is a second Jakarta Mail session of the test's own, as in
 * {@code EmptyFolderGreenMailIT}. GreenMail's hierarchy delimiter is a dot.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // Keep the background scheduler out of the test; the actions are explicit.
        "mail.client.sync.initial-delay=PT1H",
        // A context of its own, so the data dir above is the one in use.
        "mail.test-context=FolderManagementGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class FolderManagementGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "FolderManagementGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String EMAIL = "folder-management-it@greenmail.local";
    private static final String LOGIN = "folder-management-user";
    private static final String PASSWORD = "folder-management-password";
    private static final String INBOX = "INBOX";
    private static final String TRASH = "Trash";

    /** A folder name IMAP carries in modified UTF-7. */
    private static final String ACCENTED = "P" + Character.toString(0x159) + "ehled";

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
    private FolderManagementService folderManagement;
    @Autowired
    private ImapFolderService imapFolderService;
    @Autowired
    private MailSyncService mailSyncService;
    @Autowired
    private MessageRepository messageRepository;
    @Autowired
    private FolderSyncStateRepository syncStateRepository;
    @Autowired
    private FolderListCache folderListCache;
    @MockitoSpyBean
    private FolderMirrorService folderMirrorService;
    @MockitoSpyBean
    private ImapFolderExecutor folderExecutor;
    @Autowired
    private ImapConnectionManager connectionManager;
    @Autowired
    private MailContentService mailContentService;
    @Autowired
    private AttachmentService attachmentService;
    @Autowired
    private MessageService messageService;
    @Autowired
    private ImapActionService imapActionService;
    @Autowired
    private PendingServerMoveRepository pendingMoves;

    @Autowired
    private MessageSource messageSource;

    private AccountEntity account;

    @BeforeEach
    void setUp() throws Exception {
        greenMail.setUser(EMAIL, LOGIN, PASSWORD);
        greenMail.purgeEmailFromAllMailboxes();
        account = accountRepository.findByEmail(EMAIL).orElseGet(() -> {
            MailServerSettings server = new MailServerSettings("127.0.0.1", greenMail.getImaps().getPort(), true);
            accountService.createAccount(new AccountCreateRequest("Folder management IT", null, EMAIL, null, server,
                    server, LOGIN, PASSWORD));
            return accountRepository.findByEmail(EMAIL).orElseThrow();
        });
        withStore(store -> {
            for (Folder folder : store.getDefaultFolder().list("*")) {
                if (!INBOX.equals(folder.getFullName()) && folder.exists()) {
                    folder.delete(true);
                }
            }
            store.getFolder(TRASH).create(Folder.HOLDS_MESSAGES);
            return null;
        });
        folderListCache.forget(account.getId());
        // The local copy goes too: GreenMail numbers a folder made again under the same
        // name from one, in the same second under the same UIDVALIDITY.
        syncStateRepository.findAll()
                .forEach(state -> folderMirrorService.forget(account.getId(), state.getFolderName()));
    }

    @Test
    @DisplayName("A new folder is on the server, at the top level or under another, with its accents")
    void createsAFolder() throws Exception {
        FolderResponse top = folderManagement.create(account.getId(),
                new CreateFolderRequest(" " + ACCENTED + " ", null));
        assertThat(top.folderRef()).isEqualTo(ACCENTED);
        assertThat(top.role()).isEqualTo(FolderRole.USER);
        assertThat(top.parentRef()).isNull();

        FolderResponse below = folderManagement.create(account.getId(), new CreateFolderRequest("2026", ACCENTED));
        assertThat(below.folderRef()).isEqualTo(ACCENTED + ".2026");
        assertThat(below.parentRef()).isEqualTo(ACCENTED);

        assertThat(serverFolders()).contains(ACCENTED, ACCENTED + ".2026");
    }

    @Test
    @DisplayName("A name that is taken whatever its case, or holds the server's delimiter, creates nothing")
    void refusesABadName() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        List<String> before = serverFolders();

        for (String name : List.of("work", "Work", "a.b", "a*", "%", "tab\there")) {
            assertThatThrownBy(() -> folderManagement.create(account.getId(), new CreateFolderRequest(name, null)))
                    .as(name).isInstanceOf(ValidationException.class);
        }

        assertThat(serverFolders()).containsExactlyInAnyOrderElementsOf(before);
    }

    @Test
    @DisplayName("A renamed folder takes its subfolder, its mail and its sync state along, and downloads nothing again")
    void renamesWithTheLocalCopy() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("2026", "Work"));
        append("Work", "First", "Second");
        append("Work.2026", "Below");
        mirror("Work");
        mirror("Work.2026");
        List<Long> rows = rowIds("Work");
        List<String> stableIds = stableIds("Work");
        assertThat(rows).hasSize(2);

        FolderResponse renamed = folderManagement.rename(account.getId(), new RenameFolderRequest("Work", "Job"));

        assertThat(renamed.folderRef()).isEqualTo("Job");
        assertThat(serverFolders()).contains("Job", "Job.2026").doesNotContain("Work", "Work.2026");
        assertThat(rowIds("Job")).as("the same rows").isEqualTo(rows);
        assertThat(rowIds("Work")).isEmpty();
        assertThat(rowIds("Job.2026")).hasSize(1);
        assertThat(syncStateRepository.findByAccountIdAndFolderName(account.getId(), "Job")).isPresent();
        assertThat(syncStateRepository.findByAccountIdAndFolderName(account.getId(), "Work")).isEmpty();

        append("Job", "Third");
        mirror("Job");
        assertThat(stableIds("Job")).as("later mail comes beside the rows that moved").hasSize(3)
                .containsAll(stableIds);
    }

    /*
     * The connection is lost between the RENAME and the listing after it, here as
     * the local copy follows, which is between the two.
     */
    @Test
    @DisplayName("A rename the server carried out is answered as done when the connection is lost right after it")
    void answersARenameWhoseListingFails() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("2026", "Work"));
        append("Work", "First");
        mirror("Work");
        doAnswer(call -> {
            Object done = call.callRealMethod();
            connectionManager.executeWithLock(account.getId(), Lane.BACKGROUND, store -> {
                store.close();
                return null;
            });
            return done;
        }).when(folderMirrorService).rename(anyLong(), any());

        FolderResponse renamed = folderManagement.rename(account.getId(), new RenameFolderRequest("Work", "Job"));

        assertThat(renamed.folderRef()).isEqualTo("Job");
        assertThat(serverFolders()).contains("Job", "Job.2026").doesNotContain("Work");
        assertThat(imapFolderService.getFolders(account.getId())).extracting(FolderResponse::folderRef)
                .contains("Job", "Job.2026").doesNotContain("Work");
        assertThat(mailContentService.getOrFetchMessageContent(rowIds("Job").getFirst()).html())
                .contains("Body of First");
    }

    /*
     * Audit B1-33. The other folder's message has the same UID, so nothing but the
     * row tells that the folder of the name is not the message's any more.
     */
    @Test
    @DisplayName("A message whose folder is renamed while it waits to be read, and its name given to another, keeps its own text and file")
    void readsItsOwnMessageAfterTheNameWentToAnotherFolder() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("Other", null));
        append("Work", "First", "Second");
        append("Other", "Foreign", "Foreign too");
        mirror("Work");
        mirror("Other");
        MessageEntity first = row("Work", "First");
        MessageEntity second = row("Work", "Second");
        assertThat(row("Other", "Foreign").getUid()).isEqualTo(first.getUid());
        assertThat(row("Other", "Foreign too").getUid()).isEqualTo(second.getUid());

        assertThat(readOvertakenBy(() -> mailContentService.getOrFetchMessageContent(first.getId()).html(),
                new RenameFolderRequest("Work", "Job"), new RenameFolderRequest("Other", "Work")))
                .contains("Body of First");
        assertThat(messageRepository.findById(first.getId()).orElseThrow().getContent()).as("what is stored")
                .contains("Body of First");

        assertThat(readOvertakenBy(() -> file(second), new RenameFolderRequest("Job", "Third"),
                new RenameFolderRequest("Work", "Job"))).contains("Body of Second");
    }

    /*
     * Audit B1-33. The row names the same folder before and after, and the folder
     * the read has open was another one in between.
     */
    @Test
    @DisplayName("A message whose folder lends its name to another while it waits, and gets it back, keeps its own text and file")
    void readsItsOwnMessageAfterTheNameCameBack() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("Other", null));
        append("Work", "First", "Second");
        append("Other", "Foreign", "Foreign too");
        mirror("Work");
        mirror("Other");
        MessageEntity first = row("Work", "First");
        MessageEntity second = row("Work", "Second");
        assertThat(row("Other", "Foreign").getUid()).isEqualTo(first.getUid());
        assertThat(row("Other", "Foreign too").getUid()).isEqualTo(second.getUid());

        handTheNameBackOnceTheFolderIsOpen();
        assertThat(readOvertakenBy(() -> mailContentService.getOrFetchMessageContent(first.getId()).html(),
                new RenameFolderRequest("Work", "Job"), new RenameFolderRequest("Other", "Work")))
                .contains("Body of First");
        assertThat(messageRepository.findById(first.getId()).orElseThrow().getContent()).as("what is stored")
                .contains("Body of First");

        handTheNameBackOnceTheFolderIsOpen();
        assertThat(readOvertakenBy(() -> file(second), new RenameFolderRequest("Work", "Job"),
                new RenameFolderRequest("Other", "Work"))).contains("Body of Second");
        assertThat(rowIds("Work")).as("the names are as they were").hasSize(2);
    }

    /*
     * As on Gmail, which shows a change at once only to the connection that made it
     * (audit B1-33): the renames are over when the read gets its turn, and its
     * connection still shows the folders as they were after the second.
     */
    @Test
    @DisplayName("A message keeps its own text and file when its folder's name came back and the connection of the read is behind")
    void readsItsOwnMessageOverAConnectionThatIsBehind() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("Other", null));
        append("Work", "First", "Second");
        append("Other", "Foreign", "Foreign too");
        mirror("Work");
        mirror("Other");
        MessageEntity first = row("Work", "First");
        MessageEntity second = row("Work", "Second");
        assertThat(row("Other", "Foreign").getUid()).isEqualTo(first.getUid());
        assertThat(row("Other", "Foreign too").getUid()).isEqualTo(second.getUid());
        RenameFolderRequest[] thereAndBack = {new RenameFolderRequest("Work", "Job"),
                new RenameFolderRequest("Other", "Work"), new RenameFolderRequest("Work", "Other"),
                new RenameFolderRequest("Job", "Work")};
        doAnswer(call -> {
            call.getArguments()[2] = "Other";
            return call.callRealMethod();
        }).when(folderExecutor).executeReadOnly(eq(account.getId()), eq(Lane.INTERACTIVE), eq("Work"), any());

        assertThat(
                readOvertakenBy(() -> mailContentService.getOrFetchMessageContent(first.getId()).html(), thereAndBack))
                .contains("Body of First");
        assertThat(messageRepository.findById(first.getId()).orElseThrow().getContent()).as("what is stored")
                .contains("Body of First");
        assertThat(readOvertakenBy(() -> file(second), thereAndBack)).contains("Body of Second");
    }

    @Test
    @DisplayName("A message whose folder is renamed while it waits to be read is read under the new name")
    void readsAMessageWhoseFolderWasRenamedWhileItWaited() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        append("Work", "First");
        mirror("Work");
        MessageEntity first = row("Work", "First");

        assertThat(readOvertakenBy(() -> mailContentService.getOrFetchMessageContent(first.getId()).html(),
                new RenameFolderRequest("Work", "Job"))).contains("Body of First");
    }

    /*
     * The rows that moved keep ids derived from the old name, so a copy of the same
     * message in a new folder of that name comes to an id that is taken.
     */
    @Test
    @DisplayName("A new folder under the old name mirrors a copy of a message that moved with the rename")
    void reusesTheOldName() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        append("Work", "First");
        mirror("Work");
        folderManagement.rename(account.getId(), new RenameFolderRequest("Work", "Job"));
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        withStore(store -> {
            Folder job = store.getFolder("Job");
            job.open(Folder.READ_ONLY);
            try {
                job.copyMessages(job.getMessages(), store.getFolder("Work"));
            } finally {
                job.close(false);
            }
            return null;
        });

        mirror("Work");

        assertThat(rowIds("Job")).hasSize(1);
        assertThat(rowIds("Work")).hasSize(1);
    }

    @Test
    @DisplayName("A subfolder is renamed where it stands, and a change of case alone goes through")
    void renamesASubfolder() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("old", "Work"));

        FolderResponse renamed = folderManagement.rename(account.getId(), new RenameFolderRequest("Work.old", "New"));

        assertThat(renamed.folderRef()).isEqualTo("Work.New");
        assertThat(renamed.parentRef()).isEqualTo("Work");
        assertThat(serverFolders()).contains("Work", "Work.New").doesNotContain("Work.old");
    }

    @Test
    @DisplayName("A folder is deleted with its messages, on the server and locally")
    void deletesAFolder() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        append("Work", "First", "Second");
        mirror("Work");

        FolderDeletePreviewResponse preview = folderManagement.previewDelete(account.getId(), "Work");
        assertThat(preview.messageCount()).isEqualTo(2);
        assertThat(preview.messagesKept()).isFalse();
        folderManagement.delete(account.getId(), confirmed("Work", preview));

        assertThat(serverFolders()).doesNotContain("Work");
        assertThat(rowIds("Work")).isEmpty();
        assertThat(syncStateRepository.findByAccountIdAndFolderName(account.getId(), "Work")).isEmpty();
        assertThat(imapFolderService.getFolders(account.getId())).noneMatch(f -> "Work".equals(f.folderRef()));
    }

    @Test
    @DisplayName("Mail that arrived after the preview keeps the folder, and so does a subfolder")
    void keepsAFolderThatChanged() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        append("Work", "First");
        mirror("Work");
        FolderDeletePreviewResponse preview = folderManagement.previewDelete(account.getId(), "Work");
        append("Work", "Arrived after the preview");

        assertThatThrownBy(() -> folderManagement.delete(account.getId(), confirmed("Work", preview)))
                .isInstanceOfSatisfying(MailOperationException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.FOLDER_CHANGED));
        assertThat(subjectsIn("Work")).containsExactly("First", "Arrived after the preview");
        assertThat(rowIds("Work")).hasSize(1);

        FolderDeletePreviewResponse again = folderManagement.previewDelete(account.getId(), "Work");
        folderManagement.create(account.getId(), new CreateFolderRequest("2026", "Work"));
        assertThatThrownBy(() -> folderManagement.previewDelete(account.getId(), "Work"))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> folderManagement.delete(account.getId(), confirmed("Work", again)))
                .isInstanceOf(ValidationException.class);
        assertThat(serverFolders()).contains("Work", "Work.2026");
    }

    /*
     * The user moved the message out and saw it go, and the server said no: it is
     * still in the folder there and is to come back (audit B1-31).
     */
    @Test
    @DisplayName("A message whose move out was refused keeps the folder, comes back by itself, and the folder can then be deleted")
    void keepsAFolderAMessageIsComingBackTo() throws Exception {
        for (boolean refusedBeforeThePreview : List.of(true, false)) {
            folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
            folderManagement.create(account.getId(), new CreateFolderRequest("Target", null));
            append("Work", "Moved out", "Stays");
            mirror("Work");
            withStore(store -> store.getFolder("Target").delete(false));
            // Deleted by another program, which a listing here may miss for two minutes.
            folderListCache.forget(account.getId());
            messageService.deleteByUser(row("Work", "Moved out").getStableId(), "Target");
            if (refusedBeforeThePreview) {
                imapActionService.replayPendingMoves(account.getId(), "Work");
            }
            assertThat(pendingMoves.countWaiting(account.getId(), "Work")).isEqualTo(refusedBeforeThePreview ? 0 : 1);

            FolderDeletePreviewResponse preview = folderManagement.previewDelete(account.getId(), "Work");
            assertRefusedFor(1, preview);
            assertThat(subjectsIn("Work")).containsExactly("Moved out", "Stays");

            // The refusal started the sync; nothing here runs one. "Moved out" is the
            // oldest message of the folder, below every row that is left.
            awaitRows("Work", 2);
            assertThat(rows("Work")).extracting(MessageEntity::getSubject).containsExactlyInAnyOrder("Moved out",
                    "Stays");

            FolderDeletePreviewResponse again = folderManagement.previewDelete(account.getId(), "Work");
            folderManagement.delete(account.getId(), confirmed("Work", again));
            assertThat(serverFolders()).doesNotContain("Work");
        }
    }

    /*
     * The ways the second audit pass of 2026-12-23 still lost messages: a sync that
     * had run since deleted the records without bringing the messages back, and a
     * backfill brings thirty at a time.
     */
    @Test
    @DisplayName("Forty messages whose moves were refused keep the folder until every one is back, whatever synced it since")
    void keepsAFolderUntilEveryMessageIsBack() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("Target", null));
        List<String> movedOut = IntStream.range(0, 40).mapToObj(i -> "Moved out " + i).toList();
        append("Work", Stream.concat(movedOut.stream(), Stream.of("Stays")).toArray(String[]::new));
        mirror("Work");
        withStore(store -> store.getFolder("Target").delete(false));
        for (String subject : movedOut) {
            messageService.deleteByUser(row("Work", subject).getStableId(), "Target");
        }
        imapActionService.replayPendingMoves(account.getId(), "Work");
        AopTestUtils.<MailSyncService>getUltimateTargetObject(mailSyncService)
                .performFullSyncCycle(accountRepository.findById(account.getId()).orElseThrow(), "Work");
        assertThat(rows("Work")).as("the cycle alone brings back none of the oldest").hasSize(1);

        FolderDeletePreviewResponse preview = folderManagement.previewDelete(account.getId(), "Work");
        for (int back : List.of(31, 41)) {
            assertRefusedFor(40, preview);
            awaitRows("Work", back);
            assertThat(rows("Work")).hasSize(back);
        }

        folderManagement.delete(account.getId(), confirmed("Work", preview));
        assertThat(serverFolders()).doesNotContain("Work");
    }

    /*
     * Back in the list, on whatever page, but nothing has said so: the third audit
     * pass of 2026-12-23 lost it with the folder at the first try.
     */
    @Test
    @DisplayName("A message that came back while the user was asked keeps the folder once, and the next try deletes it")
    void keepsAFolderOnceForAMessageThatIsBack() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("Target", null));
        append("Work", "Older", "Moved out", "Stays");
        mirror("Work");
        withStore(store -> store.getFolder("Target").delete(false));
        messageService.deleteByUser(row("Work", "Moved out").getStableId(), "Target");
        imapActionService.replayPendingMoves(account.getId(), "Work");
        FolderDeletePreviewResponse preview = folderManagement.previewDelete(account.getId(), "Work");
        mirror("Work");
        mirror("Work");
        assertThat(rows("Work")).as("back in the list").hasSize(3);

        assertRefusedFor(1, preview);
        assertThat(subjectsIn("Work")).hasSize(3);

        folderManagement.delete(account.getId(), confirmed("Work", preview));
        assertThat(serverFolders()).doesNotContain("Work");
        assertThat(pendingMoves.findAll()).isEmpty();
    }

    /*
     * A target that is gone refuses every move to it. The fourth audit pass of
     * 2026-12-23 lost two of three messages after an answer that spoke of one.
     */
    @Test
    @DisplayName("The refusal says how many messages the server would not move, in words in both languages")
    void saysHowManyMessagesAreStillThere() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("Target", null));
        append("Work", "One", "Two", "Three", "Stays");
        mirror("Work");
        withStore(store -> store.getFolder("Target").delete(false));
        for (String subject : List.of("One", "Two", "Three")) {
            messageService.deleteByUser(row("Work", subject).getStableId(), "Target");
        }

        MailOperationException refusal = assertRefusedFor(3, folderManagement.previewDelete(account.getId(), "Work"));

        for (String language : List.of("cs", "en")) {
            assertThat(messageSource.getMessage(Objects.requireNonNull(refusal.getMessageKey()),
                    refusal.getMessageArgs(), Locale.forLanguageTag(language))).contains(": 3. ");
        }
        assertThat(subjectsIn("Work")).hasSize(4);
        // The sync the refusal started must not run into the next test.
        awaitRows("Work", 4);
    }

    @Test
    @DisplayName("A delete inside the folder that the server refused does not keep it, and its record goes with the folder")
    void aRefusedDeleteInsideDoesNotKeepTheFolder() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        append("Work", "Deleted by the user");
        mirror("Work");
        messageService.deleteByUser(row("Work", "Deleted by the user").getStableId(), null);
        pendingMoves.findWaiting(account.getId(), "Work").forEach(record -> pendingMoves.markRefused(record.getId()));

        FolderDeletePreviewResponse preview = folderManagement.previewDelete(account.getId(), "Work");
        folderManagement.delete(account.getId(), confirmed("Work", preview));

        assertThat(serverFolders()).doesNotContain("Work");
        assertThat(pendingMoves.findAll()).isEmpty();
    }

    @Test
    @DisplayName("Moves that wait for the server follow the folder's new name, out of it, into it and into its subfolder")
    void carriesWaitingMovesOverARename() throws Exception {
        folderManagement.create(account.getId(), new CreateFolderRequest("Work", null));
        folderManagement.create(account.getId(), new CreateFolderRequest("In", "Work"));
        folderManagement.create(account.getId(), new CreateFolderRequest("Other", null));
        append("Work", "Out");
        append("Other", "Into");
        append("Work.In", "Up");
        mirror("Work");
        mirror("Other");
        mirror("Work.In");
        messageService.deleteByUser(row("Work", "Out").getStableId(), "Other");
        messageService.deleteByUser(row("Other", "Into").getStableId(), "Work.In");
        messageService.deleteByUser(row("Work.In", "Up").getStableId(), "Work");

        folderManagement.rename(account.getId(), new RenameFolderRequest("Work", "Job"));
        imapActionService.replayAllPendingMoves(account.getId());

        assertThat(subjectsIn("Job")).containsExactly("Up");
        assertThat(subjectsIn("Job.In")).containsExactly("Into");
        assertThat(subjectsIn("Other")).containsExactly("Out");
    }

    @Test
    @DisplayName("The inbox and the trash can be neither renamed nor deleted")
    void refusesSystemFolders() throws Exception {
        for (String name : List.of(INBOX, TRASH)) {
            assertThatThrownBy(() -> folderManagement.rename(account.getId(), new RenameFolderRequest(name, "Mine")))
                    .as(name).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> folderManagement.previewDelete(account.getId(), name)).as(name)
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> folderManagement.delete(account.getId(), new DeleteFolderRequest(name, 0, 1L, 1L)))
                    .as(name).isInstanceOf(ValidationException.class);
        }
        assertThat(serverFolders()).contains(INBOX, TRASH).doesNotContain("Mine");
    }

    private static DeleteFolderRequest confirmed(String folderRef, FolderDeletePreviewResponse preview) {
        return new DeleteFolderRequest(folderRef, preview.messageCount(), preview.uidValidity(), preview.uidNext());
    }

    /** One folder's sync, as opening the folder in the app runs it. */
    private void mirror(String folderName) {
        AopTestUtils.<MailSyncService>getUltimateTargetObject(mailSyncService)
                .syncAndBackfill(accountRepository.findById(account.getId()).orElseThrow(), folderName, 0);
    }

    /** The whole of a message without parts, by the way an attachment is read. */
    private String file(MessageEntity message) throws Exception {
        try (InputStream in = attachmentService.getAttachmentStreamByStableId(message.getStableId(), "1")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * What the read answers when the folders are renamed while it waits for the
     * lane it reads on. The lane is held by the test, as a download would hold it.
     */
    private String readOvertakenBy(Callable<String> read, RenameFolderRequest... renames) throws Exception {
        // As when the folders were not changed for a while: the read takes the
        // interactive lane, and the renames, which take the other, find the list
        // cached.
        folderListCache.forget(account.getId());
        imapFolderService.getFolders(account.getId());
        FutureTask<String> answer = new FutureTask<>(read);
        Thread reading = Thread.ofPlatform().daemon().unstarted(answer);
        connectionManager.executeWithLock(account.getId(), Lane.INTERACTIVE, _ -> {
            reading.start();
            awaitWaitingForALane(reading);
            for (RenameFolderRequest rename : renames) {
                folderManagement.rename(account.getId(), rename);
            }
            return null;
        });
        return answer.get(30, TimeUnit.SECONDS);
    }

    /**
     * The next read on the interactive lane has its folder open when the two
     * folders get their names back, and only then goes on.
     */
    private void handTheNameBackOnceTheFolderIsOpen() {
        doAnswer(call -> {
            ImapFolderAction<?> action = call.getArgument(3);
            ImapFolderAction<?> later = (folder, uidFolder) -> {
                folderManagement.rename(account.getId(), new RenameFolderRequest("Work", "Other"));
                folderManagement.rename(account.getId(), new RenameFolderRequest("Job", "Work"));
                return action.apply(folder, uidFolder);
            };
            call.getArguments()[3] = later;
            return call.callRealMethod();
        }).doCallRealMethod().when(folderExecutor).executeReadOnly(eq(account.getId()), eq(Lane.INTERACTIVE),
                eq("Work"), any());
    }

    private static void awaitWaitingForALane(Thread thread) {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!isWaitingForALane(thread)) {
            assertThat(System.nanoTime()).as("the read never came to wait for its lane").isLessThan(deadline);
            Thread.onSpinWait();
        }
    }

    private static boolean isWaitingForALane(Thread thread) {
        List<String> frames = Arrays.stream(thread.getStackTrace()).map(StackTraceElement::getClassName).toList();
        return frames.contains(ImapConnectionManager.class.getName())
                && frames.stream().anyMatch(name -> name.startsWith(ReentrantLock.class.getName()));
    }

    private MailOperationException assertRefusedFor(int messages, FolderDeletePreviewResponse preview) {
        MailOperationException refusal = catchThrowableOfType(MailOperationException.class,
                () -> folderManagement.delete(account.getId(), confirmed("Work", preview)));
        assertThat(refusal.getCode()).isEqualTo(ErrorCode.FOLDER_HOLDS_REFUSED_MOVES);
        assertThat(refusal.getMessageKey()).isEqualTo("error.folder.refusedMoveComesBack");
        assertThat(refusal.getMessageArgs()).as("the number told").containsExactly(messages);
        return refusal;
    }

    /** Waits for the sync the refusal started; the assertions follow. */
    private void awaitRows(String folderName, int count) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (rows(folderName).size() < count && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
    }

    private MessageEntity row(String folderName, String subject) {
        return rows(folderName).stream().filter(m -> subject.equals(m.getSubject())).findFirst().orElseThrow();
    }

    private List<Long> rowIds(String folderName) {
        return rows(folderName).stream().map(MessageEntity::getId).sorted().toList();
    }

    private List<String> stableIds(String folderName) {
        return rows(folderName).stream().map(MessageEntity::getStableId).toList();
    }

    private List<MessageEntity> rows(String folderName) {
        return messageRepository.findAll().stream()
                .filter(m -> m.getAccount().getId().equals(account.getId()) && folderName.equals(m.getFolderName()))
                .toList();
    }

    private List<String> serverFolders() throws Exception {
        return withStore(store -> Arrays.stream(store.getDefaultFolder().list("*")).map(Folder::getFullName).toList());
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
