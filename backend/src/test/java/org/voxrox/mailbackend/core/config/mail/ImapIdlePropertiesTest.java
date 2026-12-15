package org.voxrox.mailbackend.core.config.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.util.unit.DataSize;

/**
 * The Inbox watch's settings (#971) as Spring binds them, and the values that
 * fail the startup rather than run a watch that cannot work.
 */
class ImapIdlePropertiesTest {

    private static ImapIdleProperties bind(Map<String, Object> properties) {
        return new Binder(new MapConfigurationPropertySource(properties)).bindOrCreate("mail.client.imap.idle",
                ImapIdleProperties.class);
    }

    @Test
    @DisplayName("Unset, the watch is on, re-issued every nine minutes, reconnected from 30 s up to 15 min, kept to 4 MB")
    void theDefaults() {
        ImapIdleProperties idle = bind(Map.of());

        assertThat(idle.enabled()).isTrue();
        assertThat(idle.reissueInterval()).isEqualTo(Duration.ofMinutes(9));
        assertThat(idle.checkInterval()).isEqualTo(Duration.ofSeconds(30));
        assertThat(idle.debounce()).isEqualTo(Duration.ofSeconds(2));
        assertThat(idle.reconnectDelay()).isEqualTo(Duration.ofSeconds(30));
        assertThat(idle.reconnectMaxDelay()).isEqualTo(Duration.ofMinutes(15));
        assertThat(idle.openFolderBudget()).isEqualTo(DataSize.ofMegabytes(4));
    }

    @Test
    @DisplayName("The switch turns the watch off, and a debounce of zero is allowed")
    void theSwitchAndAZeroDebounce() {
        ImapIdleProperties idle = bind(
                Map.of("mail.client.imap.idle.enabled", "false", "mail.client.imap.idle.debounce", "0s"));

        assertThat(idle.enabled()).isFalse();
        assertThat(idle.debounce()).isZero();
    }

    @ParameterizedTest(name = "{0}={1}")
    @DisplayName("A value the watch cannot work with fails the startup, naming the property")
    @CsvSource({"reissue-interval, 0s", "reissue-interval, 30m", "check-interval, 0s", "debounce, -1s",
            "reconnect-delay, 0s",
            // Shorter than the 30 s reconnect delay it is the ceiling of.
            "reconnect-max-delay, 10s", "open-folder-budget, 0B"})
    void aValueThatCannotWorkIsRefused(String key, String value) {
        assertThatThrownBy(() -> bind(Map.of("mail.client.imap.idle." + key, value))).isInstanceOf(BindException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class).rootCause()
                .hasMessageContaining("mail.client.imap.idle." + key);
    }
}
