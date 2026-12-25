package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.util.unit.DataSize;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.config.mail.ImapProperties;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.repository.FolderSyncStateRepository;
import org.voxrox.mailbackend.feature.mail.repository.MessageRepository;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

@ExtendWith(MockitoExtension.class)
class ImapFolderServiceTest {

    private static final Long ACCOUNT_ID = 7L;

    @Mock
    private ImapConnectionManager imapConnectionManager;
    @Mock
    private ImapFolderExecutor imapFolderExecutor;
    @Mock
    private FolderSyncStateRepository folderSyncStateRepository;
    @Mock
    private MessageRepository messageRepository;

    private FolderListCache folderListCache;
    private ImapFolderService service;

    /** Any value — these tests never exercise the non-blocking lookup path. */
    private static final Duration ROLE_LOOKUP_TIMEOUT = Duration.ofSeconds(1);

    @BeforeEach
    void setUp() {
        folderListCache = new FolderListCache();
        MailClientProperties mailProps = new MailClientProperties(new ImapProperties(993, Duration.ofSeconds(30),
                Duration.ofSeconds(60), Duration.ofSeconds(60), "imaps", "imap", ROLE_LOOKUP_TIMEOUT,
                Duration.ofMinutes(5), DataSize.ofMegabytes(64), DataSize.ofMegabytes(96)), null, null, null);
        service = new ImapFolderService(imapConnectionManager, imapFolderExecutor, folderSyncStateRepository,
                messageRepository, folderListCache, mailProps);
    }

    @Nested
    @DisplayName("getFolders")
    class GetFolders {

        @Test
        @DisplayName("Unread count is taken from the IMAP server even before local folder sync")
        void usesServerUnreadCount() throws Exception {
            Folder folder = folder("Projects", "Projects", 4);
            mockFolderListing(folder);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).singleElement().satisfies(response -> {
                assertThat(response.folderRef()).isEqualTo("Projects");
                assertThat(response.unreadCount()).isEqualTo(4);
                assertThat(response.role()).isEqualTo(FolderRole.USER);
            });
            verifyNoInteractions(messageRepository);
        }

