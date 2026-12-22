package org.voxrox.mailbackend.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LogMaskerTest {

    private static final String BOLD_A = "𝐀";
    private static final String BOLD_B = "𝐁";

    @Test
    @DisplayName("An address keeps the first and last character of its local part, one outside the BMP whole")
    void addressKeepsWholeCharacters() {
        assertThat(LogMasker.maskEmail("jan.novak@seznam.cz")).isEqualTo("j***k@seznam.cz");
        assertThat(LogMasker.maskEmail(BOLD_A + "jan" + BOLD_B + "@example.org"))
                .isEqualTo(BOLD_A + "***" + BOLD_B + "@example.org");
        assertThat(LogMasker.maskEmail(BOLD_A + "b@example.org")).isEqualTo(BOLD_A + "***@example.org");
        assertThat(LogMasker.maskEmail(BOLD_A + "@example.org")).isEqualTo(BOLD_A + "***@example.org");
    }

    @Test
    @DisplayName("A recipient field shows its first address masked and only the number of the others")
    void recipientsShowOnlyTheFirstMasked() {
        assertThat(LogMasker.maskRecipients("jan.novak@example.com")).isEqualTo("j***k@example.com");
        assertThat(LogMasker.maskRecipients("jan.novak@example.com, eva.mala@example.org, petr@example.net"))
                .isEqualTo("j***k@example.com +2 more");
        assertThat(LogMasker.maskRecipients("\"Novak, Jan\" <jan.novak@example.com>, Eva <eva.mala@example.org>"))
                .isEqualTo("j***k@example.com +1 more");
        assertThat(LogMasker.maskRecipients(" ")).isEqualTo("[EMPTY]");
        assertThat(LogMasker.maskRecipients("jan.novak@")).isEqualTo("[INVALID]");
    }

    @Test
    @DisplayName("A text with several addresses given to maskEmail shows none of their local parts whole")
    void severalAddressesShowNoLocalPart() {
        assertThat(LogMasker.maskEmail("jan.novak@example.com, eva.mala@example.org")).isEqualTo("j***a@example.org");
    }

    @Test
    @DisplayName("A login without '@' keeps its first and last character, one outside the BMP whole")
    void loginKeepsWholeCharacters() {
        assertThat(LogMasker.maskEmail("jannovak")).isEqualTo("j***k");
        assertThat(LogMasker.maskEmail(BOLD_A + "an" + BOLD_B)).isEqualTo(BOLD_A + "***" + BOLD_B);
        assertThat(LogMasker.maskEmail(BOLD_A + BOLD_B)).isEqualTo("***");
    }
}
