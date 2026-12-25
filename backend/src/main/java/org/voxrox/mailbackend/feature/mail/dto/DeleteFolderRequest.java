package org.voxrox.mailbackend.feature.mail.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The confirmed request to delete one of the user's own folders (#973), with
 * what its preview reported ({@link FolderDeletePreviewResponse}): nothing is
 * deleted when the folder holds other messages by now.
 */
public record DeleteFolderRequest(
        @Schema(description = "Opaque reference to the folder to delete, obtained from the folder list.", example = "Faktury", requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank(message = "{validation.notBlank}") @Size(max = 255, message = "{validation.size.max}") String folderRef,
        @Schema(description = "messageCount from the preview.", example = "42", requiredMode = Schema.RequiredMode.REQUIRED) @Min(value = 0, message = "{validation.min}") int messageCount,
        @Schema(description = "uidValidity from the preview.", example = "1700000000", requiredMode = Schema.RequiredMode.REQUIRED) @Positive(message = "{validation.positive}") long uidValidity,
        @Schema(description = "uidNext from the preview.", example = "1234", requiredMode = Schema.RequiredMode.REQUIRED) @Positive(message = "{validation.positive}") long uidNext) {
}
