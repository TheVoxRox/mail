package org.voxrox.mailbackend.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLException;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.util.backoff.BackOffExecution;
import org.voxrox.mailbackend.core.config.mail.RetryProperties;

/**
 * Verifies that {@code imapRetryTemplate} retries only the agreed transient
 * exceptions and that {@link AuthenticationFailedException} propagates
 * immediately (it has its own refresh-token path in ImapConnectionManager).
 */
class RetryConfigTest {

    private RetryTemplate template;

    @BeforeEach
    void setUp() {
        // Very short delays so the test runs quickly.
        RetryProperties retry = new RetryProperties(3, Duration.ofMillis(1), Duration.ofMillis(5), 2.0);
        MailClientProperties mailProps = new MailClientProperties(null, null, null, retry);
        template = new RetryConfig().imapRetryTemplate(mailProps);
    }

    @Nested
    @DisplayName("Transient network errors are retried")
    class Transient {

        @Test
        void socketTimeoutJeRetryovanAUspeje() throws Throwable {
            AtomicInteger attempts = new AtomicInteger();
            String result = template.execute(() -> {
                if (attempts.incrementAndGet() < 2) {
                    throw new SocketTimeoutException("boom");
                }
                return "ok";
            });
            assertThat(result).isEqualTo("ok");
            assertThat(attempts.get()).isEqualTo(2);
        }

        @Test
        void connectExceptionJeRetryovan() throws Throwable {
            AtomicInteger attempts = new AtomicInteger();
            template.execute(() -> {
                if (attempts.incrementAndGet() < 2) {
                    throw new ConnectException("refused");
                }
                return null;
            });
            assertThat(attempts.get()).isEqualTo(2);
        }

        @Test
        void sslExceptionJeRetryovan() throws Throwable {
            AtomicInteger attempts = new AtomicInteger();
            template.execute(() -> {
                if (attempts.incrementAndGet() < 2) {
                    throw new SSLException("handshake");
                }
                return null;
            });
            assertThat(attempts.get()).isEqualTo(2);
        }

        @Test
        void obecnaIoExceptionJeRetryovana() throws Throwable {
            AtomicInteger attempts = new AtomicInteger();
            template.execute(() -> {
                if (attempts.incrementAndGet() < 2) {
                    throw new IOException("stream closed");
                }
                return null;
            });
            assertThat(attempts.get()).isEqualTo(2);
        }
    }

    @Nested
    @DisplayName("Auth failures are NOT retried (own refresh-token path)")
    class AuthFailure {

        @Test
        void authenticationFailedExceptionSePropagujeIhned() {
            AtomicInteger attempts = new AtomicInteger();
            assertThatThrownBy(() -> template.execute(() -> {
                attempts.incrementAndGet();
                throw new AuthenticationFailedException("invalid token");
            })).cause().isInstanceOf(AuthenticationFailedException.class);
            assertThat(attempts.get()).as("auth failure must not be retried").isEqualTo(1);
        }

        /*
         * Outlook's answer to a sign-in it accepted when the session behind it could
         * not be opened. It takes the auth failure's type, so it was not retried, and
         * the refresh-token path then flagged the account for a new sign-in.
         */
        @Test
        @DisplayName("Outlook's \"authenticated but not connected\" is retried with a backoff")
        void sessionNotConnectedIsRetried() throws Throwable {
            AtomicInteger attempts = new AtomicInteger();
            String result = template.execute(() -> {
                if (attempts.incrementAndGet() < 2) {
                    throw new AuthenticationFailedException("User is authenticated but not connected.");
                }
                return "connected";
            });
            assertThat(result).isEqualTo("connected");
            assertThat(attempts.get()).isEqualTo(2);
        }

        @Test
        @DisplayName("A lasting \"authenticated but not connected\" ends after the attempts, as itself")
        void lastingSessionNotConnectedEndsAfterTheAttempts() {
            AtomicInteger attempts = new AtomicInteger();
            assertThatThrownBy(() -> template.execute(() -> {
                attempts.incrementAndGet();
                throw new AuthenticationFailedException("User is authenticated but not connected.");
            })).cause().isInstanceOf(AuthenticationFailedException.class).hasMessageContaining("not connected");
            assertThat(attempts.get()).as("3 attempts per RetryProperties").isEqualTo(3);
        }
    }

    @Nested
    @DisplayName("Max attempts exhaustion")
    class MaxAttempts {

        @Test
        void poVycerpaniPokusuSePropagujePosledniChyba() {
            AtomicInteger attempts = new AtomicInteger();
            assertThatThrownBy(() -> template.execute(() -> {
                attempts.incrementAndGet();
                throw new SocketTimeoutException("persistent");
            })).cause().isInstanceOf(SocketTimeoutException.class).hasMessageContaining("persistent");
            assertThat(attempts.get()).as("3 attempts per RetryProperties").isEqualTo(3);
        }
    }

