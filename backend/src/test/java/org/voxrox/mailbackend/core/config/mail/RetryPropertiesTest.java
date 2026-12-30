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

class RetryPropertiesTest {

    private static RetryProperties bind(Map<String, Object> properties) {
        return new Binder(new MapConfigurationPropertySource(properties)).bindOrCreate("mail.client.retry",
                RetryProperties.class);
    }

    @ParameterizedTest
    @CsvSource({"initial-delay, -1ms", "max-delay, 0ms", "max-delay, -1s", "multiplier, 0.5", "multiplier, NaN"})
    @DisplayName("A value the retry policy cannot take fails the startup and names its key")
    void impossibleValuesAreRefused(String key, String value) {
        String property = "mail.client.retry." + key;
        assertThatThrownBy(() -> bind(Map.of(property, value))).isInstanceOf(BindException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class).rootCause().hasMessageContaining(property);
    }

    @Test
    @DisplayName("The edge values stay allowed: no wait, and waits that do not grow")
    void edgeValuesBind() {
        RetryProperties retry = bind(
                Map.of("mail.client.retry.initial-delay", "0ms", "mail.client.retry.multiplier", "1"));

        assertThat(retry).isEqualTo(new RetryProperties(3, Duration.ZERO, Duration.ofSeconds(5), 1.0));
    }
}
