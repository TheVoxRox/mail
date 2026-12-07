package org.voxrox.mailbackend.feature.mail.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The confirmed request to empty the trash or the junk folder (#1078), with the
 * bounds its preview reported ({@link FolderEmptyPreviewResponse}): only
 * messages with a UID below {@code uidNext} are removed, and nothing at all
 * when the folder's UIDVALIDITY is no longer {@code uidValidity}.
 */
public record EmptyFolderRequest(
        @Schema(description = "Opaque reference to the folder to empty, obtained from the folder list.", example = "[Gmail]/Trash", requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank(message = "{validation.notBlank}") @Size(max = 255, message = "{validation.size.max}") String folderRef,
        @Schema(description = "uidValidity from the preview.", example = "1700000000", requiredMode = Schema.RequiredMode.REQUIRED) @Positive(message = "{validation.positive}") long uidValidity,
        @Schema(description = "uidNext from the preview.", example = "1234", requiredMode = Schema.RequiredMode.REQUIRED) @Positive(message = "{validation.positive}") long uidNext) {
}
