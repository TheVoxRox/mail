package org.voxrox.mailbackend.feature.mail.controller;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderEmptyPreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.service.MailFacade;
import org.voxrox.mailbackend.util.LogCategory;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * REST API for the folders of an account: the listing, which returns the
 * display name, the opaque folderRef and the role
 * (INBOX/SENT/TRASH/DRAFTS/JUNK/ARCHIVE/NEWSLETTERS/USER) and lets the client
 * work with folders independently of the provider, and emptying the trash or
 * the junk folder (#1078). The folderRef of the two emptying endpoints travels
 * as a parameter or in the body rather than in the path, as in
 * {@link MailReadController}, because names such as {@code [Gmail]/Trash}
 * contain a slash.
 */
@Tag(name = "Folders", description = "Account folder listing with folderRef and detected role, and emptying the trash or junk folder.")
@RestController
@RequestMapping("/api/v1/accounts/{accountId}/folders")
@Validated
public class MailFolderController {

    private static final Logger log = LoggerFactory.getLogger(MailFolderController.class);

    private final MailFacade mailFacade;

    public MailFolderController(MailFacade mailFacade) {
        this.mailFacade = mailFacade;
    }

    @Operation(summary = "List account folders", description = "Returns folders with display name, folderRef and detected role (INBOX/SENT/TRASH/DRAFTS/JUNK/ARCHIVE/NEWSLETTERS/USER).")
    @GetMapping
    public List<FolderResponse> listFolders(@PathVariable @Positive(message = "{validation.positive}") Long accountId) {
        log.debug("{} Listing folders for account {}", LogCategory.API, accountId);
        return mailFacade.getFolders(accountId);
    }

    @Operation(summary = "Preview emptying a folder", description = "Asks the mail server how many messages the trash or junk folder holds, with its UIDVALIDITY and UIDNEXT. "
            + "The client shows the count in its confirmation and sends the two bounds back to the empty endpoint, "
            + "which then removes only what the folder held at this point. Only a folder with the TRASH or JUNK role can be emptied.")
    @ApiResponse(responseCode = "200", description = "The folder's message count and bounds on the server.")
    @ApiResponse(responseCode = "400", description = "The folderRef is blank or too long, or the folder is neither the trash nor the junk folder.")
    @ApiResponse(responseCode = "404", description = "No such account, or the folder no longer exists on the server.")
    @GetMapping("/empty-preview")
    public FolderEmptyPreviewResponse previewEmptyFolder(
            @PathVariable @Positive(message = "{validation.positive}") Long accountId,
            @RequestParam @NotBlank(message = "{validation.notBlank}") @Size(max = 255, message = "{validation.size.max}") String folderRef) {
        log.debug("{} Previewing the emptying of folder {} of account {}", LogCategory.API, folderRef, accountId);
        return mailFacade.previewEmptyFolder(accountId, folderRef);
    }

    @Operation(summary = "Empty the trash or junk folder", description = "Deletes for good every message the folder held when its preview was taken: "
            + "those with a UID below the preview's uidNext. Mail that arrived since stays. Runs on the mail server before "
            + "it answers, and the folder's local copies go with it. Deleting from the junk folder does not move to the trash.")
    @ApiResponse(responseCode = "200", description = "The folder was emptied; the number of messages removed.")
    @ApiResponse(responseCode = "400", description = "The body is invalid, or the folder is neither the trash nor the junk folder.")
    @ApiResponse(responseCode = "404", description = "No such account, or the folder no longer exists on the server.")
    @ApiResponse(responseCode = "409", description = "The folder's UIDVALIDITY changed since the preview, so its UIDs name other messages; nothing was removed.")
    @PostMapping("/empty")
    public EmptyFolderResponse emptyFolder(@PathVariable @Positive(message = "{validation.positive}") Long accountId,
            @Valid @RequestBody EmptyFolderRequest request) {
        log.debug("{} Emptying folder {} of account {}", LogCategory.API, request.folderRef(), accountId);
        return mailFacade.emptyFolder(accountId, request);
    }
}
