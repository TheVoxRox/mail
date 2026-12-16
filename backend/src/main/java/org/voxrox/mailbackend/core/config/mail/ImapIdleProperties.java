package org.voxrox.mailbackend.core.config.mail;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * The IDLE connection that watches each account's Inbox for new mail (RFC 2177,
 * #971), beside the scheduled pass, which stays the fallback for everything
 * IDLE does not cover. See {@code InboxIdleService}.
 *
 * @param enabled
 *            whether accounts whose server advertises IDLE get the connection
 *            at all. Off, new mail comes in with the scheduled pass alone, as
 *            it did before the connection existed.
 * @param reissueInterval
 *            how long one IDLE command may run before the client ends it and
 *            sends the next. RFC 2177 has the client re-issue at least every 29
 *            minutes; this is well inside that, because ending an IDLE is also
 *            the only point at which a connection that died without a word
 *            (sleep, a network change, a router that dropped the mapping) is
 *            found out: Angus ignores the read timeout while an IDLE runs, so
 *            the first read that can time out is one that begins after the
 *            client's {@code DONE}
 *            ({@code BoundedImapProtocol.readIdleResponse}). A dead connection
 *            is found out within this plus one {@code checkInterval} and one to
 *            two {@code mail.client.imap.read-timeout}, and replaced after
 *            {@code reconnectDelay} or more; meanwhile the scheduled pass still
 *            brings the mail in.
 * @param checkInterval
 *            how often the timer looks for an IDLE that is due to be re-issued,
 *            and for a gap in the wall clock that says the computer slept, in
 *            which case every IDLE is ended at once rather than at its due
 *            time.
 * @param debounce
 *            how long a signal of new mail waits for more before it asks for a
 *            cycle of the Inbox. One delivery can bring several responses, and
 *            a burst of mail is one cycle rather than one per message.
 * @param reconnectDelay
 *            the wait before the first attempt to open the connection again
 *            after it failed or was dropped. Doubled on each failure in a row.
 * @param reconnectMaxDelay
 *            the longest that wait grows to. A server that refuses the extra
 *            connection, at its limit of simultaneous sessions, is asked again
 *            this rarely, and the account stays on the scheduled pass.
 * @param openFolderBudget
 *            what the watched Inbox may keep of the FETCH responses the server
 *            sends it, in place of {@code mail.client.imap.open-folder-budget}
 *            (IMAP/SMTP audit B1-14). Smaller because the folder stays open for
 *            as long as the connection lives, not for one pass, and the
 *            connection asks for no FETCH of its own: what it keeps is the flag
 *            changes the server reports unasked, a few hundred bytes each. Past
 *            it the connection closes and the watch opens a new one, which
 *            starts from nothing. What the watch keeps counts against the
 *            account budget beside the lanes', so the smaller budget also
 *            leaves an honest sync its room.
 */
@ConfigurationProperties(prefix = "mail.client.imap.idle")
@Validated
public record ImapIdleProperties(@DefaultValue("true") boolean enabled,
        @NotNull @DefaultValue("9m") Duration reissueInterval, @NotNull @DefaultValue("30s") Duration checkInterval,
        @NotNull @DefaultValue("2s") Duration debounce, @NotNull @DefaultValue("30s") Duration reconnectDelay,
        @NotNull @DefaultValue("15m") Duration reconnectMaxDelay,
        @NotNull @DefaultValue("4MB") DataSize openFolderBudget) {

    /** The key of {@link #openFolderBudget}, for the log lines that name it. */
    public static final String OPEN_FOLDER_BUDGET_KEY = "mail.client.imap.idle.open-folder-budget";

    public ImapIdleProperties {
        requirePositive("reissue-interval", reissueInterval);
        requirePositive("check-interval", checkInterval);
        requirePositive("reconnect-delay", reconnectDelay);
        if (debounce.isNegative()) {
            throw new IllegalArgumentException("mail.client.imap.idle.debounce must not be negative, was " + debounce);
        }
        if (reissueInterval.compareTo(Duration.ofMinutes(29)) > 0) {
            // RFC 2177: the server may drop a client that idles longer.
            throw new IllegalArgumentException(
                    "mail.client.imap.idle.reissue-interval must be at most 29 minutes, was " + reissueInterval);
        }
        if (openFolderBudget.toBytes() <= 0) {
            // Zero would refuse the first flag change the server reports.
            throw new IllegalArgumentException(OPEN_FOLDER_BUDGET_KEY + " must be positive, was " + openFolderBudget);
        }
        if (reconnectMaxDelay.compareTo(reconnectDelay) < 0) {
            throw new IllegalArgumentException("mail.client.imap.idle.reconnect-max-delay must not be shorter than "
                    + "reconnect-delay, was " + reconnectMaxDelay);
        }
    }

    private static void requirePositive(String key, Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("mail.client.imap.idle." + key + " must be positive, was " + value);
        }
    }
}
