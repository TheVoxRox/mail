package org.voxrox.mailbackend.feature.mail.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A new name for one of the user's own folders (#973); it stays where it is.
 */
public record RenameFolderRequest(
        @Schema(description = "Opaque reference to the folder to rename, obtained from the folder list.", example = "Faktury", requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank(message = "{validation.notBlank}") @Size(max = 255, message = "{validation.size.max}") String folderRef,
        @Schema(description = "The new name, without the folder's parents.", example = "Faktury 2026", requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank(message = "{validation.notBlank}") @Size(max = 255, message = "{validation.size.max}") String name) {
}
