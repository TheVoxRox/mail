package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.mail.Folder;
import jakarta.mail.UIDFolder;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.voxrox.mailbackend.exception.ResourceNotFoundException;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.entity.MessageEntity;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

/**
 * A read that a rename of its folder overtakes (audit B1-33). The executor mock
 * opens whatever folder it is asked for; which folder the row is in by then is
 * what {@code findFolderNameById} answers.
 */
@ExtendWith(MockitoExtension.class)
class MessageFolderReaderTest {

    private static final Long MESSAGE_ID = 1L;
    private static final Long ACCOUNT_ID = 42L;

    @Mock
    private ImapFolderExecutor folderExecutor;
    @Mock
    private MessageRepository messageRepository;

    private final FolderListCache folderListCache = new FolderListCache();
    private final List<String> readFrom = new ArrayList<>();
    private MessageFolderReader reader;

    @BeforeEach
    void setUp() {
        reader = new MessageFolderReader(folderExecutor, messageRepository, folderListCache);
        lenient().when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), any(), anyString(), any()))
                .thenAnswer(MessageFolderReaderTest::open);
    }

    @Test
    @DisplayName("Nothing is read from another folder that took the name; the message is read where its row is")
    void readsWhereTheRowIsWhenItsNameWentToAnotherFolder() {
        rowIsIn("Job");
        // The last rename of a chain: the one that took the first name away is over.
        folderListCache.changed(ACCOUNT_ID, List.of("Between"),
                List.of(new FolderResponse("Job", "Job", 0, FolderRole.USER)));

        assertThat(read()).isEqualTo("read from Job");

        assertThat(readFrom).containsExactly("Job");
        verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq("Work"), any());
        verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("Job"), any());
    }

    @Test
    @DisplayName("When the name was passed on and handed back during the wait, nothing is read on the connection the read waited for")
    void startsOverWhenTheNameWentAndCameBack() {
        rowIsIn("Work");
        whenOpenedOnTheInteractiveLane(() -> folderListCache.changed(ACCOUNT_ID, List.of("Job"),
                List.of(new FolderResponse("Work", "Work", 0, FolderRole.USER))));

        assertThat(read()).isEqualTo("read from Work");

        assertThat(readFrom).containsExactly("Work");
        InOrder opened = inOrder(folderExecutor);
        opened.verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq("Work"), any());
        opened.verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), eq(Lane.BACKGROUND), eq("Work"), any());
        opened.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("A change of another folder during the wait does not start the read over")
    void isNotStartedOverByAChangeOfAnotherFolder() {
        rowIsIn("Work");
        whenOpenedOnTheInteractiveLane(() -> folderListCache.changed(ACCOUNT_ID, List.of("Old"),
                List.of(new FolderResponse("New", "New", 0, FolderRole.USER))));

        assertThat(read()).isEqualTo("read from Work");

        verify(folderExecutor, times(1)).executeReadOnly(anyLong(), any(), anyString(), any());
    }

    @Test
    @DisplayName("A connection that shows the folder as gone is not believed when its name came back during the wait")
    void startsOverWhenAConnectionThatIsBehindLacksTheFolder() {
        rowIsIn("Work");
        when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), eq("Work"), any())).thenAnswer(_ -> {
            folderListCache.changed(ACCOUNT_ID, List.of("Job"),
                    List.of(new FolderResponse("Work", "Work", 0, FolderRole.USER)));
            throw goneFromServer();
        });

        assertThat(read()).isEqualTo("read from Work");
    }

    @Test
    @DisplayName("A folder renamed away while the read waited is read under its new name")
    void readsUnderTheNewNameWhenTheOldOneIsGone() {
        when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), any(), eq("Work"), any())).thenThrow(goneFromServer());
        rowIsIn("Job");

        assertThat(read()).isEqualTo("read from Job");
    }

    @Test
    @DisplayName("A folder that is gone while the row still names it is the server's answer, asked for once")
    void passesOnAFolderThatIsGone() {
        ResourceNotFoundException gone = goneFromServer();
        when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), any(), eq("Work"), any())).thenThrow(gone);
        rowIsIn("Work");

        assertThatThrownBy(this::read).isSameAs(gone);

        verify(folderExecutor, times(1)).executeReadOnly(anyLong(), any(), anyString(), any());
    }

    @Test
    @DisplayName("A message whose row is gone is read from no folder, since the name may be another's by then")
    void readsNothingForARowThatIsGone() {
        when(messageRepository.findFolderNameById(MESSAGE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(this::read).isInstanceOfSatisfying(ResourceNotFoundException.class,
                e -> assertThat(e.getMessageKey()).isEqualTo("error.message.notFound"));

        assertThat(readFrom).isEmpty();
        verify(folderExecutor, times(1)).executeReadOnly(anyLong(), any(), anyString(), any());
    }

    @Test
    @DisplayName("A folder renamed under every attempt ends in an error that says so, and nothing is read")
    void givesUpWhenEveryAttemptIsOvertaken() {
        // Asked twice an attempt: once the folder is open, and for the name to go on
        // with.
        when(messageRepository.findFolderNameById(MESSAGE_ID)).thenReturn(Optional.of("A"), Optional.of("A"),
                Optional.of("B"), Optional.of("B"), Optional.of("C"));

        assertThatThrownBy(this::read).isInstanceOfSatisfying(ResourceNotFoundException.class,
                e -> assertThat(e.getMessageKey()).isEqualTo("error.folder.notFoundOnServer"));

        assertThat(readFrom).isEmpty();
        InOrder opened = inOrder(folderExecutor);
        for (String folderName : List.of("Work", "A", "B")) {
            opened.verify(folderExecutor).executeReadOnly(eq(ACCOUNT_ID), any(), eq(folderName), any());
        }
        opened.verifyNoMoreInteractions();
    }

    private String read() {
        AccountEntity account = new AccountEntity();
        account.setId(ACCOUNT_ID);
        MessageEntity message = new MessageEntity();
        message.setId(MESSAGE_ID);
        message.setAccount(account);
        message.setFolderName("Work");
        return reader.read(message, (folder, _) -> {
            readFrom.add(folder.getFullName());
            return "read from " + folder.getFullName();
        });
    }

    /** Runs the change once the folder is open, before the action of the read. */
    private void whenOpenedOnTheInteractiveLane(Runnable change) {
        when(folderExecutor.executeReadOnly(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), anyString(), any()))
                .thenAnswer(call -> {
                    change.run();
                    return open(call);
                });
    }

    private static Object open(InvocationOnMock call) throws Exception {
        Folder folder = mock(Folder.class);
        lenient().when(folder.getFullName()).thenReturn(call.getArgument(2));
        ImapFolderAction<?> action = call.getArgument(3);
        return action.apply(folder, mock(UIDFolder.class));
    }

    private void rowIsIn(String folderName) {
        when(messageRepository.findFolderNameById(MESSAGE_ID)).thenReturn(Optional.of(folderName));
    }

    private static ResourceNotFoundException goneFromServer() {
        return new ResourceNotFoundException("Folder 'Work' was not found on the server.",
                "error.folder.notFoundOnServer");
    }
}
