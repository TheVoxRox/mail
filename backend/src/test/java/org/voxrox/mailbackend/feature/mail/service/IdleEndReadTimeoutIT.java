package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;
import org.voxrox.mailbackend.core.config.mail.ImapIdleProperties;
import org.voxrox.mailbackend.core.config.mail.ImapProperties;

/**
 * The end of an IDLE on a connection set up the way the Inbox watch's is
 * (#971), against a server that answers the {@code DONE} late or never.
 *
 * <p>
 * While an IDLE runs, Angus reads with the read timeout and ignores a read that
 * times out having transferred nothing, starting the next; so the read running
 * at any moment began at the last response, or at the last read that timed out,
 * and ends a whole read timeout after that. Once {@code DONE} has gone out, a
 * read that times out is the end of the connection. The read running when
 * {@code DONE} goes out keeps its own deadline, though, which may be only
 * milliseconds away: on 2026-12-16 the watch's connection to Outlook.com died
 * that way twice in an evening, each time when the check that ends a
 * nine-minute IDLE landed within a round trip of the ninth one-minute deadline,
 * and the server's {@code OK} came just after it.
 *
 * <p>
 * Here the read timeout is four seconds and the IDLE is ended a second and a
 * half into it, so the deadline of the read running then is two and a half
 * seconds after the {@code DONE}: the same race with the margins widened from
 * milliseconds to seconds, so the outcome depends on nothing a busy machine
 * moves.
 */
class IdleEndReadTimeoutIT {

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(4);
    /** When the test ends the IDLE, counted from the server's continuation. */
    private static final Duration END_AFTER = Duration.ofMillis(1500);

    private static final HostileImapServer SERVER;