        @Test
        @DisplayName("Second call within the TTL is served from the cache — no second IMAP round-trip")
        void servesRepeatCallFromCache() throws Exception {
            mockFolderListing(folder("Projects", "Projects", 4));

            List<FolderResponse> first = service.getFolders(ACCOUNT_ID);
            List<FolderResponse> second = service.getFolders(ACCOUNT_ID);

            assertThat(second).isEqualTo(first);
            verify(imapConnectionManager, times(1)).executeWithLock(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), any());
        }

        @Test
        @DisplayName("Invalidation forces the next call back to IMAP")
        void invalidationForcesRefresh() throws Exception {
            mockFolderListing(folder("Projects", "Projects", 4));

            service.getFolders(ACCOUNT_ID);
            folderListCache.invalidate(ACCOUNT_ID);
            service.getFolders(ACCOUNT_ID);

            verify(imapConnectionManager, times(2)).executeWithLock(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), any());
        }

        @Test
        @DisplayName("A renamed folder keeps its new name while the account's other connection still lists the old one")
        void followsARenameTheOtherConnectionIsBehind() throws Exception {
            Store changed = mock(Store.class);
            Folder root = mock(Folder.class);
            when(changed.getDefaultFolder()).thenReturn(root);
            Folder renamed = folder("Job", "Job", 0);
            when(root.list("*")).thenReturn(new Folder[]{renamed});
            // As Gmail did on 2026-12-25: a LIST over the other connection, a moment later.
            mockFolderListing(folder("Work", "Work", 0));

            FolderResponse known = new FolderResponse("Job", "Job", 0, FolderRole.USER);
            folderListCache.changed(ACCOUNT_ID, List.of("Work"), List.of(known));
            assertThat(service.listChanged(ACCOUNT_ID, changed, known, List.of("Job")).folderRef()).isEqualTo("Job");
            folderListCache.invalidate(ACCOUNT_ID);

            assertThat(service.getFolders(ACCOUNT_ID)).extracting(FolderResponse::folderRef).containsExactly("Job");
        }

        @Test
        @DisplayName("A changed folder is answered as it is known when the listing after the change fails or lacks it")
        void answersAChangeWhoseListingFails() throws Exception {
            FolderResponse known = new FolderResponse("Job", "Job", 4, FolderRole.USER);
            Folder root = mock(Folder.class);
            when(root.list("*")).thenThrow(new MessagingException("connection gone")).thenReturn(new Folder[0]);
            Store store = mock(Store.class);
            // The second is what IMAPStore answers once it knows the connection is gone.
            when(store.getDefaultFolder()).thenReturn(root).thenThrow(new IllegalStateException("Not connected"))
                    .thenReturn(root);

            for (String listing : List.of("fails", "not connected", "lacks it")) {
                assertThat(service.listChanged(ACCOUNT_ID, store, known, List.of("Job"))).as(listing).isEqualTo(known);
            }
        }

        @Test
        @DisplayName("When IMAP unread count is not available, fall back to local DB")
        void fallsBackToLocalUnreadCount() throws Exception {
            Folder folder = folder("Projects", "Projects", -1);
            mockFolderListing(folder);
            when(messageRepository.countByAccountIdAndFolderNameAndSeenFalse(ACCOUNT_ID, "Projects")).thenReturn(2L);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).singleElement().extracting(FolderResponse::unreadCount).isEqualTo(2);
            verify(messageRepository).countByAccountIdAndFolderNameAndSeenFalse(ACCOUNT_ID, "Projects");
        }

        @Test
        @DisplayName("MessagingException during unread count does not block the folder listing")
        void fallsBackWhenUnreadCountFails() throws Exception {
            Folder folder = folder("Projects", "Projects", 0);
            when(folder.getUnreadMessageCount()).thenThrow(new MessagingException("STATUS failed"));
            mockFolderListing(folder);
            when(messageRepository.countByAccountIdAndFolderNameAndSeenFalse(ACCOUNT_ID, "Projects")).thenReturn(3L);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).singleElement().extracting(FolderResponse::unreadCount).isEqualTo(3);
        }

        @Test
        @DisplayName("Folder named 'newsletters' tagged with \\Junk SPECIAL-USE resolves to NEWSLETTERS — name wins over attribute (seznam.cz scenario)")
        void newslettersByNameWinsOverJunkAttribute() throws Exception {
            IMAPFolder folder = mock(IMAPFolder.class);
            when(folder.getName()).thenReturn("newsletters");
            when(folder.getFullName()).thenReturn("newsletters");
            when(folder.getUnreadMessageCount()).thenReturn(0);
            when(folder.getType()).thenReturn(Folder.HOLDS_MESSAGES);
            // Lenient: name-based NEWSLETTERS detection wins before getAttributes is ever
            // consulted — the stub documents the antagonistic SPECIAL-USE we override.
            lenient().when(folder.getAttributes()).thenReturn(new String[]{"\\Junk"});
            mockFolderListing(folder);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).singleElement().extracting(FolderResponse::role).isEqualTo(FolderRole.NEWSLETTERS);
        }

        @Test
        @DisplayName("Plain spam folder (only \\Junk SPECIAL-USE) still resolves to JUNK")
        void spamFolderStillResolvesToJunk() throws Exception {
            IMAPFolder folder = mock(IMAPFolder.class);
            when(folder.getName()).thenReturn("Spam");
            when(folder.getFullName()).thenReturn("Spam");
            when(folder.getUnreadMessageCount()).thenReturn(0);
            when(folder.getType()).thenReturn(Folder.HOLDS_MESSAGES);
            when(folder.getAttributes()).thenReturn(new String[]{"\\Junk"});
            mockFolderListing(folder);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).singleElement().extracting(FolderResponse::role).isEqualTo(FolderRole.JUNK);
        }

        @Test
        @DisplayName("Name-fallback role does not impersonate a sibling already claimed via SPECIAL-USE")
        void nameFallbackYieldsToSpecialUseSibling() throws Exception {
            // System Gmail trash with \Trash SPECIAL-USE.
            IMAPFolder systemTrash = mock(IMAPFolder.class);
            when(systemTrash.getName()).thenReturn("Koš");
            when(systemTrash.getFullName()).thenReturn("[Gmail]/Koš");
            when(systemTrash.getUnreadMessageCount()).thenReturn(31);
            when(systemTrash.getType()).thenReturn(Folder.HOLDS_MESSAGES);
            when(systemTrash.getAttributes()).thenReturn(new String[]{"\\Trash"});

            // A user label carrying a system folder's exact name — the name fallback alone
            // would take it for the trash, so only the claim by SPECIAL-USE keeps it out.
            IMAPFolder userLabel = mock(IMAPFolder.class);
            when(userLabel.getName()).thenReturn("Trash");
            when(userLabel.getFullName()).thenReturn("Trash");
            when(userLabel.getUnreadMessageCount()).thenReturn(0);
            when(userLabel.getType()).thenReturn(Folder.HOLDS_MESSAGES);
            when(userLabel.getAttributes()).thenReturn(new String[0]);

            mockFolderListing(systemTrash, userLabel);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).hasSize(2);
            assertThat(result).filteredOn(r -> r.folderRef().equals("[Gmail]/Koš")).singleElement()
                    .extracting(FolderResponse::role).isEqualTo(FolderRole.TRASH);
            assertThat(result).filteredOn(r -> r.folderRef().equals("Trash")).singleElement()
                    .extracting(FolderResponse::role).isEqualTo(FolderRole.USER);
        }

        @Test
        @DisplayName("A user folder whose name only contains a system folder's name stays a user folder")
        void nameContainingARoleWordStaysUser() throws Exception {
            // No SPECIAL-USE and no trash anywhere: the old substring match made
            // "Robinson" the trash ("bin"), where deletes then went and were final.
            Folder robinson = folder("Robinson", "Robinson", 0);
            Folder presentations = folder("Presentations", "Presentations", 0);
            mockFolderListing(robinson, presentations);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).extracting(FolderResponse::role).containsOnly(FolderRole.USER);
        }

        @Test
        @DisplayName("Yahoo's spam folder \"Bulk\" (\\Junk) resolves to JUNK, not NEWSLETTERS")
        void bulkWithJunkAttributeIsJunk() throws Exception {
            IMAPFolder folder = mock(IMAPFolder.class);
            when(folder.getName()).thenReturn("Bulk");
            when(folder.getFullName()).thenReturn("Bulk");
            when(folder.getUnreadMessageCount()).thenReturn(0);
            when(folder.getType()).thenReturn(Folder.HOLDS_MESSAGES);
            when(folder.getAttributes()).thenReturn(new String[]{"\\Junk"});
            mockFolderListing(folder);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).singleElement().extracting(FolderResponse::role).isEqualTo(FolderRole.JUNK);
        }

        @Test
        @DisplayName("\\Noselect containers (e.g. Gmail's '[Gmail]' parent) are filtered out of the listing")
        void noselectContainersAreFiltered() throws Exception {
            // Gmail parent node — \Noselect, advertises HOLDS_FOLDERS only. Real
            // children sit underneath as [Gmail]/All Mail, [Gmail]/Sent Mail, …
            IMAPFolder gmailContainer = mock(IMAPFolder.class);
            when(gmailContainer.getType()).thenReturn(Folder.HOLDS_FOLDERS);

            Folder inbox = folder("INBOX", "INBOX", 0);

            mockFolderListing(gmailContainer, inbox);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).singleElement().extracting(FolderResponse::folderRef).isEqualTo("INBOX");
        }

        @Test
        @DisplayName("Each folder names its parent by the server's delimiter, whichever character that is")
        void parentFollowsTheDelimiter() throws Exception {
            mockFolderListing(nested("Projects", "Projects", '/'), nested("2024", "Projects/2024", '/'),
                    nested("Q1", "Projects/2024/Q1", '/'), nested("Work", "Work", '.'),
                    nested("Projects/2024", "Work.Projects/2024", '.'));

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).extracting(FolderResponse::folderRef, FolderResponse::parentRef).containsExactly(
                    tuple("Projects", null), tuple("Projects/2024", "Projects"),
                    tuple("Projects/2024/Q1", "Projects/2024"), tuple("Work", null),
                    tuple("Work.Projects/2024", "Work"));
        }

        @Test
        @DisplayName("Under a \\Noselect container a folder names the nearest listed ancestor, or none (Gmail's '[Gmail]/Sent Mail')")
        void parentSkipsNoselectContainers() throws Exception {
            IMAPFolder gmailContainer = mock(IMAPFolder.class);
            when(gmailContainer.getType()).thenReturn(Folder.HOLDS_FOLDERS);
            IMAPFolder missingLevel = mock(IMAPFolder.class);
            when(missingLevel.getType()).thenReturn(Folder.HOLDS_FOLDERS);

            mockFolderListing(gmailContainer, nested("Sent Mail", "[Gmail]/Sent Mail", '/'),
                    nested("Projects", "Projects", '/'), missingLevel, nested("Q1", "Projects/2024/Q1", '/'));

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).extracting(FolderResponse::folderRef, FolderResponse::parentRef).containsExactly(
                    tuple("[Gmail]/Sent Mail", null), tuple("Projects", null), tuple("Projects/2024/Q1", "Projects"));
        }

        @Test
        @DisplayName("A subfolder that spells INBOX in another case names the listed INBOX as its parent")
        void inboxParentIsCaseInsensitive() throws Exception {
            mockFolderListing(nested("INBOX", "INBOX", '/'), nested("Clients", "Inbox/Clients", '/'));

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).extracting(FolderResponse::parentRef).containsExactly(null, "INBOX");
        }

        @Test
        @DisplayName("A server without hierarchy (NIL delimiter) lists every folder at the top level")
        void noDelimiterMeansNoParent() throws Exception {
            mockFolderListing(nested("Projects", "Projects", '\0'), nested("Projects/2024", "Projects/2024", '\0'));

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).extracting(FolderResponse::parentRef).containsOnlyNulls();
        }

        @Test
        @DisplayName("A name past the limit is not walked for ancestors and is listed at the top level (B1-27)")
        void overlongNameIsNotWalked() throws Exception {
            String atLimit = "Projects/"
                    + "x".repeat(ImapFolderService.MAX_HIERARCHY_NAME_CHARS - "Projects/".length());
            String pastLimit = atLimit + "x";
            mockFolderListing(nested("Projects", "Projects", '/'), nested("x", atLimit, '/'),
                    nested("x", pastLimit, '/'));

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).extracting(FolderResponse::parentRef).containsExactly(null, "Projects", null);
        }

        @Test
        @DisplayName("An ancestor is looked for a bounded number of levels up, then the folder is top-level (B1-27)")
        void ancestorsAreLookedForABoundedNumberOfLevelsUp() throws Exception {
            // Neither folder has a listed ancestor but "A": one finds it at the last step
            // it is allowed, the other would need one step more.
            String withinReach = "A" + "/b".repeat(ImapFolderService.MAX_HIERARCHY_LEVELS);
            String outOfReach = "A" + "/c".repeat(ImapFolderService.MAX_HIERARCHY_LEVELS + 1);
            mockFolderListing(nested("A", "A", '/'), nested("b", withinReach, '/'), nested("c", outOfReach, '/'));

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).extracting(FolderResponse::parentRef).containsExactly(null, "A", null);
        }

        @Test
        @DisplayName("A name of nothing but delimiters costs the listing no time to speak of (B1-27)")
        void aNameOfDelimitersDoesNotStallTheListing() throws Exception {
            // 400 000 characters took the unbounded walk 5.8 s where this was measured,
            // and four times that for each doubling.
            String delimiters = "x" + "/".repeat(400_000);
            mockFolderListing(nested("x", "x", '/'), nested("", delimiters, '/'));

            List<FolderResponse> result = assertTimeoutPreemptively(Duration.ofSeconds(2),
                    () -> service.getFolders(ACCOUNT_ID));

            assertThat(result).extracting(FolderResponse::parentRef).containsOnlyNulls();
        }

        @Test
        @DisplayName("Name-fallback still applies when no SPECIAL-USE sibling has claimed the role")
        void nameFallbackAppliesWhenRoleUnclaimed() throws Exception {
            // Provider that does not advertise SPECIAL-USE — name fallback must still work.
            Folder trashByName = folder("Smazané", "Smazané", 5);
            mockFolderListing(trashByName);

            List<FolderResponse> result = service.getFolders(ACCOUNT_ID);

            assertThat(result).singleElement().extracting(FolderResponse::role).isEqualTo(FolderRole.TRASH);
        }
    }

    @Nested
    @DisplayName("findFolderNameByRoleOrThrow")
    class FindFolderNameByRoleOrThrow {

        @Test
        @DisplayName("Returns the folder name resolved from the DB without touching IMAP")
        void returnsFolderNameFromDb() {
            when(folderSyncStateRepository.findFolderNamesByRole(ACCOUNT_ID, FolderRole.DRAFTS))
                    .thenReturn(List.of("[Gmail]/Drafts"));

            assertThat(service.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS)).isEqualTo("[Gmail]/Drafts");

            verifyNoInteractions(imapConnectionManager);
        }

        @Test
        @DisplayName("Two folders claiming one role resolve to the first instead of throwing")
        void duplicateRoleResolvesToFirst() {
            // Role detection is not unique — FolderRole.fromNameFallback claims TRASH on
            // both "Koš" and "Recycle bin", and no sync pass retires the stale row. Every
            // read path that only needs to know which folders to skip must survive it.
            when(folderSyncStateRepository.findFolderNamesByRole(ACCOUNT_ID, FolderRole.TRASH))
                    .thenReturn(List.of("Koš", "Recycle bin"));

            assertThat(service.findFolderNameByRole(ACCOUNT_ID, FolderRole.TRASH)).contains("Koš");
            assertThat(service.findFolderNamesByRole(ACCOUNT_ID, FolderRole.TRASH)).containsExactly("Koš",
                    "Recycle bin");
            verifyNoInteractions(imapConnectionManager);
        }

        @Test
        @DisplayName("Throws MailOperationException(FOLDER_ROLE_NOT_FOUND) when the role resolves nowhere")
        void throwsWhenRoleUnresolved() throws Exception {
            when(folderSyncStateRepository.findFolderNamesByRole(ACCOUNT_ID, FolderRole.DRAFTS)).thenReturn(List.of());
            // No folder in the IMAP listing carries the DRAFTS role either.
            mockFolderListing(folder("INBOX", "INBOX", 0));

            assertThatThrownBy(() -> service.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS))
                    .isInstanceOf(MailOperationException.class).extracting(e -> ((MailOperationException) e).getCode())
                    .isEqualTo(ErrorCode.FOLDER_ROLE_NOT_FOUND);
        }

        /**
         * The client shows the message as the server renders it. It used to read
         * "Account 1 has no detectable folder for role DRAFTS." inside the Czech
         * sentence.
         */
        @Test
        @DisplayName("The missing folder is named as the folder list names it, in the reader's language")
        void namesTheMissingFolderInTheReadersLanguage() throws Exception {
            when(folderSyncStateRepository.findFolderNamesByRole(ACCOUNT_ID, FolderRole.DRAFTS)).thenReturn(List.of());
            mockFolderListing(folder("INBOX", "INBOX", 0));
            ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
            messages.setBasename("messages");
            messages.setDefaultEncoding("UTF-8");
            messages.setFallbackToSystemLocale(false);

            MailOperationException ex = catchThrowableOfType(MailOperationException.class,
                    () -> service.findFolderNameByRoleOrThrow(ACCOUNT_ID, FolderRole.DRAFTS));

            assertThat(messages.getMessage(ex.getMessageKey(), ex.getMessageArgs(), Locale.ENGLISH))
                    .isEqualTo("No Drafts folder was found in the account.");
            assertThat(messages.getMessage(ex.getMessageKey(), ex.getMessageArgs(), Locale.forLanguageTag("cs")))
                    .endsWith(" Rozepsané.").doesNotContain("DRAFTS");
        }
    }

    @Nested
    @DisplayName("isRecordedWithRole")
    class IsRecordedWithRole {

        @Test
        @DisplayName("Answers from the local record for the folder asked about, not for any folder of the role")
        void answersForTheFolderAskedAbout() {
            when(folderSyncStateRepository.findFolderNamesByRole(ACCOUNT_ID, FolderRole.JUNK))
                    .thenReturn(List.of("Junk", "Spam"));

            assertThat(service.isRecordedWithRole(ACCOUNT_ID, "Spam", FolderRole.JUNK)).isTrue();
            assertThat(service.isRecordedWithRole(ACCOUNT_ID, "INBOX", FolderRole.JUNK)).isFalse();
        }

        @Test
        @DisplayName("An account with no folder for the role answers false without asking the server")
        void noRecordAnswersFalseWithoutImap() {
            // Asked on every message open: the resolving lookups fall back to an IMAP
            // listing on an empty local answer, and this one must not.
            when(folderSyncStateRepository.findFolderNamesByRole(ACCOUNT_ID, FolderRole.JUNK)).thenReturn(List.of());

            assertThat(service.isRecordedWithRole(ACCOUNT_ID, "INBOX", FolderRole.JUNK)).isFalse();

            verifyNoInteractions(imapConnectionManager);
        }
    }

    private void mockFolderListing(Folder... folders) throws Exception {
        Store store = mock(Store.class);
        Folder defaultFolder = mock(Folder.class);
        when(store.getDefaultFolder()).thenReturn(defaultFolder);
        when(defaultFolder.list("*")).thenReturn(folders);
        when(imapConnectionManager.executeWithLock(eq(ACCOUNT_ID), eq(Lane.INTERACTIVE), any()))
                .thenAnswer(invocation -> {
                    ImapConnectionManager.StoreAction<List<FolderResponse>> action = invocation.getArgument(2);
                    return action.execute(store);
                });
    }

    private static Folder folder(String name, String fullName, int unreadCount) throws MessagingException {
        Folder folder = mock(Folder.class);
        when(folder.getName()).thenReturn(name);
        when(folder.getFullName()).thenReturn(fullName);
        when(folder.getUnreadMessageCount()).thenReturn(unreadCount);
        when(folder.getType()).thenReturn(Folder.HOLDS_MESSAGES);
        return folder;
    }

    private static Folder nested(String name, String fullName, char delimiter) throws MessagingException {
        Folder folder = folder(name, fullName, 0);
        when(folder.getSeparator()).thenReturn(delimiter);
        return folder;
    }
}
