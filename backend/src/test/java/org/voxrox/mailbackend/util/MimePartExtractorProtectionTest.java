package org.voxrox.mailbackend.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.voxrox.mailbackend.util.ExtractedBodies.textOf;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.voxrox.mailbackend.feature.mail.dto.AttachmentResponse;
import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;

/**
 * {@link MimePartExtractor#protectionOf} and the signature left out of the
 * attachments, over messages parsed from the wire the way the senders lay them
 * out: Outlook's clear-signed S/MIME (the shape a Czech authority's signed mail
 * takes), Thunderbird's PGP/MIME, both encrypted forms and S/MIME's opaque
 * signing. Parsed rather than built, so the headers are the sender's and not
 * what Jakarta Mail would write.
 */
class MimePartExtractorProtectionTest {

    private static final String HEADERS = """
            From: Jan Novak <jan.novak@example.com>
            To: eva@example.com
            Subject: Signed
            Message-ID: <signed@example.com>
            MIME-Version: 1.0
            """;

    /**
     * Outlook's default: clear-signed, a body with a PDF inside, smime.p7s last.
     */
    private static final String SMIME_SIGNED = HEADERS + """
            Content-Type: multipart/signed; protocol="application/x-pkcs7-signature"; micalg=sha-256; boundary="outer"

            --outer
            Content-Type: multipart/mixed; boundary="inner"

            --inner
            Content-Type: text/plain; charset=utf-8

            Dobry den, posilame smlouvu.
            --inner
            Content-Type: application/pdf; name="smlouva.pdf"
            Content-Disposition: attachment; filename="smlouva.pdf"
            Content-Transfer-Encoding: base64

            JVBERi0xLjQK
            --inner--

            --outer
            Content-Type: application/x-pkcs7-signature; name="smime.p7s"
            Content-Transfer-Encoding: base64
            Content-Disposition: attachment; filename="smime.p7s"

            MIAGCSqGSIb3DQEHAqCAMIACAQEx
            --outer--
            """;

    /** Thunderbird's PGP/MIME signature: plain body, OpenPGP_signature.asc last. */
    private static final String OPENPGP_SIGNED = HEADERS + """
            Content-Type: multipart/signed; micalg=pgp-sha256; protocol="application/pgp-signature"; boundary="sig"

            --sig
            Content-Type: text/plain; charset=utf-8

            Hello.
            --sig
            Content-Type: application/pgp-signature; name="OpenPGP_signature.asc"
            Content-Description: OpenPGP digital signature
            Content-Disposition: attachment; filename="OpenPGP_signature.asc"

            -----BEGIN PGP SIGNATURE-----
            wsB5BAABCAAjFiEE
            -----END PGP SIGNATURE-----
            --sig--
            """;

    private static final String SMIME_ENCRYPTED = HEADERS + """
            Content-Type: application/pkcs7-mime; smime-type=enveloped-data; name="smime.p7m"
            Content-Disposition: attachment; filename="smime.p7m"
            Content-Transfer-Encoding: base64

            MIAGCSqGSIb3DQEHA6CAMIACAQAx
            """;

    private static final String OPENPGP_ENCRYPTED = HEADERS + """
            Content-Type: multipart/encrypted; protocol="application/pgp-encrypted"; boundary="enc"

            --enc
            Content-Type: application/pgp-encrypted
            Content-Description: PGP/MIME version identification

            Version: 1
            --enc
            Content-Type: application/octet-stream; name="encrypted.asc"
            Content-Disposition: inline; filename="encrypted.asc"

            -----BEGIN PGP MESSAGE-----
            hF4DAAAAAAAAAAASAQdA
            -----END PGP MESSAGE-----
            --enc--
            """;

