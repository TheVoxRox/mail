package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.*;

import java.lang.reflect.Field;
import java.net.ConnectException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.AEADBadTagException;
import javax.net.ssl.SSLSocketFactory;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.Provider;
import jakarta.mail.Session;
import jakarta.mail.Store;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.util.unit.DataSize;
import org.voxrox.mailbackend.core.config.MailClientProperties;
import org.voxrox.mailbackend.core.config.RetryConfig;
import org.voxrox.mailbackend.core.config.mail.ImapIdleProperties;
import org.voxrox.mailbackend.core.config.mail.ImapProperties;
import org.voxrox.mailbackend.core.config.mail.RetryProperties;
import org.voxrox.mailbackend.core.metrics.MailMetrics;
import org.voxrox.mailbackend.core.security.CryptoOperationException;
import org.voxrox.mailbackend.exception.CredentialsUnreadableException;
import org.voxrox.mailbackend.exception.ErrorCode;
import org.voxrox.mailbackend.exception.MailAuthenticationException;
import org.voxrox.mailbackend.exception.MailConnectionException;
import org.voxrox.mailbackend.exception.MailFailureCause;
import org.voxrox.mailbackend.exception.MailOperationException;
import org.voxrox.mailbackend.feature.account.AccountLastError;
import org.voxrox.mailbackend.feature.account.AccountLastErrorCode;
import org.voxrox.mailbackend.feature.account.dto.AccountConnectionDetails;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.event.AccountRequiresReauthEvent;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountConnectionDetailsService;
import org.voxrox.mailbackend.feature.auth.dto.AuthType;
import org.voxrox.mailbackend.feature.auth.service.GoogleTokenService;
import org.voxrox.mailbackend.feature.auth.service.OAuth2TokenService;
import org.voxrox.mailbackend.feature.auth.service.OAuth2TokenServiceRegistry;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.ConnectionKey;
import org.voxrox.mailbackend.feature.mail.service.ImapConnectionManager.Lane;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Unit tests for {@link ImapConnectionManager}.
 *
 * Constructing a new {@link Store} via {@code Session.getStore()} is JavaMail
 * static, so for paths that would actually create a new store we use a Mockito
 * spy and stub {@link ImapConnectionManager#getConnectedStore(Long, Lane)}.
 * Cached stores are injected directly into the internal {@code connectionPool}
 * via reflection.
 *
 * <p>
 * Tests that predate the lane split use {@link Lane#BACKGROUND}, which is the
 * behaviour they were written against — one connection, one lock, no
 * degradation. Lane-specific behaviour has its own nested class.
 */
@ExtendWith(MockitoExtension.class)
class ImapConnectionManagerTest {

    /**
     * The open-folder budget configured here; not the default, so a session that
     * lacks it reads the default back and fails the assertion, rather than passing
     * it (IMAP/SMTP audit B1-14, from the pass over 1.49).
     */
    private static final DataSize OPEN_FOLDER_BUDGET = DataSize.ofMegabytes(48);

    /** The account budget configured here, for the same reason: not the default. */
    private static final DataSize ACCOUNT_BUDGET = DataSize.ofMegabytes(72);

    @Mock
    private AccountConnectionDetailsService connectionDetailsService;
    @Mock
    private AccountRepository accountRepository;
    @Mock
    private OAuth2TokenServiceRegistry oauth2TokenServiceRegistry;
    @Mock
    private OAuth2TokenService oauth2TokenService;
    @Mock
    private MailClientProperties mailProps;
    private final ImapIdleProperties idleProps = new ImapIdleProperties(true, Duration.ofMinutes(9),
            Duration.ofSeconds(30), Duration.ofSeconds(2), Duration.ofSeconds(30), Duration.ofMinutes(15),
            DataSize.ofMegabytes(4));
    @Mock
    private RetryTemplate imapRetryTemplate;
    @Mock
    private MailMetrics mailMetrics;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private MailTlsContext tls;
    /**
     * The shared context's factory: a mock, so a session handed the JDK's default
     * factory, or a factory of its own, fails the identity check below.
     */
    private final SSLSocketFactory socketFactory = mock(SSLSocketFactory.class);

    private ImapConnectionManager manager;
    private static final Long ACCOUNT_ID = 42L;
    /**
     * How long the background-lane holder keeps its connection in the concurrency
     * test. Only an upper bound so a failing run cannot hang the suite — the test
     * releases the holder itself and never waits this long when it passes.
     */
    private static final int HOLD_TIMEOUT_SECONDS = 5;

    @BeforeEach
    void setUp() {
        lenient().when(tls.socketFactory()).thenReturn(socketFactory);
        manager = new ImapConnectionManager(connectionDetailsService, accountRepository, oauth2TokenServiceRegistry,
                mailProps, idleProps, imapRetryTemplate, mailMetrics, eventPublisher, tls);
    }

    @SuppressWarnings("unchecked")
    private Map<ConnectionKey, Store> pool() throws Exception {
        Field f = ImapConnectionManager.class.getDeclaredField("connectionPool");
        f.setAccessible(true);
        return (Map<ConnectionKey, Store>) f.get(manager);
    }

    @SuppressWarnings("unchecked")
    private Map<ConnectionKey, ?> locks() throws Exception {
        Field f = ImapConnectionManager.class.getDeclaredField("accountLocks");
        f.setAccessible(true);
        return (Map<ConnectionKey, ?>) f.get(manager);
    }

    @SuppressWarnings("unchecked")
    private Map<Long, Instant> cooldown() throws Exception {
        Field f = ImapConnectionManager.class.getDeclaredField("interactiveLaneCooldown");
        f.setAccessible(true);
        return (Map<Long, Instant>) f.get(manager);
    }

    private static ConnectionKey key(Lane lane) {
        return new ConnectionKey(ACCOUNT_ID, lane);
    }

    private Store aliveStore() throws MessagingException {
        Store store = mock(Store.class);
        when(store.isConnected()).thenReturn(true);
        return store;
    }

    private void stubInteractiveRetryAfter(Duration retryAfter) {
        when(mailProps.imap()).thenReturn(
                new ImapProperties(993, Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofSeconds(60), "imaps",
                        "imap", Duration.ofSeconds(1), retryAfter, OPEN_FOLDER_BUDGET, ACCOUNT_BUDGET));
    }

    @Nested
    @DisplayName("executeWithLock")
    class ExecuteWithLock {

        @Test
        @DisplayName("Happy path — the action runs against the cached, alive store")
        void happyPath() throws Exception {
            Store store = aliveStore();
            pool().put(key(Lane.BACKGROUND), store);

            String result = manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, s -> {
                assertThat(s).isSameAs(store);
                return "ok";
            });

            assertThat(result).isEqualTo("ok");
            verifyNoInteractions(oauth2TokenServiceRegistry, oauth2TokenService);
        }

        @Test
        @DisplayName("An account flagged for reauth is refused before connecting, and the error names it")
        void reauthAccountIsRefusedByEmail() {
            when(accountRepository.findEmailIfRequiresReauth(ACCOUNT_ID)).thenReturn(Optional.of("user@example.com"));

            assertThatThrownBy(() -> manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> "unreachable"))
                    .isInstanceOf(MailOperationException.class).extracting("code", "messageKey", "messageArgs")
                    .containsExactly(ErrorCode.MAIL_ACCOUNT_REQUIRES_REAUTH, "error.mail.accountRequiresReauth",
                            new Object[]{"user@example.com"});

            verifyNoInteractions(connectionDetailsService, oauth2TokenServiceRegistry);
        }

        @Test
        @DisplayName("A token sealed with another key -> the OAuth2 account is flagged for a new sign-in")
        void unreadableTokenFlagsTheAccount() {
            CredentialsUnreadableException unreadable = unreadable(new AEADBadTagException("tag mismatch"));
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenThrow(unreadable);
            AccountEntity account = new AccountEntity();
            account.setOauth2Provider(GoogleTokenService.PROVIDER_NAME);
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));

            assertThatThrownBy(() -> manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> "unreachable"))
                    .isSameAs(unreadable);

            verify(accountRepository).updateRequiresReauth(ACCOUNT_ID, true);
            verify(accountRepository).updateLastError(eq(ACCOUNT_ID),
                    argThat((AccountLastError err) -> "CREDENTIALS_UNREADABLE"
                            .equals(err.args().get(AccountLastErrorCode.CAUSE))),
                    any());
            verify(eventPublisher).publishEvent(new AccountRequiresReauthEvent(ACCOUNT_ID));
        }

        @Test
        @DisplayName("A password sealed with another key is told, and the account is not flagged: nothing would lower it")
        void unreadablePasswordDoesNotFlagTheAccount() {
            CredentialsUnreadableException unreadable = unreadable(new AEADBadTagException("tag mismatch"));
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenThrow(unreadable);
            when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(new AccountEntity()));

            assertThatThrownBy(() -> manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> "unreachable"))
                    .isSameAs(unreadable);

            verify(accountRepository, never()).updateRequiresReauth(any(), anyBoolean());
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("Any other failure to decrypt may pass, so it flags nothing")
        void otherDecryptFailureFlagsNothing() {
            CredentialsUnreadableException unreadable = unreadable(new IllegalStateException("provider"));
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenThrow(unreadable);
            AccountEntity account = new AccountEntity();
            account.setOauth2Provider(GoogleTokenService.PROVIDER_NAME);
            // Lenient: the account is not even looked up, and would be flagged if it were.
            lenient().when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));

            assertThatThrownBy(() -> manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> "unreachable"))
                    .isSameAs(unreadable);

            verify(accountRepository, never()).updateRequiresReauth(any(), anyBoolean());
            verifyNoInteractions(eventPublisher);
        }

        private CredentialsUnreadableException unreadable(Exception cause) {
            return new CredentialsUnreadableException("user@example.com", new CryptoOperationException("no", cause));
        }

        @Test
        @DisplayName("Auth fail -> invalidate token -> retry with a freshly connected store succeeds")
        void authFailRetries() throws Exception {
            // A plain mock is enough here: the spy bypasses getConnectedStore, the one
            // place that asks a pooled store whether it is alive.
            Store first = mock(Store.class);
            Store second = mock(Store.class);

            ImapConnectionManager spy = spy(manager);
            // First getConnectedStore returns "first", the second (after invalidate+remove)
            // returns "second".
            doReturn(first).doReturn(second).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            pool().put(key(Lane.BACKGROUND), first);

            // The auth-retry path (invalidateOauthTokenIfPresent) calls
            // connectionDetailsService.getImapConnectionDetails and resolves the matching
            // OAuth2TokenService from the registry based on authType/provider.
            AccountConnectionDetails details = oauth2Details(GoogleTokenService.PROVIDER_NAME);
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(details);
            when(oauth2TokenServiceRegistry.resolve(GoogleTokenService.PROVIDER_NAME)).thenReturn(oauth2TokenService);

            int[] calls = {0};
            String result = spy.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, s -> {
                calls[0]++;
                if (calls[0] == 1) {
                    assertThat(s).isSameAs(first);
                    throw new AuthenticationFailedException("token expired");
                }
                assertThat(s).isSameAs(second);
                return "recovered";
            });

            assertThat(result).isEqualTo("recovered");
            assertThat(calls[0]).isEqualTo(2);
            verify(oauth2TokenService).invalidate(ACCOUNT_ID);
            // The first store was removed from the pool and close was called.
            verify(first).close();
            // Metric: auth refresh counter incremented exactly once.
            verify(mailMetrics).incrementImapAuthRefresh();
        }

        @Test
        @DisplayName("Repeated OAuth2 auth fail -> account marked for reauth and returns MAIL_AUTHENTICATION_FAILED")
        void doubleAuthFailWraps() throws Exception {
            Store first = mock(Store.class);
            Store second = mock(Store.class);

            ImapConnectionManager spy = spy(manager);
            doReturn(first).doReturn(second).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            pool().put(key(Lane.BACKGROUND), first);

            AccountConnectionDetails details = oauth2Details(GoogleTokenService.PROVIDER_NAME);
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(details);
            when(oauth2TokenServiceRegistry.resolve(GoogleTokenService.PROVIDER_NAME)).thenReturn(oauth2TokenService);

            assertThatThrownBy(() -> spy.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> {
                throw new AuthenticationFailedException("still bad");
            })).isInstanceOf(MailOperationException.class).hasMessageContaining("denied IMAP access")
                    .satisfies(ex -> assertThat(((MailOperationException) ex).getCode())
                            .isEqualTo(ErrorCode.MAIL_OAUTH2_IMAP_ACCESS_DENIED));

            verify(oauth2TokenService).invalidate(ACCOUNT_ID);
            verify(accountRepository).updateRequiresReauth(ACCOUNT_ID, true);
            verify(accountRepository).updateLastError(eq(ACCOUNT_ID),
                    argThat((AccountLastError err) -> err.code() == AccountLastErrorCode.OAUTH2_IMAP_ACCESS_DENIED
                            && err.fallbackMessage().contains("denied IMAP access")),
                    any());
            /*
             * The account is now outside findByActiveTrueAndRequiresReauthFalse and
             * requireUsableAccount rejects it everywhere else, so both lanes' Stores would
             * sit in the pool until the process ends. Announced rather than closed here:
             * this runs under the lane lock, and closing takes both lanes.
             */
            verify(eventPublisher).publishEvent(new AccountRequiresReauthEvent(ACCOUNT_ID));
        }

        @Test
        @DisplayName("PASSWORD account: repeated auth fail -> MailAuthenticationException without an English cause and without accountId in the text")
        void doubleAuthFailPasswordReturnsLocalized() throws Exception {
            Store first = mock(Store.class);
            Store second = mock(Store.class);

            ImapConnectionManager spy = spy(manager);
            doReturn(first).doReturn(second).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            pool().put(key(Lane.BACKGROUND), first);

            // PASSWORD account -> invalidateOauthTokenIfPresent skips the token registry
            // (no-op); persistentAuthenticationFailure proceeds outside the OAuth2 branch
            // and returns a localized MailAuthenticationException.
            AccountConnectionDetails details = passwordDetails();
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(details);

            assertThatThrownBy(() -> spy.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> {
                throw new AuthenticationFailedException("[AUTHENTICATIONFAILED] Incorrect authentication data");
            })).isInstanceOf(MailAuthenticationException.class).satisfies(ex -> {
                MailAuthenticationException mae = (MailAuthenticationException) ex;
                assertThat(mae.getCode()).isEqualTo(ErrorCode.MAIL_AUTHENTICATION_FAILED);
                assertThat(mae.getMessageKey()).isEqualTo("error.mail.authenticationFailed");
                // No English leak from the raw IMAP response.
                assertThat(mae.getMessage()).doesNotContain("AUTHENTICATIONFAILED");
                assertThat(mae.getMessage()).doesNotContain("Incorrect authentication");
                // No internal accountId in user-facing text.
                assertThat(mae.getMessage()).doesNotContain(String.valueOf(ACCOUNT_ID));
                assertThat(mae.getMessage()).doesNotContain("after token refresh");
            });

            // PASSWORD account: no OAuth token invalidate and no requires_reauth flip.
            verifyNoInteractions(oauth2TokenServiceRegistry, oauth2TokenService);
            verify(accountRepository, never()).updateRequiresReauth(eq(ACCOUNT_ID), anyBoolean());
            // And therefore nothing to announce: the account stays syncable, so its
            // connections stay in the pool where the next cycle will reuse them.
            verifyNoInteractions(eventPublisher);
        }

        /*
         * Outlook's answer to a sign-in it accepted when the session behind it could
         * not be opened. On 2026-11-29 an outlook.com account met it twice within a
         * second, the refresh between them succeeded, and the account was flagged for a
         * new sign-in that could not help.
         */
        @Test
        @DisplayName("Outlook's \"authenticated but not connected\" is a connection failure: no token refresh, no new sign-in")
        void sessionNotConnectedDoesNotFlagTheAccount() throws Exception {
            Store store = mock(Store.class);
            ImapConnectionManager spy = spy(manager);
            doReturn(store).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            pool().put(key(Lane.BACKGROUND), store);

            assertThatThrownBy(() -> spy.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> {
                throw new AuthenticationFailedException("User is authenticated but not connected.");
            })).isInstanceOf(MailConnectionException.class).extracting("messageKey", "messageArgs")
                    .containsExactly("error.mail.connectionFailed", new Object[]{MailFailureCause.CONNECTION});

            verifyNoInteractions(oauth2TokenServiceRegistry, oauth2TokenService, eventPublisher);
            verify(mailMetrics, never()).incrementImapAuthRefresh();
            verify(accountRepository, never()).updateRequiresReauth(anyLong(), anyBoolean());
            verify(accountRepository, never()).updateLastError(anyLong(), any(), any());
            // The session the provider did not open is not handed out again.
            verify(store).close();
            assertThat(pool()).doesNotContainKey(key(Lane.BACKGROUND));
        }

        @Test
        @DisplayName("\"Authenticated but not connected\" after a refreshed token does not flag the account either")
        void sessionNotConnectedAfterARefreshDoesNotFlagTheAccount() throws Exception {
            Store first = mock(Store.class);
            Store second = mock(Store.class);
            ImapConnectionManager spy = spy(manager);
            doReturn(first).doReturn(second).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            pool().put(key(Lane.BACKGROUND), first);

            AccountConnectionDetails details = oauth2Details(GoogleTokenService.PROVIDER_NAME);
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(details);
            when(oauth2TokenServiceRegistry.resolve(GoogleTokenService.PROVIDER_NAME)).thenReturn(oauth2TokenService);

            int[] calls = {0};
            assertThatThrownBy(() -> spy.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> {
                if (++calls[0] == 1) {
                    throw new AuthenticationFailedException("token expired");
                }
                throw new AuthenticationFailedException("User is authenticated but not connected.");
            })).isInstanceOf(MailConnectionException.class);

            // The expired token was refreshed, as before; the second answer is not about
            // it.
            verify(oauth2TokenService).invalidate(ACCOUNT_ID);
            verify(accountRepository, never()).updateRequiresReauth(anyLong(), anyBoolean());
            verify(accountRepository, never()).updateLastError(anyLong(), any(), any());
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("MessagingException is wrapped in MailConnectionException")
        void wrapsMessagingException() throws Exception {
            pool().put(key(Lane.BACKGROUND), aliveStore());

            assertThatThrownBy(() -> manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> {
                throw new MessagingException("boom");
            })).isInstanceOf(MailConnectionException.class).hasMessageContaining("Critical IMAP error")
                    .hasMessageContaining(String.valueOf(ACCOUNT_ID));
        }

        @Test
        @DisplayName("IOException is wrapped in MailConnectionException")
        void wrapsIoException() throws Exception {
            pool().put(key(Lane.BACKGROUND), aliveStore());

            assertThatThrownBy(() -> manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> {
                throw new java.io.IOException("network down");
            })).isInstanceOf(MailConnectionException.class).cause().hasMessageContaining("network down");
        }
    }

    @Nested
    @DisplayName("Lanes")
    class Lanes {

        @Test
        @DisplayName("Each lane runs the action against its own store")
        void lanesUseSeparateStores() throws Exception {
            Store background = aliveStore();
            Store interactive = aliveStore();
            pool().put(key(Lane.BACKGROUND), background);
            pool().put(key(Lane.INTERACTIVE), interactive);

            Store seenByBackground = manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, s -> s);
            Store seenByInteractive = manager.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, s -> s);

            assertThat(seenByBackground).isSameAs(background);
            assertThat(seenByInteractive).isSameAs(interactive);
        }

        @Test
        @DisplayName("An interactive action runs while a background action holds its lane — the point of the split")
        void interactiveDoesNotQueueBehindBackground() throws Exception {
            pool().put(key(Lane.BACKGROUND), aliveStore());
            pool().put(key(Lane.INTERACTIVE), aliveStore());

            CountDownLatch backgroundHoldsLock = new CountDownLatch(1);
            CountDownLatch releaseBackground = new CountDownLatch(1);
            Thread holder = new Thread(() -> manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> {
                backgroundHoldsLock.countDown();
                try {
                    // Stands in for a folder cycle: holds its connection until the
                    // test lets go, which before the split meant the read below could
                    // not start.
                    releaseBackground.await(HOLD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }), "background-lane-holder");
            holder.setDaemon(true);
            holder.start();
            assertThat(backgroundHoldsLock.await(HOLD_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            /*
             * The read runs on its own thread and the assertion is on whether it FINISHED,
             * not on what it returned. Calling it inline would still pass on a shared lock
             * — it would simply block until the holder timed out and then succeed, turning
             * a real regression into a slow green test. Which is what the first version of
             * this test did.
             */
            CountDownLatch interactiveFinished = new CountDownLatch(1);
            String[] seen = new String[1];
            Thread reader = new Thread(() -> {
                seen[0] = manager.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, _ -> "read through");
                interactiveFinished.countDown();
            }, "interactive-lane-reader");
            reader.setDaemon(true);
            reader.start();

            boolean finishedWhileBackgroundHeld = interactiveFinished.await(2, TimeUnit.SECONDS);
            releaseBackground.countDown();
            holder.join(HOLD_TIMEOUT_SECONDS * 1000);
            reader.join(HOLD_TIMEOUT_SECONDS * 1000);

            assertThat(finishedWhileBackgroundHeld)
                    .as("interactive action must complete while the background lane is still held").isTrue();
            assertThat(seen[0]).isEqualTo("read through");
        }

        @Test
        @DisplayName("A failed interactive connect runs the action on the background lane instead")
        void failedInteractiveConnectDegrades() throws Exception {
            Store background = mock(Store.class);
            ImapConnectionManager spy = spy(manager);
            doThrow(new MessagingException("Maximum number of connections from user+IP exceeded")).when(spy)
                    .getConnectedStore(ACCOUNT_ID, Lane.INTERACTIVE);
            doReturn(background).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            stubInteractiveRetryAfter(Duration.ofMinutes(5));

            Store used = spy.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, s -> s);

            assertThat(used).isSameAs(background);
            verify(mailMetrics).incrementImapLaneFallback();
        }

        @Test
        @DisplayName("After a failed interactive connect the lane is skipped until the cooldown expires")
        void cooldownStopsRepeatedInteractiveConnects() throws Exception {
            Store background = mock(Store.class);
            ImapConnectionManager spy = spy(manager);
            doThrow(new MessagingException("Maximum number of connections from user+IP exceeded")).when(spy)
                    .getConnectedStore(ACCOUNT_ID, Lane.INTERACTIVE);
            doReturn(background).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            stubInteractiveRetryAfter(Duration.ofMinutes(5));

            spy.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, s -> s);
            Store secondCall = spy.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, s -> s);

            assertThat(secondCall).isSameAs(background);
            // The second call must not pay another connect attempt: a failing connect
            // costs connectionTimeout plus the retry template's attempts, and paying
            // that per message opened would make a degraded lane worse than none.
            verify(spy, times(1)).getConnectedStore(ACCOUNT_ID, Lane.INTERACTIVE);
            verify(mailMetrics, times(1)).incrementImapLaneFallback();
        }

        @Test
        @DisplayName("During the cooldown the interactive lock is not even taken")
        void cooldownDoesNotQueueOnTheInteractiveLock() throws Exception {
            pool().put(key(Lane.BACKGROUND), aliveStore());
            pool().put(key(Lane.INTERACTIVE), aliveStore());

            CountDownLatch interactiveHeld = new CountDownLatch(1);
            CountDownLatch releaseInteractive = new CountDownLatch(1);
            Thread holder = new Thread(() -> manager.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, _ -> {
                interactiveHeld.countDown();
                try {
                    releaseInteractive.await(HOLD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }), "interactive-lane-holder");
            holder.setDaemon(true);
            holder.start();
            assertThat(interactiveHeld.await(HOLD_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            /*
             * The holder starts BEFORE the cooldown is written, or it would resolve its own
             * lane to BACKGROUND and occupy the wrong lock — which is what the first
             * version of this test did, and it failed for that reason rather than for the
             * one it was written to catch.
             */
            cooldown().put(ACCOUNT_ID, Instant.now().plusSeconds(300));

            /*
             * The holder is here only to occupy the interactive lock: a request that
             * resolved its lane inside the connect step would queue behind it, find the
             * cooldown, throw and release — serializing every degraded request on a lock
             * that guards nothing.
             */
            CountDownLatch degradedFinished = new CountDownLatch(1);
            Thread degraded = new Thread(() -> {
                manager.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, _ -> null);
                degradedFinished.countDown();
            }, "degraded-request");
            degraded.setDaemon(true);
            degraded.start();

            boolean finishedWhileInteractiveHeld = degradedFinished.await(2, TimeUnit.SECONDS);
            releaseInteractive.countDown();
            holder.join(HOLD_TIMEOUT_SECONDS * 1000);
            degraded.join(HOLD_TIMEOUT_SECONDS * 1000);

            assertThat(finishedWhileInteractiveHeld).as("a request in cooldown must go straight to the background lane")
                    .isTrue();
        }

        @Test
        @DisplayName("The skip variant spends the caller's timeout once, not once per lane")
        void skipVariantDoesNotDoubleTheTimeout() throws Exception {
            pool().put(key(Lane.BACKGROUND), aliveStore());
            cooldown().put(ACCOUNT_ID, Instant.now().plusSeconds(300));

            CountDownLatch backgroundHeld = new CountDownLatch(1);
            CountDownLatch releaseBackground = new CountDownLatch(1);
            Thread holder = new Thread(() -> manager.executeWithLock(ACCOUNT_ID, Lane.BACKGROUND, _ -> {
                backgroundHeld.countDown();
                try {
                    releaseBackground.await(HOLD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }), "background-lane-holder");
            holder.setDaemon(true);
            holder.start();
            assertThat(backgroundHeld.await(HOLD_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            try {
                long startedAt = System.nanoTime();
                Optional<Store> result = manager.executeWithLockOrSkip(ACCOUNT_ID, Lane.INTERACTIVE,
                        Duration.ofMillis(300), s -> s);
                Duration waited = Duration.ofNanos(System.nanoTime() - startedAt);

                assertThat(result).isEmpty();
                // The timeout is the promise the caller relies on (the role lookup passes
                // 1 s so a read cannot sit longer). Handing a fresh copy of it to the
                // fallback would let one call wait twice.
                assertThat(waited).isLessThan(Duration.ofMillis(600));
            } finally {
                releaseBackground.countDown();
                holder.join(HOLD_TIMEOUT_SECONDS * 1000);
            }
        }

        @Test
        @DisplayName("An expired cooldown lets the interactive lane be tried again")
        void expiredCooldownRetriesInteractive() throws Exception {
            Store interactive = mock(Store.class);
            ImapConnectionManager spy = spy(manager);
            doReturn(interactive).when(spy).getConnectedStore(ACCOUNT_ID, Lane.INTERACTIVE);
            cooldown().put(ACCOUNT_ID, Instant.now().minusSeconds(1));

            Store used = spy.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, s -> s);

            assertThat(used).isSameAs(interactive);
            assertThat(cooldown()).doesNotContainKey(ACCOUNT_ID);
            verify(mailMetrics, never()).incrementImapLaneFallback();
        }

        @Test
        @DisplayName("An auth failure on the interactive lane refreshes the token; it does not degrade")
        void authFailureDoesNotDegrade() throws Exception {
            Store first = mock(Store.class);
            Store second = mock(Store.class);

            ImapConnectionManager spy = spy(manager);
            doReturn(first).doReturn(second).when(spy).getConnectedStore(ACCOUNT_ID, Lane.INTERACTIVE);
            pool().put(key(Lane.INTERACTIVE), first);

            AccountConnectionDetails details = oauth2Details(GoogleTokenService.PROVIDER_NAME);
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(details);
            when(oauth2TokenServiceRegistry.resolve(GoogleTokenService.PROVIDER_NAME)).thenReturn(oauth2TokenService);

            int[] calls = {0};
            String result = spy.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, _ -> {
                if (++calls[0] == 1) {
                    throw new AuthenticationFailedException("token expired");
                }
                return "recovered on the same lane";
            });

            assertThat(result).isEqualTo("recovered on the same lane");
            // Credentials belong to the account, not to a connection — the background
            // lane would fail identically, so degrading would only hide the refresh.
            verify(spy, never()).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            verify(mailMetrics, never()).incrementImapLaneFallback();
            verify(mailMetrics).incrementImapAuthRefresh();
        }

        @Test
        @DisplayName("An interactive session the provider did not open runs the action on the background lane instead")
        void sessionNotConnectedOnTheInteractiveLaneDegrades() throws Exception {
            Store background = mock(Store.class);
            ImapConnectionManager spy = spy(manager);
            doThrow(new AuthenticationFailedException("User is authenticated but not connected.")).when(spy)
                    .getConnectedStore(ACCOUNT_ID, Lane.INTERACTIVE);
            doReturn(background).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            stubInteractiveRetryAfter(Duration.ofMinutes(5));

            Store used = spy.executeWithLock(ACCOUNT_ID, Lane.INTERACTIVE, s -> s);

            // The sign-in was accepted; a second session beside the background lane's is
            // what failed, which is what the degradation is for.
            assertThat(used).isSameAs(background);
            verify(mailMetrics).incrementImapLaneFallback();
            verify(mailMetrics, never()).incrementImapAuthRefresh();
            verifyNoInteractions(oauth2TokenServiceRegistry);
        }

        @Test
        @DisplayName("executeWithLockOrSkip degrades too, keeping its timeout semantics")
        void skipVariantDegrades() throws Exception {
            Store background = mock(Store.class);
            ImapConnectionManager spy = spy(manager);
            doThrow(new MessagingException("connection limit")).when(spy).getConnectedStore(ACCOUNT_ID,
                    Lane.INTERACTIVE);
            doReturn(background).when(spy).getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);
            stubInteractiveRetryAfter(Duration.ofMinutes(5));

            Optional<Store> used = spy.executeWithLockOrSkip(ACCOUNT_ID, Lane.INTERACTIVE, Duration.ofSeconds(1),
                    s -> s);

            assertThat(used).containsSame(background);
            verify(mailMetrics).incrementImapLaneFallback();
        }
    }

    @Nested
    @DisplayName("removeConnection / purgeAccount")
    class Cleanup {

        @Test
        @DisplayName("removeConnection closes the store and removes it from the pool")
        void removesAndCloses() throws Exception {
            Store store = mock(Store.class);
            pool().put(key(Lane.BACKGROUND), store);

            manager.removeConnection(ACCOUNT_ID);

            assertThat(pool()).doesNotContainKey(key(Lane.BACKGROUND));
            verify(store).close();
        }

        @Test
        @DisplayName("removeConnection closes both lanes, not just the one that failed")
        void removesBothLanes() throws Exception {
            Store background = mock(Store.class);
            Store interactive = mock(Store.class);
            pool().put(key(Lane.BACKGROUND), background);
            pool().put(key(Lane.INTERACTIVE), interactive);

            manager.removeConnection(ACCOUNT_ID);

            // Every caller is reacting to something that invalidates the account's
            // sessions as a whole (deleted, re-authenticated, network dropped);
            // leaving one lane's socket behind keeps the half-open connection this
            // method exists to clear.
            assertThat(pool()).isEmpty();
            verify(background).close();
            verify(interactive).close();
        }

        @Test
        @DisplayName("purgeAccount clears the interactive-lane cooldown so a re-added account starts clean")
        void purgeClearsCooldown() throws Exception {
            cooldown().put(ACCOUNT_ID, Instant.now().plusSeconds(300));

            manager.purgeAccount(ACCOUNT_ID);

            assertThat(cooldown()).doesNotContainKey(ACCOUNT_ID);
        }

        @Test
        @DisplayName("removeConnection is no-op when the pool has nothing for the account")
        void removeNonExistentIsNoop() throws Exception {
            manager.removeConnection(ACCOUNT_ID);
            assertThat(pool()).isEmpty();
        }

        @Test
        @DisplayName("removeConnection swallows exceptions from Store.close()")
        void swallowsCloseException() throws Exception {
            Store store = mock(Store.class);
            doThrow(new MessagingException("close failed")).when(store).close();
            pool().put(key(Lane.BACKGROUND), store);

            // Must not propagate — cleanup must proceed even for broken stores.
            manager.removeConnection(ACCOUNT_ID);

            assertThat(pool()).doesNotContainKey(key(Lane.BACKGROUND));
        }

        @Test
        @DisplayName("shutdown closes all active connections and clears the pool and locks")
        void shutdownClosesAll() throws Exception {
            Store a = mock(Store.class);
            Store b = mock(Store.class);
            when(a.isConnected()).thenReturn(true);
            when(b.isConnected()).thenReturn(true);
            pool().put(new ConnectionKey(1L, Lane.BACKGROUND), a);
            pool().put(new ConnectionKey(2L, Lane.BACKGROUND), b);

            manager.shutdown();

            assertThat(pool()).isEmpty();
            assertThat(locks()).isEmpty();
            verify(a).close();
            verify(b).close();
        }

        @Test
        @DisplayName("shutdown swallows exceptions from individual store.close() and completes cleanup")
        void shutdownSwallowsCloseExceptions() throws Exception {
            Store broken = mock(Store.class);
            when(broken.isConnected()).thenReturn(true);
            doThrow(new MessagingException("close boom")).when(broken).close();
            pool().put(key(Lane.BACKGROUND), broken);

            manager.shutdown();

            assertThat(pool()).isEmpty();
        }

        @Test
        @DisplayName("purgeAccount removes the store but keeps the lock record")
        void purgeRemovesStoreButKeepsLock() throws Exception {
            Store store = mock(Store.class);
            pool().put(key(Lane.BACKGROUND), store);
            // removeConnection creates a lock record for the given account.
            manager.removeConnection(ACCOUNT_ID);
            assertThat(locks()).containsKey(key(Lane.BACKGROUND));

            pool().put(key(Lane.BACKGROUND), store);

            manager.purgeAccount(ACCOUNT_ID);

            assertThat(pool()).doesNotContainKey(key(Lane.BACKGROUND));
            // The lock must survive the purge: removing it while another thread
            // is parked on it would let a third thread mint a fresh lock via
            // computeIfAbsent and enter the critical section concurrently.
            assertThat(locks()).containsKey(key(Lane.BACKGROUND));
        }
    }

    @Nested
    @DisplayName("getConnectedStore")
    class GetConnectedStore {

        @Test
        @DisplayName("Returns the cached store if it is alive (isConnected succeeds)")
        void returnsCached() throws Exception {
            Store store = aliveStore();
            pool().put(key(Lane.BACKGROUND), store);

            Store returned = manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND);

            assertThat(returned).isSameAs(store);
            verify(store).isConnected();
            verifyNoInteractions(connectionDetailsService);
        }

        @Test
        @DisplayName("Dead store leads to close + reconnect attempt (triggers connectionDetailsService)")
        void deadStoreTriggersReconnect() throws Exception {
            Store dead = mock(Store.class);
            when(dead.isConnected()).thenReturn(false);
            pool().put(key(Lane.BACKGROUND), dead);

            // We cannot stub Session.getStore(); it is enough to verify the reconnect
            // path is triggered — connectionDetailsService is the first thing it asks.
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID))
                    .thenThrow(new RuntimeException("reconnect attempted"));

            assertThatThrownBy(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND))
                    .hasMessageContaining("reconnect attempted");

            // The dead store was closed before the reconnect attempt.
            verify(dead).close();
        }
    }

    @Nested
    @DisplayName("OAuth2 SSL guard")
    class OAuth2SslGuard {

        @Test
        @DisplayName("OAuth2 account without SSL -> MailConnectionException (defense-in-depth)")
        void oauth2WithoutSslThrows() throws Exception {
            // A dead store in the pool forces the reconnect path that goes through
            // createNewConnectedStore.
            Store dead = mock(Store.class);
            when(dead.isConnected()).thenReturn(false);
            pool().put(key(Lane.BACKGROUND), dead);

            AccountConnectionDetails plaintext = new AccountConnectionDetails("user@gmail.com", "imap.gmail.com", 143,
                    /* useSsl */ false, "user@gmail.com", "refresh-token", AuthType.OAUTH2,
                    GoogleTokenService.PROVIDER_NAME);
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(plaintext);

            assertThatThrownBy(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND))
                    .isInstanceOf(MailConnectionException.class).hasMessageContaining("SSL/TLS");

            // The token must not be sent — the guard fires before getAccessToken,
            // so we never even reach the provider resolve in the registry.
            verifyNoInteractions(oauth2TokenServiceRegistry, oauth2TokenService);
            // The retry template is not called at all — the guard runs before it.
            verifyNoInteractions(imapRetryTemplate);
        }
    }

    @Nested
    @DisplayName("Transport security")
    class TransportSecurity {

        @Test
        @DisplayName("PASSWORD account without implicit SSL gets required STARTTLS, never cleartext (audit B1-4)")
        void passwordWithoutSslRequiresStartTls() throws Exception {
            Store dead = mock(Store.class);
            when(dead.isConnected()).thenReturn(false);
            pool().put(key(Lane.BACKGROUND), dead);
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID))
                    .thenReturn(new AccountConnectionDetails("user@example.com", "imap.example.com", 143,
                            /* useSsl */ false, "user@example.com", "secret", AuthType.PASSWORD, null));
            stubInteractiveRetryAfter(Duration.ofMinutes(5));
            Session session = mock(Session.class);
            lenient().when(session.getStore("imap")).thenReturn(mock(Store.class));
            ArgumentCaptor<Properties> props = ArgumentCaptor.forClass(Properties.class);

            Throwable thrown;
            try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
                sessions.when(() -> Session.getInstance(props.capture())).thenReturn(session);
                // Only the session's properties matter here; how the mocked connect
                // ends is not the question.
                thrown = catchThrowable(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND));
            }

            assertThat(props.getAllValues()).as("no session was built; the connect ended with %s", thrown).hasSize(1);
            Properties captured = props.getValue();
            assertThat(captured.getProperty("mail.store.protocol")).isEqualTo("imap");
            assertThat(captured.getProperty("mail.imap.ssl.enable")).isEqualTo("false");
            assertThat(captured.getProperty("mail.imap.starttls.enable")).isEqualTo("true");
            assertThat(captured.getProperty("mail.imap.starttls.required")).isEqualTo("true");
            assertThat(captured.getProperty("mail.imap.ssl.checkserveridentity")).isEqualTo("true");
            // The upgrade goes through the shared TLS context, and a refusal is not
            // retried through the JDK's default factory (#928).
            assertThat(captured.get("mail.imap.ssl.socketFactory")).isSameAs(socketFactory);
            assertThat(captured.getProperty("mail.imap.socketFactory.fallback")).isEqualTo("false");
            // Every socket bound, the write one included (audit B1-6). The scheduler
            // goes in as an object, so getProperty cannot see it.
            assertThat(captured.getProperty("mail.imap.timeout")).isEqualTo("60000");
            assertThat(captured.getProperty("mail.imap.connectiontimeout")).isEqualTo("30000");
            assertThat(captured.getProperty("mail.imap.writetimeout")).isEqualTo("60000");
            assertThat(captured.get("mail.imap.executor.writetimeout")).isNotNull();
        }

        @Test
        @DisplayName("An implicit-SSL account connects through the shared TLS context, with no fallback to the "
                + "default factory (#928)")
        void implicitSslUsesTheSharedTlsContext() throws Exception {
            Store dead = mock(Store.class);
            when(dead.isConnected()).thenReturn(false);
            pool().put(key(Lane.BACKGROUND), dead);
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID))
                    .thenReturn(new AccountConnectionDetails("user@example.com", "imap.example.com", 993,
                            /* useSsl */ true, "user@example.com", "secret", AuthType.PASSWORD, null));
            stubInteractiveRetryAfter(Duration.ofMinutes(5));
            Session session = mock(Session.class);
            lenient().when(session.getStore("imaps")).thenReturn(mock(Store.class));
            ArgumentCaptor<Properties> props = ArgumentCaptor.forClass(Properties.class);

            Throwable thrown;
            try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
                sessions.when(() -> Session.getInstance(props.capture())).thenReturn(session);
                thrown = catchThrowable(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND));
            }

            assertThat(props.getAllValues()).as("no session was built; the connect ended with %s", thrown).hasSize(1);
            Properties captured = props.getValue();
            assertThat(captured.getProperty("mail.store.protocol")).isEqualTo("imaps");
            assertThat(captured.getProperty("mail.imaps.ssl.enable")).isEqualTo("true");
            assertThat(captured.getProperty("mail.imaps.ssl.checkserveridentity")).isEqualTo("true");
            assertThat(captured.get("mail.imaps.ssl.socketFactory")).isSameAs(socketFactory);
            assertThat(captured.getProperty("mail.imaps.socketFactory.fallback")).isEqualTo("false");
        }

        @Test
        @DisplayName("The store is the bounded one, registered with its open-folder budget before it is asked for "
                + "(audit B1-3, B1-14)")
        void storeIsTheBoundedOne() throws Exception {
            Store dead = mock(Store.class);
            when(dead.isConnected()).thenReturn(false);
            pool().put(key(Lane.BACKGROUND), dead);
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(passwordDetails());
            stubInteractiveRetryAfter(Duration.ofMinutes(5));
            Session session = mock(Session.class);
            Properties sessionProps = new Properties();
            when(session.getProperties()).thenReturn(sessionProps);
            // What the store's connections would read had they opened when it was asked
            // for; an assertion here would be caught with the connect's own failure.
            AtomicLong budgetAtGetStore = new AtomicLong();
            lenient().when(session.getStore("imaps")).thenAnswer(_ -> {
                budgetAtGetStore.set(BoundedImapProtocol.openFolderBudget(sessionProps, "imaps"));
                return mock(Store.class);
            });

            Throwable thrown;
            try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
                sessions.when(() -> Session.getInstance(any(Properties.class))).thenReturn(session);
                // How the mocked connect ends is not the question.
                thrown = catchThrowable(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND));
            }

            ArgumentCaptor<Provider> provider = ArgumentCaptor.forClass(Provider.class);
            InOrder order = inOrder(session);
            order.verify(session).setProvider(provider.capture());
            order.verify(session).getStore("imaps");
            assertThat(provider.getValue().getType()).isEqualTo(Provider.Type.STORE);
            assertThat(provider.getValue().getProtocol()).isEqualTo("imaps");
            assertThat(provider.getValue().getClassName()).as("the connect ended with %s", thrown)
                    .isEqualTo(BoundedImapStore.class.getName());
            assertThat(budgetAtGetStore).hasValue(OPEN_FOLDER_BUDGET.toBytes());
        }

        /*
         * B1-14, B1-21: the account's connections are bounded together only if every
         * one of them reports to the same budget, and a lane reconnected on its own
         * opens a session of its own. A budget per session would bound each lane apart,
         * which is the residual the account budget exists to close.
         */
        @Test
        @DisplayName("Both lanes' sessions carry one budget for the account, and a purged account starts a new one")
        void bothLanesShareTheAccountBudget() throws Exception {
            for (Lane lane : Lane.values()) {
                Store dead = mock(Store.class);
                when(dead.isConnected()).thenReturn(false);
                pool().put(key(lane), dead);
            }
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(passwordDetails());
            stubInteractiveRetryAfter(Duration.ofMinutes(5));
            List<Properties> sessionProps = new ArrayList<>();
            List<Throwable> connects = new ArrayList<>();

            try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
                sessions.when(() -> Session.getInstance(any(Properties.class))).thenAnswer(_ -> {
                    Properties props = new Properties();
                    sessionProps.add(props);
                    Session session = mock(Session.class);
                    when(session.getProperties()).thenReturn(props);
                    lenient().when(session.getStore("imaps")).thenReturn(mock(Store.class));
                    return session;
                });
                // How the mocked connects end is not the question.
                connects.add(catchThrowable(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND)));
                connects.add(catchThrowable(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.INTERACTIVE)));
                manager.purgeAccount(ACCOUNT_ID);
                connects.add(catchThrowable(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND)));
            }

            String key = "mail.imaps." + BoundedImapProtocol.ACCOUNT_BUDGET_PROPERTY;
            assertThat(sessionProps).as("the connects ended with %s", connects).hasSize(3);
            AccountMemoryBudget background = (AccountMemoryBudget) sessionProps.get(0).get(key);
            assertThat(background).isNotNull();
            assertThat(background.limit()).isEqualTo(ACCOUNT_BUDGET.toBytes());
            assertThat(sessionProps.get(1).get(key)).isSameAs(background);
            assertThat(sessionProps.get(2).get(key)).isNotNull().isNotSameAs(background);
        }
    }

    /*
     * The retry template hands the last failure over wrapped. The callers tell a
     * refused refresh, a rejected sign-in and a lost connection apart by type, so
     * each has to come out as itself. Run with the production policy.
     */
    @Nested
    @DisplayName("A connect that fails for good")
    class FailedConnect {

        private final Store store = mock(Store.class);

        @BeforeEach
        void productionRetries() {
            RetryProperties retry = new RetryProperties(3, Duration.ofMillis(1), Duration.ofMillis(5), 2.0);
            manager = new ImapConnectionManager(connectionDetailsService, accountRepository, oauth2TokenServiceRegistry,
                    mailProps, idleProps,
                    new RetryConfig().imapRetryTemplate(new MailClientProperties(null, null, null, retry)), mailMetrics,
                    eventPublisher, tls);
            stubInteractiveRetryAfter(Duration.ofMinutes(5));
        }

        private Throwable connect(AccountConnectionDetails details) throws Exception {
            when(connectionDetailsService.getImapConnectionDetails(ACCOUNT_ID)).thenReturn(details);
            Session session = mock(Session.class);
            when(session.getProperties()).thenReturn(new Properties());
            when(session.getStore("imaps")).thenReturn(store);
            try (MockedStatic<Session> sessions = mockStatic(Session.class)) {
                sessions.when(() -> Session.getInstance(any(Properties.class))).thenReturn(session);
                return catchThrowable(() -> manager.getConnectedStore(ACCOUNT_ID, Lane.BACKGROUND));
            }
        }

        @Test
        @DisplayName("A token refresh the provider refused reaches the caller as itself, after one attempt")
        void refusedRefreshKeepsItsType() throws Exception {
            MailOperationException refused = new MailOperationException(ErrorCode.MAIL_ACCOUNT_REQUIRES_REAUTH,
                    "sign in again");
            when(oauth2TokenServiceRegistry.resolve(GoogleTokenService.PROVIDER_NAME)).thenReturn(oauth2TokenService);
            when(oauth2TokenService.getAccessToken(any(), any(), any())).thenThrow(refused);

            assertThat(connect(oauth2Details(GoogleTokenService.PROVIDER_NAME))).isSameAs(refused);

            verify(oauth2TokenService).getAccessToken(ACCOUNT_ID, "refresh-token", "user@gmail.com");
            verifyNoInteractions(store);
            verify(mailMetrics).recordImapConnect(any(), eq(MailMetrics.OUTCOME_FAILURE));
        }

        @Test
        @DisplayName("A lost connection is tried three times, each further attempt is logged, and the last failure "
                + "reaches the caller as itself")
        void lostConnectionKeepsItsType() throws Exception {
            MessagingException lost = new MessagingException("lost", new ConnectException("refused"));
            doThrow(lost).when(store).connect(any(), anyInt(), any(), any());
            Logger logger = (Logger) LoggerFactory.getLogger(RetryConfig.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);

            try {
                assertThat(connect(passwordDetails())).isSameAs(lost);
            } finally {
                logger.detachAppender(appender);
            }

            verify(store, times(3)).connect("imap.seznam.cz", 993, "user@seznam.cz", "app-password");
            assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).satisfiesExactly(
                    line -> assertThat(line).contains("IMAP connect of account 42: attempt 2 after lost"),
                    line -> assertThat(line).contains("IMAP connect of account 42: attempt 3 after lost"));
            verify(mailMetrics).recordImapConnect(any(), eq(MailMetrics.OUTCOME_FAILURE));
        }
    }

    private AccountConnectionDetails oauth2Details(String oauth2Provider) {
        return new AccountConnectionDetails("user@gmail.com", "imap.gmail.com", 993, /* useSsl */ true,
                "user@gmail.com", "refresh-token", AuthType.OAUTH2, oauth2Provider);
    }

    private AccountConnectionDetails passwordDetails() {
        return new AccountConnectionDetails("user@seznam.cz", "imap.seznam.cz", 993, /* useSsl */ true,
                "user@seznam.cz", "app-password", AuthType.PASSWORD, null);
    }
}
