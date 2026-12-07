package org.voxrox.mailbackend.feature.mail.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What emptying a folder would remove, as the server reports it before the user
 * confirms (#1078). The client shows {@code messageCount} in its confirmation
 * and sends {@code uidValidity} and {@code uidNext} back with the confirmed
 * request, which then removes only the messages that were in the folder at this
 * point: mail arriving in between keeps a UID at or above {@code uidNext}.
 */
public record FolderEmptyPreviewResponse(
        @Schema(description = "Messages in the folder on the server, which the confirmation names.", example = "42", requiredMode = Schema.RequiredMode.REQUIRED) int messageCount,
        @Schema(description = "The folder's UIDVALIDITY, sent back with the confirmed request.", example = "1700000000", requiredMode = Schema.RequiredMode.REQUIRED) long uidValidity,
        @Schema(description = "The folder's UIDNEXT, sent back with the confirmed request: emptying removes only UIDs below it.", example = "1234", requiredMode = Schema.RequiredMode.REQUIRED) long uidNext) {
}
