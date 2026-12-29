package org.voxrox.mailbackend.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.stream.Stream;

import jakarta.mail.FolderClosedException;
import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetHeaders;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;

import org.eclipse.angus.mail.util.DecodingException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@link MimePartExtractor#decodedStream} gives what
 * {@link Part#getInputStream()} does, and stands in front of the two decoders
 * of Angus that a sender can exhaust.
 */
class MimePartExtractorDecodedStreamTest {

    /**
     * More than Angus's decoder of quoted-printable can call itself for each of.
     */
    private static final String LONG_RUN = "=\r\n".repeat(200_000);

    private static Stream<Arguments> partsAngusDecodes() {
        return Stream.of(arguments("text/plain", "quoted-printable"), arguments("text/plain", "Quoted-PRINTABLE"),
                arguments("text/plain", " quoted-printable "), arguments(null, "quoted-printable"),
                arguments("application/pdf", "quoted-printable"),
                // A type Angus cannot parse is decoded even where the bare type would not be.
                arguments("message/delivery-status; bad name=x", "quoted-printable"),
                arguments("multipart/report; bad name=x", "quoted-printable"));
    }

    @ParameterizedTest
    @MethodSource("partsAngusDecodes")
    @DisplayName("Every part Angus decodes from quoted-printable is read past a long run of soft line breaks")
    void readsALongRun(@Nullable String type, String encoding) throws Exception {
        assertThat(decoded(part(type, encoding, "a=3Db" + LONG_RUN + "c"))).isEqualTo("a=bc");
    }

    @ParameterizedTest
    @ValueSource(strings = {"multipart/mixed; boundary=b", "message/rfc822", "message/delivery-status"})
    @DisplayName("A part that holds parts keeps its data as it came, whatever encoding it names")
    void leavesAContainerAlone(String type) throws Exception {
        String data = "a=3Db=\r\n=\r\nc";

        assertThat(decoded(part(type, "quoted-printable", data))).isEqualTo(data);
        assertThat(decoded(part(type, "x-uuencode", data))).isEqualTo(data);
    }

    @ParameterizedTest
    @ValueSource(strings = {"quoted-printable", "uuencode", "base64"})
    @DisplayName("A connection lost before the data is an IOException, as from the library")
    void lostConnectionIsAnIoException(String encoding) throws Exception {
        MimeBodyPart lost = new MimeBodyPart(headers("text/plain", encoding), new byte[0]) {
            @Override
            protected InputStream getContentStream() throws MessagingException {
                throw new FolderClosedException(null, "closed");
            }
        };

        assertThatThrownBy(() -> MimePartExtractor.decodedStream(lost)).isInstanceOf(IOException.class);
        assertThatThrownBy(lost::getInputStream).isInstanceOf(IOException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"uuencode", "x-uuencode", "X-UUE"})
    @DisplayName("A uuencoded file is decoded as before, with a long line of text before it")
    void readsUuencode(String encoding) throws Exception {
        byte[] file = new byte[100_000];
        for (int i = 0; i < file.length; i++) {
            file[i] = (byte) (i * 31);
        }
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        encoded.writeBytes(("x".repeat(20_000) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        try (var out = MimeUtility.encode(encoded, "uuencode", "file.bin")) {
            out.write(file);
        }
        MimeBodyPart part = new MimeBodyPart(headers("application/octet-stream", encoding), encoded.toByteArray());

        try (InputStream in = MimePartExtractor.decodedStream(part)) {
            assertThat(in.readAllBytes()).isEqualTo(file);
        }
    }

    /*
     * Angus's decoder reads a "begin" line without looking at its length, and a
     * line of data into a buffer of the 45 bytes a real one has at most.
     */
    @ParameterizedTest
    @ValueSource(strings = {"begin", "begin 64", "begin 644 x\r\n_"})
    @DisplayName("Damaged uuencode is a decoding error, also where the library has an unchecked one")
    void damagedUuencode(String start) throws Exception {
        MimeBodyPart part = part("text/plain", "uuencode", start + "A".repeat(start.endsWith("_") ? 84 : 0) + "\r\n");

        assertThatThrownBy(() -> MimePartExtractor.decodedStream(part).readAllBytes())
                .isInstanceOf(DecodingException.class);
        assertThatThrownBy(() -> MimePartExtractor.decodedStream(part).read()).isInstanceOf(DecodingException.class);
    }

    @Test
    @DisplayName("The error of damaged data holds none of it")
    void damageIsReportedWithoutTheData() throws Exception {
        for (String[] damaged : new String[][]{{"base64", "c2VjcmV0A"}, {"BASE64", "c2VjcmV0=A=="},
                {"uuencode", "begin sec x\r\n"}}) {
            assertThatThrownBy(
                    () -> MimePartExtractor.decodedStream(part("text/plain", damaged[0], damaged[1])).readAllBytes())
                    .isInstanceOf(DecodingException.class).hasNoCause()
                    .hasMessage("Damaged " + damaged[0].toLowerCase(Locale.ROOT));
        }
        try (InputStream in = MimePartExtractor.decodedStream(part("text/plain", "base64", "A"))) {
            assertThatThrownBy(in::read).isInstanceOf(DecodingException.class).hasMessage("Damaged base64");
        }
    }

    @Test
    @DisplayName("A wrong use of the stream is not taken for damaged data")
    void wrongBounds() throws Exception {
        try (InputStream in = MimePartExtractor.decodedStream(part("text/plain", "uuencode", "begin 644 x\r\n"))) {
            assertThatThrownBy(() -> in.read(new byte[1], 0, 2)).isInstanceOf(IndexOutOfBoundsException.class);
        }
    }

    @Test
    @DisplayName("The bound counts a line, whatever ends it, and lets one of exactly its length pass")
    void countsByTheLine() throws Exception {
        String file = "begin 644 x\r#86)C\r`\rend\r";
        String line = "x".repeat(BoundedLineInputStream.MAX_LINE_BYTES);
        for (String end : new String[]{"\r", "\n", "\r\n"}) {
            assertThat(decoded(part("text/plain", "uuencode", (line + end).repeat(3) + file))).isEqualTo("abc");
        }

        assertThatThrownBy(() -> decoded(part("text/plain", "uuencode", line + "x\r" + file)))
                .isInstanceOf(DecodingException.class);
    }

    @Test
    @DisplayName("A part without any type is decoded")
    void readsAPartWithoutAType() throws Exception {
        MimeBodyPart part = new MimeBodyPart(headers(null, "quoted-printable"),
                ("a" + LONG_RUN + "b").getBytes(StandardCharsets.US_ASCII)) {
            @Override
            public @Nullable String getContentType() {
                return null;
            }
        };

        assertThat(decoded(part)).isEqualTo("ab");
    }

    /*
     * Angus keeps a line of uuencode whole before it decodes any of it, so without
     * a bound neither the cap of a body nor the copy to the disk sees anything
     * until the line has ended.
     */
    @ParameterizedTest
    @ValueSource(strings = {"uuencode", "X-UUEncode", "x-uue"})
    @DisplayName("A line of uuencode past any real one is refused early, not kept until it ends")
    void refusesAnOverlongLine(String encoding) throws Exception {
        ByteArrayInputStream encoded = new ByteArrayInputStream(
                ("begin 644 x\r\n" + "A".repeat(20_000_000)).getBytes(StandardCharsets.US_ASCII));
        MimeBodyPart part = new MimeBodyPart(headers("text/plain", encoding), new byte[0]) {
            @Override
            protected InputStream getContentStream() {
                return encoded;
            }
        };

        assertThatThrownBy(() -> MimePartExtractor.decodedStream(part).readAllBytes())
                .isInstanceOf(DecodingException.class);
        assertThat(encoded.available()).as("bytes left unread").isGreaterThan(19_900_000);
    }

    @Test
    @DisplayName("A message is read as a part of one is")
    void readsAMessage() throws Exception {
        String raw = "Content-Type: text/plain\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\na" + LONG_RUN
                + "b";

        assertThat(decoded(
                new MimeMessage((Session) null, new ByteArrayInputStream(raw.getBytes(StandardCharsets.US_ASCII)))))
                .isEqualTo("ab");
    }

    @Test
    @DisplayName("Other encodings are the library's own")
    void leavesOtherEncodings() throws Exception {
        assertThat(decoded(part("text/plain", "base64",
                Base64.getEncoder().encodeToString("abc".getBytes(StandardCharsets.US_ASCII))))).isEqualTo("abc");
        assertThat(decoded(part("text/plain", null, "a=3Db"))).isEqualTo("a=3Db");
        assertThat(decoded(part("text/plain", "8bit", "a=3Db"))).isEqualTo("a=3Db");
    }

    private static InternetHeaders headers(@Nullable String type, @Nullable String encoding) {
        InternetHeaders headers = new InternetHeaders();
        if (type != null) {
            headers.setHeader("Content-Type", type);
        }
        if (encoding != null) {
            headers.setHeader("Content-Transfer-Encoding", encoding);
        }
        return headers;
    }

    private static MimeBodyPart part(@Nullable String type, @Nullable String encoding, String data) throws Exception {
        return new MimeBodyPart(headers(type, encoding), data.getBytes(StandardCharsets.US_ASCII));
    }

    private static String decoded(Part part) throws Exception {
        try (InputStream in = MimePartExtractor.decodedStream(part)) {
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }
}
