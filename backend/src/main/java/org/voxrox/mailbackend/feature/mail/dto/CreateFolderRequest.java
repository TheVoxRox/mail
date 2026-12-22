package org.voxrox.mailbackend.feature.mail.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A new folder (#973). The name is what the user typed, not a path: a name with
 * the server's hierarchy delimiter in it is refused, and where the folder goes
 * is said by {@code parentRef}.
 */
public record CreateFolderRequest(
        @Schema(description = "Name of the new folder, without its parents.", example = "Faktury", requiredMode = Schema.RequiredMode.REQUIRED) @NotBlank(message = "{validation.notBlank}") @Size(max = 255, message = "{validation.size.max}") String name,
        @Schema(nullable = true, description = "folderRef of the folder the new one goes under; null or absent for a top-level folder.") @Size(max = 255, message = "{validation.size.max}") @Nullable String parentRef) {
}
