package org.voxrox.mailbackend.feature.mail.service;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Store;

import org.eclipse.angus.mail.imap.IMAPFolder;
import org.eclipse.angus.mail.imap.IMAPStore;

/**
 * Detects the IMAP extensions that an efficient sync depends on (RFC 7162), and
 * the one the Inbox watch does (IDLE, RFC 2177; {@link #advertisesIdle}).
 * <p>
 * What a given server advertises is read at runtime, per connection, and is not
 * written down here. A table used to be, dated "observed in the field
 * 2026-05-19" and listing CONDSTORE + QRESYNC for all four providers; when it
 * was finally measured on 2026-09-09 three of its four rows were wrong (Gmail
 * advertises CONDSTORE but not QRESYNC, Exchange Online neither, seznam.cz
 * neither), and nothing had failed in the meantime to say so. A hand-kept list
 * of someone else's capabilities has no mechanism that can notice it rotting,
 * so this one is not kept.
 * <p>
 * To find out what a server actually advertises, run a sync cycle with
 * {@code LOGGING_LEVEL_ORG_VOXROX_MAILBACKEND=DEBUG} and read the per-folder
 * line from {@code MailSyncService} ("Folder ... flag sync capabilities"), or
 * the line from {@code ImapFolderExecutor} naming how a folder was opened and
 * why not with more. Those two are the answer; anything written in prose is a
 * memory of one.
 * <p>
 * For unknown / legacy servers (rare custom Cyrus pre-2010, rare corporate
 * IMAPs) the fallback path uses a full UID sweep.
 */
public final class ImapCapabilities {

    private static final String CAP_CONDSTORE = "CONDSTORE";
    private static final String CAP_QRESYNC = "QRESYNC";
    private static final String CAP_ENABLE = "ENABLE";
    private static final String CAP_IDLE = "IDLE";

    private static final ImapCapabilities NONE = new ImapCapabilities(false, false, false);

    private final boolean condstore;
    private final boolean qresync;
    private final boolean condstoreSelect;

    private ImapCapabilities(boolean condstore, boolean qresync, boolean condstoreSelect) {
        this.condstore = condstore;
        this.qresync = qresync;
        this.condstoreSelect = condstoreSelect;
    }

    /**
     * What the server advertises, asked of the store. Only while none of the
     * store's folders is open: then use {@link #probe(Folder)}.
     */
    public static ImapCapabilities probe(Store store) throws MessagingException {
        if (!(store instanceof IMAPStore imapStore)) {
            return NONE;
        }
        boolean condstoreCap = imapStore.hasCapability(CAP_CONDSTORE);
        boolean qresyncCap = imapStore.hasCapability(CAP_QRESYNC);
        return of(condstoreCap, qresyncCap, condstoreCap && imapStore.hasCapability(CAP_ENABLE));
    }

    /**
     * What the server advertises, read off the connection the folder holds.
     * <p>
     * The one to use once a folder is open. Angus runs a store command on a
     * connection of the store's own and keeps one connection pooled per store by
     * default, which an open folder holds. Asking the store then logged a new
     * connection in for the question and kept it, and the folder's own was logged
     * out when the folder closed: one sign-in per folder and sync pass, on every
     * account, until Gmail answered slowly and with {@code NO System Error}
     * ({@code ImapConnectionReuseGreenMailIT}). Angus keeps the capabilities a
     * connection was given, so asking the folder sends nothing; a closed folder is
     * answered on the store's connection.
     */
    public static ImapCapabilities probe(Folder folder) throws MessagingException {
        if (!(folder instanceof IMAPFolder imapFolder)) {
            return NONE;
        }
        Object caps = imapFolder.doCommand(protocol -> {
            boolean condstoreCap = protocol.hasCapability(CAP_CONDSTORE);
            boolean qresyncCap = protocol.hasCapability(CAP_QRESYNC);
            return of(condstoreCap, qresyncCap, condstoreCap && protocol.hasCapability(CAP_ENABLE));
        });
        return caps instanceof ImapCapabilities read ? read : NONE;
    }

    /**
     * Whether the server advertises IDLE (RFC 2177), which the Inbox watch needs
     * ({@code InboxIdleService}). Asked of the store before any of its folders is
     * open, for the reason {@link #probe(Folder)} gives. Angus has the capabilities
     * of after the login by then: when the server did not send them with its answer
     * to the login, Angus asks for them itself, so a server that names IDLE only to
     * a signed-in client is read right.
     */
    public static boolean advertisesIdle(Store store) throws MessagingException {
        return store instanceof IMAPStore imapStore && imapStore.hasCapability(CAP_IDLE);
    }

    private static ImapCapabilities of(boolean condstoreCap, boolean qresyncCap, boolean condstoreSelect) {
        return new ImapCapabilities(condstoreCap || qresyncCap, qresyncCap, condstoreSelect);
    }

    /**
     * CONDSTORE (RFC 7162 §3) — enables {@code UID FETCH ... CHANGEDSINCE
     * <modseq>}. QRESYNC implies CONDSTORE per the spec.
     */
    public boolean hasCondstore() {
        return condstore;
    }

    /**
     * QRESYNC (RFC 7162 §3.2) — builds on CONDSTORE and additionally allows
     * {@code SELECT folder (QRESYNC (uidvalidity modseq))} with an untagged
     * VANISHED response instead of UID enumeration to detect deleted messages.
     * <p>
     * Gates the resynchronized open in
     * {@link ImapFolderExecutor#executeReadOnlyResynced}: asking a server that does
     * not advertise QRESYNC for it is a protocol error, not a graceful degradation.
     */
    public boolean hasQresync() {
        return qresync;
    }

    /**
     * Whether the sync open can ask for CONDSTORE in the SELECT itself
     * ({@code EXAMINE folder (CONDSTORE)}, RFC 7162 §3.1.8), which is what makes
     * the server report HIGHESTMODSEQ in its response.
     * <p>
     * Narrower than {@link #hasCondstore()} on two counts, both Angus's rather than
     * the RFC's. Angus sends {@code ENABLE CONDSTORE} before such a SELECT and
     * refuses to when the server does not advertise ENABLE (RFC 5161); and it
     * checks for CONDSTORE by name, so a server that advertises only QRESYNC does
     * not qualify. Either refusal is a protocol error that makes Angus log the
     * connection out, which is too expensive a way to find out every cycle.
     */
    public boolean canSelectWithCondstore() {
        return condstoreSelect;
    }

    @Override
    public String toString() {
        return "ImapCapabilities{condstore=" + condstore + ", qresync=" + qresync + ", condstoreSelect="
                + condstoreSelect + "}";
    }
}
