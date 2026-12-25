package org.voxrox.mailbackend.feature.mail.dto;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

public record SyncNotification(String type, Long accountId, String folderName,
        @Schema(description = "Every message the folder's cycle downloaded, a first sync's window and a mirror of Sent included. Zero when the cycle only changed flags or removed messages: the event itself tells the client to reload the folder, whatever the counts.") int newMessagesCount,
        @Schema(description = "The part of newMessagesCount that has just arrived for the user: downloaded above the folder's existing mirror into Inbox or Newsletters, and not moved there by the user in this app. Zero for a first sync; what may be announced outside the app.") int arrivedMessagesCount,
        Instant timestamp) implements SseEvent {
}
