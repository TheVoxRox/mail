package org.voxrox.mailbackend.feature.mail.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;
import org.voxrox.mailbackend.feature.mail.dto.MailRequest.AttachmentRequest;
import org.voxrox.mailbackend.util.StoredText;

/**
 * Input DTO for saving a draft. Unlike {@link MailRequest}, all text fields are
 * optional — the user may save a work-in-progress message without a recipient,
 * subject or body.
 */
public record DraftRequest(@Nullable String to, @Nullable String cc, @Nullable String bcc,
        @Size(max = 500, message = "{validation.mail.subjectTooLong}") @Nullable String subject,
        @Size(max = 10 * 1024 * 1024, message = "{validation.mail.bodyTooLong}") @Nullable String body,
        @Size(max = 500, message = "{validation.mail.tooManyAttachments}") @Nullable List<@Valid AttachmentRequest> attachments,
        @Nullable String inReplyTo, @Nullable String references) {

    /**
     * The subject as {@link MailRequest} keeps it, a blank one as none
     * ({@link StoredText#stripToNull}); the body is saved exactly as written.
     */
    public DraftRequest {
        subject = StoredText.stripToNull(subject);
        if (attachments == null) {
            attachments = List.of();
        }
    }

    /**
     * {@code MailRequest} validation is applied only at the controller layer (via
     * {@code @Valid}), so direct construction with empty fields is legal.
     */
    public MailRequest toMailRequest() {
        // The compact constructor normalizes attachments to an empty list; the
        // re-check only proves it to the static nullability analysis.
        return new MailRequest(to == null ? "" : to, cc, bcc, subject == null ? "" : subject, body == null ? "" : body,
                attachments == null ? List.of() : attachments, inReplyTo, references);
    }
}
