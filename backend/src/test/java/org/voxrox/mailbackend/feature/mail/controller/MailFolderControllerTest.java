package org.voxrox.mailbackend.feature.mail.controller;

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
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.voxrox.mailbackend.core.security.InternalApiKeyProvider;
import org.voxrox.mailbackend.exception.AccountNotFoundException;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderEmptyPreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderRole;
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
}
