package org.voxrox.mailbackend.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.stream.Stream;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeUtility;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SoftBreakRunInputStreamTest {

    private static Stream<Arguments> encodedTexts() {
        return Stream.of(arguments("a=\n=\n=\nb", "a=\nb"), arguments("a=\r\n=\r\nb", "a=\nb"),
                arguments("a=\r=\rb", "a=\nb"), arguments("a=\nb=\nc", "a=\nb=\nc"), arguments("==\n=\n", "==\n"),
                arguments("a=3D=\n =\n\nb", "a=3D=\n =\n\nb"), arguments("a=\r", "a=\n"), arguments("a=", "a="),
                arguments("", ""));
    }

    @ParameterizedTest
    @MethodSource("encodedTexts")
    @DisplayName("Only a soft line break right after another is left out")
    void reducesARunToOne(String encoded, String expected) throws Exception {
        assertThat(text(reduced(encoded))).isEqualTo(expected);
        assertThat(oneByOne(reduced(encoded))).isEqualTo(expected);
    }

    @Test
    @DisplayName("What a text decodes to does not change, whatever its bytes")
    void decodesToTheSame() throws Exception {
        String[] pieces = {"=", "\r", "\n", "\r\n", "=\r\n", "=\n", " ", "\t", "a", "3", "D", "=3D", "=c5=99", "-"};
        Random random = new Random(1);
        for (int i = 0; i < 20_000; i++) {
            StringBuilder encoded = new StringBuilder();
            for (int length = random.nextInt(14); length > 0; length--) {
                encoded.append(pieces[random.nextInt(pieces.length)]);
            }
            // Angus reads the end of the stream after "=" and CR as a byte of its own.
            String text = encoded.append('.').toString();

            assertThat(text(decoded(reduced(text)))).as(text).isEqualTo(text(decoded(stream(text))));
        }
    }

    private static InputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static InputStream reduced(String text) {
        return new SoftBreakRunInputStream(stream(text));
    }

    private static InputStream decoded(InputStream encoded) throws MessagingException {
        return MimeUtility.decode(encoded, "quoted-printable");
    }

    private static String text(InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
    }

    private static String oneByOne(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        for (int c = in.read(); c != -1; c = in.read()) {
            text.append((char) c);
        }
        return text.toString();
    }
}
