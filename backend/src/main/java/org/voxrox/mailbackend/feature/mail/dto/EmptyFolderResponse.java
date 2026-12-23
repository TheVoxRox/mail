package org.voxrox.mailbackend.feature.mail.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What emptying a folder removed (#1078), and the folder's unread count after
 * it, counted on the connection that emptied the folder: a client should show
 * that count rather than ask the folder list again at once, which on Gmail
 * still reads the count from before the emptying.
 */
public record EmptyFolderResponse(
        @Schema(description = "Messages removed from the folder for good. Fewer than the preview counted when a move out of the folder was still waiting for the server, or another client removed some first.", example = "42", requiredMode = Schema.RequiredMode.REQUIRED) int removed,
        @Schema(description = "Unread messages the folder holds after the emptying: mail that arrived after the preview.", example = "0", requiredMode = Schema.RequiredMode.REQUIRED) int unreadCount,
        @Schema(description = "Messages left in the folder because the server refused to move them out of it. The user believes them moved, and the next emptying removes them, so a client has to say so.", example = "0", requiredMode = Schema.RequiredMode.REQUIRED) int refusedLeft) {
}
