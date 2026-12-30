package org.voxrox.mailbackend.core.config;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Duration;

import javax.net.ssl.SSLException;

import jakarta.mail.AuthenticationFailedException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryListener;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryState;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.core.retry.Retryable;
import org.springframework.dao.TransientDataAccessException;
import org.voxrox.mailbackend.core.config.mail.RetryProperties;
import org.voxrox.mailbackend.exception.MailFailureCause;
import org.voxrox.mailbackend.util.LogCategory;

/**
 * Retry configuration for IMAP connect attempts and local database writes, on
 * the retry support of Spring Framework itself.
 *
 * The RetryTemplate is used programmatically in
 * {@link org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager}
 * around {@code store.connect(...)}. Intentionally without {@code @Retryable}
 * annotations: {@code @Retryable} is AOP proxy-based and internal calls
 * (self-invocation in the same class) bypass it. An explicit
 * {@code RetryTemplate.execute()} is more transparent and easy to test.
 *
 * Retryable exceptions — only genuinely transient network errors:
 * {@link SocketTimeoutException}, {@link ConnectException},
 * {@link SSLException}, the generic {@link IOException}.
 * {@link AuthenticationFailedException} explicitly is NOT retryable — it has
 * its own refresh-token path in {@code executeWithLock}; retrying with backoff
 * here would be counterproductive (the token will not heal itself within 4 s).
 * The one exception is the provider's "authenticated but not connected" answer
 * ({@link #isTransientConnectFailure}), which only takes the type.
 */
@Configuration
public class RetryConfig {

    private static final Logger log = LoggerFactory.getLogger(RetryConfig.class);

    @Bean
    public RetryTemplate imapRetryTemplate(MailClientProperties mailClientProperties) {
        RetryProperties retry = mailClientProperties.retry();
        // Jitter prevents concurrent accounts from retrying in the same second after an
        // outage. The policy counts retries, the setting counts attempts.
        RetryTemplate template = new RetryTemplate(
                jitteredBackOff(retry.initialDelay(), retry.multiplier(), retry.maxDelay())
                        .maxRetries(retry.maxAttempts() - 1L).predicate(RetryConfig::isTransientConnectFailure)
                        .build());
        template.setRetryListener(new RetryListener() {
            @Override
            public void beforeRetry(RetryPolicy policy, Retryable<?> connect, RetryState state) {
                log.warn("{} {}: attempt {} after {}", LogCategory.IMAP, connect.getName(), state.getRetryCount() + 1,
                        state.getLastException().getMessage());
            }
        });
        return template;
    }

    /**
     * Whether another attempt can help a connect that failed: the first exception
     * in the cause chain that is one or the other decides, a rejected sign-in
     * against and an {@link IOException} (a timeout, a refused connection and a TLS
     * failure among them) for. Anything else is not retried.
     *
     * <p>
     * One rejected sign-in is: the provider's answer that it accepted the sign-in
     * but could not open the session
     * ({@link MailFailureCause#isSessionNotConnected}). It arrives as an
     * {@link AuthenticationFailedException}, yet no token is at fault and it
     * passes, so a backoff is the cure for it that refreshing the token, and then
     * flagging the account for a new sign-in, is not.
     */
    static boolean isTransientConnectFailure(Throwable failure) {
        if (MailFailureCause.isSessionNotConnected(failure)) {
            return true;
        }
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof AuthenticationFailedException) {
                return false;
            }
            if (cause instanceof IOException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Each wait is drawn at random. What grows, {@code multiplier} times with each
     * wait and to {@code max} at the most, is how long it may be; a later wait can
     * still come out shorter than the one before.
     */
    private static RetryPolicy.Builder jitteredBackOff(Duration initial, double multiplier, Duration max) {
        return RetryPolicy.builder().delay(initial).multiplier(multiplier).maxDelay(max)
                .jitter(Duration.ofMillis((long) (initial.toMillis() * (multiplier - 1))));
    }

    /**
     * Retry for transient SQLite write contention. SQLite permits a single writer
     * at a time; under the Hikari pool a user action can collide with a background
     * sync, or a multi-select trash can fire several DELETEs at once.
     *
     * <p>
     * Most of that contention never reaches here: the JDBC URL sets
     * {@code busy_timeout=5000} (see {@code spring.datasource.url}), so a writer
     * blocked by another writer waits for the lock — up to 5s — instead of failing.
     * A write refused at once because its transaction had read first, which
     * {@code busy_timeout} does <em>not</em> cover, does not reach here either:
     * {@link WriteLockFirstTransactionManager} has a transaction take the write
     * lock before it reads. What is left is the rare {@literal >}5s wait. It
     * surfaces via {@code org.hibernate.community.dialect.SQLiteDialect} as a
     * Hibernate {@code LockAcquisitionException}, which Spring maps to
     * {@link org.springframework.dao.CannotAcquireLockException} (a
     * {@link TransientDataAccessException}), and the retry gives the user's action
     * another turn instead of a 500.
     *
     * <p>
     * The attempt cap is deliberately small: each attempt may itself have already
     * waited up to the 5s {@code busy_timeout}, so a low cap bounds the worst-case
     * user-facing stall.
     *
     * <p>
     * Applied at the (non-transactional) call sites in {@code MailFacade}: each
     * retry re-invokes a {@code @Transactional} write, so a fresh transaction runs
     * after the previous one rolled back. Only {@link TransientDataAccessException}
     * is retried — permanent failures (constraint violations, not-found, ...)
     * propagate immediately.
     */
    @Bean
    public RetryTemplate dbWriteRetryTemplate() {
        // 3 attempts = 2 retries. Kept low because each attempt may already have
        // blocked on busy_timeout; this bounds the worst-case latency of a hammered
        // write. Short, jittered backoff: the lock frees in ms; jitter de-syncs sibling
        // writers (e.g. the DELETEs of a multi-select trash) so they do not all
        // retry into the same contended instant.
        return new RetryTemplate(jitteredBackOff(Duration.ofMillis(25), 2.0, Duration.ofMillis(250)).maxRetries(2)
                .includes(TransientDataAccessException.class).build());
    }
}
