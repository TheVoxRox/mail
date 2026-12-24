package org.voxrox.mailbackend.feature.mail.controller;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.voxrox.mailbackend.feature.mail.dto.CreateFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.DeleteFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderRequest;
import org.voxrox.mailbackend.feature.mail.dto.EmptyFolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderDeletePreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderEmptyPreviewResponse;
import org.voxrox.mailbackend.feature.mail.dto.FolderResponse;
import org.voxrox.mailbackend.feature.mail.dto.RenameFolderRequest;
import org.voxrox.mailbackend.feature.mail.service.FolderManagementService;
import org.voxrox.mailbackend.feature.mail.service.MailFacade;
import org.voxrox.mailbackend.util.LogCategory;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * REST API for the folders of an account: the listing, which returns the
 * display name, the opaque folderRef and the role
 * (INBOX/SENT/TRASH/DRAFTS/JUNK/ARCHIVE/NEWSLETTERS/USER) and lets the client
 * work with folders independently of the provider, emptying the trash or the
 * junk folder (#1078), and creating, renaming and deleting a folder of the
 * user's own (#973). A folderRef travels as a parameter or in the body rather
 * than in the path, as in {@link MailReadController}, because names such as
 * {@code [Gmail]/Trash} contain a slash.
 */
@Tag(name = "Folders", description = "Account folder listing with folderRef and detected role, emptying the trash or junk folder, and creating, renaming and deleting the user's own folders.")
@RestController
@RequestMapping("/api/v1/accounts/{accountId}/folders")
@Validated
public class MailFolderController {

    private static final Logger log = LoggerFactory.getLogger(MailFolderController.class);

    private final MailFacade mailFacade;
    private final FolderManagementService folderManagement;

    public MailFolderController(MailFacade mailFacade, FolderManagementService folderManagement) {
        this.mailFacade = mailFacade;
        this.folderManagement = folderManagement;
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

    @Operation(summary = "Create a folder", description = "Creates a folder at the top level, or under parentRef, and returns it as the folder list shows it. "
            + "Runs on the mail server before it answers.")
    @ApiResponse(responseCode = "201", description = "The new folder.")
    @ApiResponse(responseCode = "400", description = "The name is blank, too long, taken, or holds a character the server cannot have in it, or the parent cannot hold folders.")
    @ApiResponse(responseCode = "404", description = "No such account, or the parent folder no longer exists on the server.")
    @ApiResponse(responseCode = "409", description = "The mail server refused to create the folder.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public FolderResponse createFolder(@PathVariable @Positive(message = "{validation.positive}") Long accountId,
            @Valid @RequestBody CreateFolderRequest request) {
        log.debug("{} Creating a folder in account {}", LogCategory.API, accountId);
        return folderManagement.create(accountId, request);
    }

    @Operation(summary = "Rename a folder", description = "Gives one of the user's own folders a new name where it stands; the folders below it go with it, and so do their local copies. "
            + "Returns the folder under its new folderRef. A folder with a role cannot be renamed. Runs on the mail server before it answers.")
    @ApiResponse(responseCode = "200", description = "The folder under its new name.")
    @ApiResponse(responseCode = "400", description = "The folder has a role, or the name is blank, too long, taken, or holds a character the server cannot have in it.")
    @ApiResponse(responseCode = "404", description = "No such account, or the folder no longer exists on the server.")
    @ApiResponse(responseCode = "409", description = "The folder is being synced, or the mail server refused; nothing was renamed.")
    @PostMapping("/rename")
    public FolderResponse renameFolder(@PathVariable @Positive(message = "{validation.positive}") Long accountId,
            @Valid @RequestBody RenameFolderRequest request) {
        log.debug("{} Renaming folder {} of account {}", LogCategory.API, request.folderRef(), accountId);
        return folderManagement.rename(accountId, request);
    }

    @Operation(summary = "Preview deleting a folder", description = "Asks the mail server how many messages the folder holds, with its UIDVALIDITY and UIDNEXT, and says whether the messages outlive it. "
            + "The client shows the count in its confirmation and sends all three numbers back to the delete endpoint.")
    @ApiResponse(responseCode = "200", description = "What deleting the folder would take with it.")
    @ApiResponse(responseCode = "400", description = "The folderRef is blank or too long, or the folder has a role or subfolders.")
    @ApiResponse(responseCode = "404", description = "No such account, or the folder no longer exists on the server.")
    @GetMapping("/delete-preview")
    public FolderDeletePreviewResponse previewDeleteFolder(
            @PathVariable @Positive(message = "{validation.positive}") Long accountId,
            @RequestParam @NotBlank(message = "{validation.notBlank}") @Size(max = 255, message = "{validation.size.max}") String folderRef) {
        log.debug("{} Previewing the deletion of folder {} of account {}", LogCategory.API, folderRef, accountId);
        return folderManagement.previewDelete(accountId, folderRef);
    }

    @Operation(summary = "Delete a folder", description = "Deletes one of the user's own folders with every message in it, on the mail server and then locally. "
            + "On Gmail a folder is a label, and its messages stay in All Mail. A folder with a role or with subfolders cannot be deleted.")
    @ApiResponse(responseCode = "204", description = "The folder was deleted.")
    @ApiResponse(responseCode = "400", description = "The body is invalid, or the folder has a role or subfolders.")
    @ApiResponse(responseCode = "404", description = "No such account, or the folder no longer exists on the server.")
    @ApiResponse(responseCode = "409", description = "The folder changed since the preview, is being synced, a move out of it or into it still waits for the server, or the mail server refused; nothing was deleted. With the code FOLDER_HOLDS_REFUSED_MOVES the folder still holds messages the server refused to move out of it, and the detail says how many.")
    @PostMapping("/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFolder(@PathVariable @Positive(message = "{validation.positive}") Long accountId,
            @Valid @RequestBody DeleteFolderRequest request) {
        log.debug("{} Deleting folder {} of account {}", LogCategory.API, request.folderRef(), accountId);
        folderManagement.delete(accountId, request);
    }
}