    static {
        try {
            // Before the server starts: it presents the test certificate.
            TestTls.install();
            SERVER = new HostileImapServer();
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @AfterAll
    static void tearDown() throws IOException {
        SERVER.close();
    }

    @AfterEach
    void stopThreads() {
        threads.shutdownNow();
        SERVER.answerIdleEndAfter(Duration.ZERO);
    }

    @Test
    @DisplayName("An answer to DONE inside the read timeout keeps the connection, though the read running at DONE "
            + "timed out first")
    void anAnswerInsideTheReadTimeoutKeepsTheConnection() throws Exception {
        // Three seconds after the DONE: past the running read's deadline, two and a
        // half seconds after it, and well inside a read timeout counted from the DONE.
        SERVER.offerIdle();
        SERVER.announceIdle();
        SERVER.answerIdleEndAfter(READ_TIMEOUT.minusSeconds(1));
        Store store = connect();
        try {
            IMAPFolder inbox = openInbox(store);

            Ended ended = idleThenEnd(inbox).idle().get(30, TimeUnit.SECONDS);

            assertThat(ended.failure()).as("what ended the IDLE").isNull();
            assertThat(inbox.isOpen()).as("the Inbox still open").isTrue();
            // And the connection still answers.
            inbox.doCommand(protocol -> {
                protocol.noop();
                return null;
            });
        } finally {
            store.close();
        }
    }

    /**
     * The watch ends and re-issues its IDLE every nine minutes on one connection,
     * so the end that matters is seldom the connection's first.
     */
    @Test
    @DisplayName("The end of a later IDLE on the same connection gets the read timeout from its own DONE too")
    void aLaterIdleOfTheConnectionIsTimedFromItsOwnDone() throws Exception {
        SERVER.offerIdle();
        SERVER.announceIdle();
        Store store = connect();
        try {
            IMAPFolder inbox = openInbox(store);
            Ended first = idleThenEnd(inbox).idle().get(30, TimeUnit.SECONDS);
            assertThat(first.failure()).as("what ended the first IDLE").isNull();

            SERVER.answerIdleEndAfter(READ_TIMEOUT.minusSeconds(1));
            Ended second = idleThenEnd(inbox).idle().get(30, TimeUnit.SECONDS);

            assertThat(second.failure()).as("what ended the second IDLE").isNull();
            assertThat(inbox.isOpen()).as("the Inbox still open").isTrue();
        } finally {
            store.close();
        }
    }

    @Test
    @DisplayName("A DONE never answered ends the connection a whole read timeout after it, and not much later")
    void anUnansweredDoneEndsTheConnectionAfterTheReadTimeout() throws Exception {
        // A connection that died while it idled: the DONE goes nowhere.
        SERVER.offerIdle();
        SERVER.announceIdle();
        SERVER.answerIdleEndAfter(null);
        Store store = connect();
        try {
            IMAPFolder inbox = openInbox(store);

            Ending ending = idleThenEnd(inbox);
            Ended ended = ending.idle().get(30, TimeUnit.SECONDS);

            assertThat(ended.failure()).as("what ended the IDLE").isInstanceOf(MessagingException.class);
            assertThat(Duration.ofNanos(ended.atNanos() - ending.askedNanos())).as("from the DONE to the failure")
                    .isBetween(READ_TIMEOUT, READ_TIMEOUT.multipliedBy(2).plusSeconds(1));
        } finally {
            store.close();
        }
    }

    /** An IDLE on its way to ending, and when the test asked for its end. */
    private record Ending(Future<Ended> idle, long askedNanos) {
    }

    /** How {@code IMAPFolder.idle} returned, and when. */
    private record Ended(@Nullable MessagingException failure, long atNanos) {
    }

    /**
     * Starts an IDLE and ends it {@link #END_AFTER} after the server's
     * continuation, the way the watch does: {@code doCommand} on a thread of its
     * own, which Angus answers by sending {@code DONE}.
     */
    private Ending idleThenEnd(IMAPFolder inbox) throws InterruptedException {
        int idles = SERVER.idlesStarted();
        Future<Ended> idle = threads.submit(() -> {
            try {
                inbox.idle();
                return new Ended(null, System.nanoTime());
            } catch (MessagingException e) {
                return new Ended(e, System.nanoTime());
            }
        });
        awaitWithin(() -> SERVER.idlesStarted() > idles, "the IDLE to start");
        Thread.sleep(END_AFTER);
        long asked = System.nanoTime();
        threads.execute(() -> {
            try {
                inbox.doCommand(_ -> null);
            } catch (MessagingException e) {
                // The IDLE's own thread reports how it ended.
            }
        });
        return new Ending(idle, asked);
    }

    /**
     * A connection with the watch's session: TLS, the socket bounds and the bounded
     * protocol, with {@link #READ_TIMEOUT} for the read timeout.
     */
    private static Store connect() throws MessagingException {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        ImapTransportSecurity.configure(props, "imaps", true, new MailTlsContext().socketFactory());
        ImapSocketTimeouts.configure(props, "imaps",
                new ImapProperties(993, Duration.ofSeconds(5), READ_TIMEOUT, Duration.ofSeconds(5), "imaps", "imap",
                        Duration.ofSeconds(1), Duration.ofMinutes(5), DataSize.ofMegabytes(64),
                        DataSize.ofMegabytes(96)));
        Session session = Session.getInstance(props);
        BoundedImapStore.install(session, "imaps", DataSize.ofMegabytes(4), ImapIdleProperties.OPEN_FOLDER_BUDGET_KEY,
                new AccountMemoryBudget(DataSize.ofMegabytes(96).toBytes(), 1L));
        Store store = session.getStore("imaps");
        store.connect("127.0.0.1", SERVER.port(), "jan.novak@example.com", "secret");
        return store;
    }

    private static IMAPFolder openInbox(Store store) throws MessagingException {
        IMAPFolder inbox = (IMAPFolder) store.getFolder("INBOX");
        inbox.open(Folder.READ_ONLY);
        return inbox;
    }

    private static void awaitWithin(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for " + what);
            }
            Thread.sleep(20);
        }
    }
}
