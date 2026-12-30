package org.voxrox.mailbackend.core.config.mail;

import java.time.Duration;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration of retry logic for IMAP connect. Applied ONLY to transient
 * network errors (SocketTimeoutException, ConnectException, SSLException
 * without an auth subtype). Authentication failures
 * {@link jakarta.mail.AuthenticationFailedException} are not retried — they
 * have their own one-shot refresh-token path in
 * {@link org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager#executeWithLock}.
 *
 * Defaults target a typical "Wi-Fi blip" duration: 3 attempts, so two waits
 * drawn at random, the first of 0.5 to 1 s and the second of 0.5 to 2 s, for at
 * most 3 s of total delay before the error is propagated.
 */
public record RetryProperties(@Min(1) @Max(10) @DefaultValue("3") int maxAttempts,
        @NotNull @DefaultValue("500ms") Duration initialDelay, @NotNull @DefaultValue("5s") Duration maxDelay,
        @DefaultValue("2.0") double multiplier) {

    public RetryProperties {
        // The retry policy refuses the same values, but does not say which key holds
        // them.
        if (initialDelay.isNegative()) {
            throw new IllegalArgumentException(
                    "mail.client.retry.initial-delay must not be negative, was " + initialDelay);
        }
        if (maxDelay.isZero() || maxDelay.isNegative()) {
            throw new IllegalArgumentException("mail.client.retry.max-delay must be positive, was " + maxDelay);
        }
        // Written so that it refuses NaN too.
        if (!(multiplier >= 1)) {
            throw new IllegalArgumentException("mail.client.retry.multiplier must be at least 1, was " + multiplier);
        }
    }
}
