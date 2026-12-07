package org.voxrox.mailbackend.feature.mail.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** What emptying a folder removed (#1078). */
public record EmptyFolderResponse(
        @Schema(description = "Messages removed from the folder for good. Fewer than the preview counted when a move out of the folder was still waiting for the server, or another client removed some first.", example = "42", requiredMode = Schema.RequiredMode.REQUIRED) int removed) {
}
