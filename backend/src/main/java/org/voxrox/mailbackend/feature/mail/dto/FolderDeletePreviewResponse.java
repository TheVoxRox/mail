package org.voxrox.mailbackend.feature.mail.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What deleting a folder would take with it, as the server reports it before
 * the user confirms (#973). The client names {@code messageCount} in its
 * confirmation and sends it back with the two bounds; a folder that no longer
 * matches them is not deleted.
 */
public record FolderDeletePreviewResponse(
        @Schema(description = "Messages in the folder on the server, which the confirmation names.", example = "42", requiredMode = Schema.RequiredMode.REQUIRED) int messageCount,
        @Schema(description = "The folder's UIDVALIDITY, sent back with the confirmed request.", example = "1700000000", requiredMode = Schema.RequiredMode.REQUIRED) long uidValidity,
        @Schema(description = "The folder's UIDNEXT, sent back with the confirmed request.", example = "1234", requiredMode = Schema.RequiredMode.REQUIRED) long uidNext,
        @Schema(description = "Whether the messages outlive the folder: on Gmail a folder is a label, and its messages stay in All Mail.", requiredMode = Schema.RequiredMode.REQUIRED) boolean messagesKept) {
}
