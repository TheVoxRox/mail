package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.voxrox.mailbackend.util.HtmlSanitizer;

import module java.base;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@link HtmlPlainText} over the vectors {@code mailHtmlToPlainText} in
 * {@code frontend/src/lib/mail/content-sanitizer.ts} runs too, each on the
 * message as it was written and on the body the app stores of it.
 */
class HtmlPlainTextTest {

    static Stream<Arguments> sharedVectors() throws IOException {
        JsonNode file;
        try (InputStream in = HtmlPlainTextTest.class.getResourceAsStream("/text/html-to-text-vectors.json")) {
            file = new ObjectMapper().readTree(Objects.requireNonNull(in, "html-to-text-vectors.json"));
        }
        List<Arguments> vectors = new ArrayList<>();
        for (JsonNode vector : file.get("vectors")) {
            vectors.add(Arguments.of(vector.get("why").asString(), vector.get("message").asString(),
                    vector.get("stored").asString(), vector.get("text").asString()));
        }
        return vectors.stream();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sharedVectors")
    @DisplayName("Every shared vector comes out as the frontend's flattening makes it")
    void sharedVectors(String why, String message, String stored, String text) {
        assertThat(HtmlSanitizer.sanitize(message)).as("the stored body").isEqualTo(stored);
        assertThat(HtmlPlainText.of(stored)).as("of the stored body").isEqualTo(text);
        assertThat(HtmlPlainText.of(message)).as("of the message as written").isEqualTo(text);
    }

    @Test
    @DisplayName("Two texts of one message, each as it is stored, have an empty line between them")
    void severalTexts() {
        assertThat(HtmlPlainText.of(HtmlSanitizer.escapePlainText("Before.\r\nStill before.") + "<br>"
                + HtmlSanitizer.sanitize("<p>After.</p>"))).isEqualTo("Before.\nStill before.\n\nAfter.");
    }

    @Test
    @DisplayName("A lone carriage return ends a line of preformatted text, as in a browser")
    void loneCarriageReturn() {
        assertThat(HtmlPlainText.of(HtmlSanitizer.escapePlainText("One\rTwo\r\nThree"))).isEqualTo("One\nTwo\nThree");
    }

    @Test
    @DisplayName("Scripts and styles are not text")
    void scriptsAndStyles() {
        assertThat(HtmlPlainText.of("a<style>p{}</style><script>x()</script>b")).isEqualTo("ab");
    }

    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("A long run of blanks is flattened in linear time")
    void longRunOfBlanks() {
        String blanks = " ".repeat(1_000_000);

        assertThat(HtmlPlainText.of("a" + blanks + "b")).isEqualTo("a b");
        assertThat(HtmlPlainText.of("<pre>a" + blanks + "b</pre>")).hasSize(1_000_002);
    }

    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("Blocks nested thousands deep are flattened without running out of stack")
    void deepNesting() {
        assertThat(HtmlPlainText.of("<div>".repeat(50_000) + "a" + "</div>".repeat(50_000) + "b")).isEqualTo("a\nb");
    }
}