    private static MimeMessage parse(String raw) throws Exception {
        String crlf = raw.replace("\r\n", "\n").replace("\n", "\r\n");
        return new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(crlf.getBytes(StandardCharsets.US_ASCII)));
    }

    private static List<String> fileNames(MimeMessage message) throws Exception {
        return MimePartExtractor.extractAttachmentMetadata(message, "").stream().map(AttachmentResponse::fileName)
                .toList();
    }

    @Test
    @DisplayName("Outlook's clear-signed S/MIME is SMIME_SIGNED, and only the signature leaves the attachments")
    void outlookClearSignedSmime() throws Exception {
        MimeMessage message = parse(SMIME_SIGNED);

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.SMIME_SIGNED);
        assertThat(MimePartExtractor.extractAttachmentMetadata(message, ""))
                .extracting(AttachmentResponse::partPath, AttachmentResponse::fileName)
                .containsExactly(tuple("1.2", "smlouva.pdf"));
        assertThat(MimePartExtractor.hasAttachments(message)).isTrue();
        assertThat(textOf(MimePartExtractor.extractBody(message))).contains("posilame smlouvu");
    }

    @Test
    @DisplayName("The registered S/MIME type is recognized as well as Outlook's x- one")
    void registeredSmimeSignatureType() throws Exception {
        MimeMessage message = parse(SMIME_SIGNED.replace("x-pkcs7-signature", "pkcs7-signature"));

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.SMIME_SIGNED);
        assertThat(fileNames(message)).containsExactly("smlouva.pdf");
    }

    @Test
    @DisplayName("A signed message with nothing attached carries no paperclip")
    void signedMessageWithoutAttachmentsHasNoPaperclip() throws Exception {
        MimeMessage message = parse(OPENPGP_SIGNED);

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.OPENPGP_SIGNED);
        assertThat(MimePartExtractor.extractAttachmentMetadata(message, "")).isEmpty();
        assertThat(MimePartExtractor.hasAttachments(message)).isFalse();
        assertThat(textOf(MimePartExtractor.extractBody(message))).contains("Hello.");
    }

    @Test
    @DisplayName("A multipart/signed whose second part is no known signature stays NONE and lists that part")
    void unknownSignatureTypeIsLeftAlone() throws Exception {
        MimeMessage message = parse(OPENPGP_SIGNED.replace("Content-Type: application/pgp-signature;",
                "Content-Type: application/octet-stream;"));

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.NONE);
        assertThat(fileNames(message)).containsExactly("OpenPGP_signature.asc");
    }

    @Test
    @DisplayName("A signature file attached to an unsigned message stays an attachment")
    void signatureFileInMixedMessageStaysAttachment() throws Exception {
        MimeMessage message = parse(SMIME_SIGNED.replace("multipart/signed;", "multipart/mixed;"));

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.NONE);
        assertThat(fileNames(message)).containsExactly("smlouva.pdf", "smime.p7s");
    }

    @Test
    @DisplayName("A signed message forwarded as an attachment does not make its carrier signed")
    void forwardedSignedMessage() throws Exception {
        String forwarded = HEADERS + """
                Content-Type: multipart/mixed; boundary="fwd"

                --fwd
                Content-Type: text/plain; charset=utf-8

                See below.
                --fwd
                Content-Type: message/rfc822
                Content-Disposition: attachment; filename="signed.eml"

                """ + SMIME_SIGNED + """
                --fwd--
                """;
        MimeMessage message = parse(forwarded);

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.NONE);
        assertThat(fileNames(message)).containsExactly("signed.eml");
    }

    @Test
    @DisplayName("A signed part a mailing list wrapped with its footer leaves the message unlabelled, "
            + "and its signature out of the attachments")
    void signedPartWrappedByMailingList() throws Exception {
        String body = SMIME_SIGNED.substring(HEADERS.length());
        String wrapped = HEADERS + """
                Content-Type: multipart/mixed; boundary="list"

                --list
                """ + body + """
                --list
                Content-Type: text/plain; charset=utf-8

                You are subscribed to the list.
                --list--
                """;
        MimeMessage message = parse(wrapped);

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.NONE);
        assertThat(MimePartExtractor.extractAttachmentMetadata(message, ""))
                .extracting(AttachmentResponse::partPath, AttachmentResponse::fileName)
                .containsExactly(tuple("1.1.2", "smlouva.pdf"));
    }

    @Test
    @DisplayName("S/MIME enveloped data is SMIME_ENCRYPTED, its smime.p7m still listed for saving")
    void smimeEncrypted() throws Exception {
        MimeMessage message = parse(SMIME_ENCRYPTED);

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.SMIME_ENCRYPTED);
        assertThat(MessageProtection.SMIME_ENCRYPTED.hidesContent()).isTrue();
        assertThat(fileNames(message)).containsExactly("smime.p7m");
    }

    @Test
    @DisplayName("S/MIME authenticated enveloped data is SMIME_ENCRYPTED too, whatever the parameter's case")
    void smimeAuthEnveloped() throws Exception {
        MimeMessage message = parse(SMIME_ENCRYPTED.replace("enveloped-data", "AuthEnveloped-Data"));

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.SMIME_ENCRYPTED);
    }

    @Test
    @DisplayName("S/MIME signed data, or no smime-type at all, is SMIME_OPAQUE: the content is inside")
    void smimeOpaque() throws Exception {
        assertThat(MimePartExtractor.protectionOf(parse(SMIME_ENCRYPTED.replace("enveloped-data", "signed-data"))))
                .isEqualTo(MessageProtection.SMIME_OPAQUE);
        assertThat(MimePartExtractor.protectionOf(parse(SMIME_ENCRYPTED
                .replace("application/pkcs7-mime; smime-type=enveloped-data;", "application/x-pkcs7-mime;"))))
                .isEqualTo(MessageProtection.SMIME_OPAQUE);
        assertThat(MessageProtection.SMIME_OPAQUE.hidesContent()).isTrue();
    }

    @Test
    @DisplayName("PGP/MIME encryption is OPENPGP_ENCRYPTED, its encrypted.asc still listed for saving")
    void openpgpEncrypted() throws Exception {
        MimeMessage message = parse(OPENPGP_ENCRYPTED);

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.OPENPGP_ENCRYPTED);
        assertThat(fileNames(message)).containsExactly("encrypted.asc");
    }

    @Test
    @DisplayName("A multipart/encrypted of another protocol is NONE")
    void otherEncryptionProtocolIsNone() throws Exception {
        MimeMessage message = parse(OPENPGP_ENCRYPTED.replace("protocol=\"application/pgp-encrypted\"",
                "protocol=\"application/x-unknown\""));

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.NONE);
    }

    @Test
    @DisplayName("Signed content stays readable and plain messages are NONE")
    void readableProtectionsKeepTheirContent() throws Exception {
        assertThat(MessageProtection.SMIME_SIGNED.hidesContent()).isFalse();
        assertThat(MessageProtection.OPENPGP_SIGNED.hidesContent()).isFalse();
        assertThat(MimePartExtractor.protectionOf(parse(HEADERS + """
                Content-Type: text/plain; charset=utf-8

                Plain.
                """))).isEqualTo(MessageProtection.NONE);
    }

    @Test
    @DisplayName("A Content-Type that does not parse is NONE, not an error")
    void unparsableContentTypeIsNone() throws Exception {
        MimeMessage message = parse(HEADERS + """
                Content-Type: multipart/signed; protocol="application/pkcs7-signature

                body
                """);

        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.NONE);
    }
}
