package org.voxrox.mailbackend.feature.mail.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.voxrox.mailbackend.core.security.InternalApiKeyProvider;
import org.voxrox.mailbackend.exception.AccountNotFoundException;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.feature.mail.dto.CreateFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.DeleteFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderDeletePreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderEmptyPreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
import org.voxrox.mailbackend.feature.mail.dto.RenameFolderRequest;
import org.voxrox.mailbackend.feature.mail.service.FolderManagementService;
import org.voxrox.mailbackend.feature.mail.service.MailFacade;

@WebMvcTest(controllers = MailFolderController.class, excludeAutoConfiguration = {SecurityAutoConfiguration.class,
        OAuth2ClientAutoConfiguration.class, OAuth2ClientWebSecurityAutoConfiguration.class})
@AutoConfigureMockMvc(addFilters = false)
class MailFolderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MailFacade mailFacade;
    @MockitoBean
    private FolderManagementService folderManagement;
    @MockitoBean
    private InternalApiKeyProvider apiKeyProvider;

    @Test
    @DisplayName("GET folders → 200 s listou FolderResponse")
    void listFoldersOk() throws Exception {
        when(mailFacade.getFolders(7L)).thenReturn(List.of(new FolderResponse("Inbox", "INBOX", 3, FolderRole.INBOX),
                new FolderResponse("Sent", "Sent", 0, FolderRole.SENT)));

        mockMvc.perform(get("/api/v1/accounts/7/folders")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[0].folderRef").value("INBOX"))
                .andExpect(jsonPath("$[0].role").value("INBOX")).andExpect(jsonPath("$[0].unreadCount").value(3))
                .andExpect(jsonPath("$[1].role").value("SENT"));
    }

    @Test
    @DisplayName("GET folders — non-existing account -> 404 ACCOUNT_NOT_FOUND")
    void listFoldersAccountNotFound() throws Exception {
        when(mailFacade.getFolders(99L)).thenThrow(new AccountNotFoundException(99L));

        mockMvc.perform(get("/api/v1/accounts/99/folders")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("ACCOUNT_NOT_FOUND"));
    }

    @Test
    @DisplayName("GET folders — non-positive accountId -> 400, facade not called")
    void listFoldersInvalidAccountId() throws Exception {
        mockMvc.perform(get("/api/v1/accounts/0/folders")).andExpect(status().isBadRequest());

        verifyNoInteractions(mailFacade);
    }

    @Test
    @DisplayName("GET empty-preview -> 200 with the server's count and bounds; a folderRef with a slash travels as a parameter")
    void previewEmptyFolderOk() throws Exception {
        when(mailFacade.previewEmptyFolder(7L, "[Gmail]/Trash"))
                .thenReturn(new FolderEmptyPreviewResponse(42, 1_700_000_000L, 1234L));

        mockMvc.perform(get("/api/v1/accounts/7/folders/empty-preview").param("folderRef", "[Gmail]/Trash"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messageCount").value(42))
                .andExpect(jsonPath("$.uidValidity").value(1_700_000_000L))
                .andExpect(jsonPath("$.uidNext").value(1234));
    }

    @Test
    @DisplayName("GET empty-preview with a blank folderRef -> 400, facade not called")
    void previewEmptyFolderBlankRef() throws Exception {
        mockMvc.perform(get("/api/v1/accounts/7/folders/empty-preview").param("folderRef", " "))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(mailFacade);
    }

    @Test
    @DisplayName("POST empty -> 200 with the number removed")
    void emptyFolderOk() throws Exception {
        when(mailFacade.emptyFolder(7L, new EmptyFolderRequest("[Gmail]/Trash", 5L, 1234L)))
                .thenReturn(new EmptyFolderResponse(42, 1, 2));

        mockMvc.perform(post("/api/v1/accounts/7/folders/empty").contentType(MediaType.APPLICATION_JSON)
                .content("{\"folderRef\":\"[Gmail]/Trash\",\"uidValidity\":5,\"uidNext\":1234}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.removed").value(42))
                .andExpect(jsonPath("$.unreadCount").value(1)).andExpect(jsonPath("$.refusedLeft").value(2));
    }

    @Test
    @DisplayName("POST empty with a blank folderRef or a non-positive bound -> 400, facade not called")
    void emptyFolderInvalidBody() throws Exception {
        for (String body : new String[]{"{\"folderRef\":\" \",\"uidValidity\":5,\"uidNext\":1234}",
                "{\"folderRef\":\"Trash\",\"uidValidity\":0,\"uidNext\":1234}",
                "{\"folderRef\":\"Trash\",\"uidValidity\":5,\"uidNext\":-1}",
                "{\"folderRef\":\"Trash\",\"uidValidity\":5}"}) {
            mockMvc.perform(
                    post("/api/v1/accounts/7/folders/empty").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }

        verifyNoInteractions(mailFacade);
    }

    @Test
    @DisplayName("POST folders -> 201 with the new folder; without a parentRef it is a top-level one")
    void createFolderOk() throws Exception {
        when(folderManagement.create(7L, new CreateFolderRequest("Faktury", null)))
                .thenReturn(new FolderResponse("Faktury", "Faktury", 0, FolderRole.USER));

        mockMvc.perform(post("/api/v1/accounts/7/folders").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Faktury\"}")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.folderRef").value("Faktury"));
    }

    @Test
    @DisplayName("POST rename -> 200 with the folder under its new folderRef")
    void renameFolderOk() throws Exception {
        when(folderManagement.rename(7L, new RenameFolderRequest("Work/Old", "New")))
                .thenReturn(new FolderResponse("New", "Work/New", 2, FolderRole.USER, "Work"));

        mockMvc.perform(post("/api/v1/accounts/7/folders/rename").contentType(MediaType.APPLICATION_JSON)
                .content("{\"folderRef\":\"Work/Old\",\"name\":\"New\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.folderRef").value("Work/New")).andExpect(jsonPath("$.parentRef").value("Work"));
    }

    @Test
    @DisplayName("GET delete-preview -> 200 with the count, the bounds and whether the messages outlive the folder")
    void previewDeleteFolderOk() throws Exception {
        when(folderManagement.previewDelete(7L, "Work/Old"))
                .thenReturn(new FolderDeletePreviewResponse(3, 5L, 12L, true));

        mockMvc.perform(get("/api/v1/accounts/7/folders/delete-preview").param("folderRef", "Work/Old"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messageCount").value(3))
                .andExpect(jsonPath("$.uidValidity").value(5)).andExpect(jsonPath("$.uidNext").value(12))
                .andExpect(jsonPath("$.messagesKept").value(true));
    }

    @Test
    @DisplayName("POST delete -> 204, with what the preview reported passed on")
    void deleteFolderOk() throws Exception {
        mockMvc.perform(post("/api/v1/accounts/7/folders/delete").contentType(MediaType.APPLICATION_JSON)
                .content("{\"folderRef\":\"Work/Old\",\"messageCount\":3,\"uidValidity\":5,\"uidNext\":12}"))
                .andExpect(status().isNoContent());

        verify(folderManagement).delete(7L, new DeleteFolderRequest("Work/Old", 3, 5L, 12L));
    }

    @Test
    @DisplayName("A folder the server refuses to change -> 409 with its own code")
    void refusedByServer() throws Exception {
        when(folderManagement.create(7L, new CreateFolderRequest("Faktury", "Work")))
                .thenThrow(new MailOperationException(ErrorCode.FOLDER_REFUSED_BY_SERVER, "NO", HttpStatus.CONFLICT,
                        "error.folder.refusedByServer"));

        mockMvc.perform(post("/api/v1/accounts/7/folders").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Faktury\",\"parentRef\":\"Work\"}")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("FOLDER_REFUSED_BY_SERVER"));
    }

    @Test
    @DisplayName("Creating, renaming, previewing and deleting with an invalid argument -> 400, service not called")
    void folderChangesInvalid() throws Exception {
        String tooLong = "x".repeat(256);
        for (String[] call : new String[][]{{"", "{\"name\":\" \"}"}, {"", "{}"},
                {"", "{\"name\":\"" + tooLong + "\"}"}, {"", "{\"name\":\"a\",\"parentRef\":\"" + tooLong + "\"}"},
                {"/rename", "{\"folderRef\":\" \",\"name\":\"a\"}"}, {"/rename", "{\"folderRef\":\"a\"}"},
                {"/rename", "{\"folderRef\":\"a\",\"name\":\"" + tooLong + "\"}"},
                {"/delete", "{\"folderRef\":\"a\",\"messageCount\":-1,\"uidValidity\":5,\"uidNext\":12}"},
                {"/delete", "{\"folderRef\":\"a\",\"messageCount\":1,\"uidValidity\":0,\"uidNext\":12}"},
                {"/delete", "{\"folderRef\":\"a\",\"messageCount\":1,\"uidValidity\":5}"},
                {"/delete", "{\"folderRef\":\" \",\"messageCount\":1,\"uidValidity\":5,\"uidNext\":12}"}}) {
            mockMvc.perform(post("/api/v1/accounts/7/folders" + call[0]).contentType(MediaType.APPLICATION_JSON)
                    .content(call[1])).andExpect(status().isBadRequest());
        }
        mockMvc.perform(get("/api/v1/accounts/7/folders/delete-preview").param("folderRef", " "))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(folderManagement);
    }
}