    @Nested
    @DisplayName("The first exception in the cause chain that says anything decides")
    class CauseChain {

        @Test
        @DisplayName("An I/O error Angus wrapped is retried, a plain mail failure is not")
        void wrappedIoError() {
            assertThat(RetryConfig
                    .isTransientConnectFailure(new MessagingException("connect", new ConnectException("refused"))))
                    .isTrue();
            assertThat(RetryConfig.isTransientConnectFailure(new MessagingException("bad response"))).isFalse();
            assertThat(RetryConfig.isTransientConnectFailure(new IllegalStateException("bug"))).isFalse();
        }

        @Test
        @DisplayName("A rejected sign-in is not retried for the I/O error behind it")
        void rejectedSignInOverIoError() {
            AuthenticationFailedException rejected = new AuthenticationFailedException("no");
            rejected.setNextException(new IOException("closed"));

            assertThat(RetryConfig.isTransientConnectFailure(rejected)).isFalse();
            assertThat(RetryConfig.isTransientConnectFailure(new MessagingException("connect", rejected))).isFalse();
        }
    }

    @Test
    @DisplayName("One attempt configured is one attempt made")
    void oneAttempt() {
        RetryProperties once = new RetryProperties(1, Duration.ofMillis(1), Duration.ofMillis(5), 2.0);
        RetryTemplate single = new RetryConfig().imapRetryTemplate(new MailClientProperties(null, null, null, once));
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> single.execute(() -> {
            attempts.incrementAndGet();
            throw new SocketTimeoutException("boom");
        })).cause().isInstanceOf(SocketTimeoutException.class);
        assertThat(attempts.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Each wait is drawn at random from the configured delay up, and the longest it may be doubles")
    void waits() {
        RetryProperties production = new RetryProperties(3, Duration.ofMillis(500), Duration.ofSeconds(5), 2.0);
        RetryPolicy policy = new RetryConfig().imapRetryTemplate(new MailClientProperties(null, null, null, production))
                .getRetryPolicy();

        Set<Long> firstWaits = new HashSet<>();
        Set<Long> secondWaits = new HashSet<>();
        for (int run = 0; run < 200; run++) {
            BackOffExecution waits = policy.getBackOff().start();
            long first = waits.nextBackOff();
            assertThat(first).isBetween(500L, 1000L);
            firstWaits.add(first);
            long second = waits.nextBackOff();
            assertThat(second).isBetween(500L, 2000L);
            secondWaits.add(second);
            assertThat(waits.nextBackOff()).isEqualTo(BackOffExecution.STOP);
        }
        assertThat(firstWaits).as("accounts must not retry in step").hasSizeGreaterThan(1);
        assertThat(secondWaits).as("the second wait may be longer than any first one").anyMatch(wait -> wait > 1000);
    }

    @Test
    @DisplayName("No wait is longer than the configured longest delay")
    void longestWait() {
        RetryProperties capped = new RetryProperties(5, Duration.ofMillis(500), Duration.ofMillis(800), 2.0);
        RetryPolicy policy = new RetryConfig().imapRetryTemplate(new MailClientProperties(null, null, null, capped))
                .getRetryPolicy();

        for (int run = 0; run < 200; run++) {
            BackOffExecution waits = policy.getBackOff().start();
            for (int wait = 0; wait < 4; wait++) {
                assertThat(waits.nextBackOff()).isBetween(500L, 800L);
            }
        }
    }

    @Nested
    @DisplayName("Local database writes")
    class DbWrite {

        private final RetryTemplate dbWrite = new RetryConfig().dbWriteRetryTemplate();

        @Test
        @DisplayName("A lock another writer holds is waited for, three attempts in all, and then surfaces as itself")
        void lockedDatabase() {
            AtomicInteger attempts = new AtomicInteger();
            Runnable write = () -> {
                attempts.incrementAndGet();
                throw new CannotAcquireLockException("SQLITE_BUSY");
            };

            assertThatThrownBy(() -> dbWrite.invoke(write)).isInstanceOf(CannotAcquireLockException.class);
            assertThat(attempts.get()).isEqualTo(3);
        }

        @Test
        @DisplayName("A failure that would repeat is not retried")
        void permanentFailure() {
            AtomicInteger attempts = new AtomicInteger();
            Runnable write = () -> {
                attempts.incrementAndGet();
                throw new DataIntegrityViolationException("constraint");
            };

            assertThatThrownBy(() -> dbWrite.invoke(write)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(attempts.get()).isEqualTo(1);
        }
    }
}
