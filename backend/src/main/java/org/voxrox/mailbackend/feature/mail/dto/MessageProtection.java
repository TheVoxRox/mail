package org.voxrox.mailbackend.feature.mail.dto;

/**
 * How a message is wrapped in S/MIME or OpenPGP, read from its MIME structure
 * by {@code MimePartExtractor.protectionOf}. The app verifies no signature and
 * decrypts nothing: this says only what the wrapping is, so the reading pane
 * can say so instead of showing a signature as a file or an encrypted message
 * as an empty one (docs/DECISIONS.md, "Signed mail is labelled, not verified").
 *
 * <p>
 * Stored in {@code message_protection.kind} under these names (V4): renaming a
 * constant orphans the rows that carry the old name.
 */
public enum MessageProtection {
    /**
     * Neither signed nor encrypted, or wrapped in a way the extractor does not
     * recognize.
     */
    NONE,
    /**
     * {@code multipart/signed} whose signature part is
     * {@code application/pkcs7-signature} (RFC 8551, section 3.5.3). The content is
     * readable; the signature part is not listed as an attachment.
     */
    SMIME_SIGNED,
    /**
     * {@code multipart/signed} whose signature part is
     * {@code application/pgp-signature} (RFC 3156, section 5). The content is
     * readable; the signature part is not listed as an attachment.
     */
    OPENPGP_SIGNED,
    /**
     * {@code application/pkcs7-mime} with {@code smime-type} {@code enveloped-data}
     * or {@code authEnveloped-data}: encrypted, the content cannot be shown.
     */
    SMIME_ENCRYPTED,
    /**
     * {@code multipart/encrypted} with the {@code application/pgp-encrypted}
     * protocol (RFC 3156, section 4): encrypted, the content cannot be shown.
     */
    OPENPGP_ENCRYPTED,
    /**
     * {@code application/pkcs7-mime} of any other or no {@code smime-type}: signed
     * with the content inside the signature ({@code signed-data}), compressed, or
     * of a kind the header does not name. The content cannot be shown either way.
     */
    SMIME_OPAQUE;

    /** True when the message carries no content the app can show. */
    public boolean hidesContent() {
        return this == SMIME_ENCRYPTED || this == OPENPGP_ENCRYPTED || this == SMIME_OPAQUE;
    }
}
