package org.voxrox.mailbackend.feature.mail.service;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.Enumeration;
import java.util.Objects;
import java.util.Properties;
import java.util.regex.Pattern;

import jakarta.mail.internet.ParameterList;

import org.eclipse.angus.mail.iap.Argument;
import org.eclipse.angus.mail.iap.ByteArray;
import org.eclipse.angus.mail.iap.CommandFailedException;
import org.eclipse.angus.mail.iap.ParsingException;
import org.eclipse.angus.mail.iap.Protocol;
import org.eclipse.angus.mail.iap.ProtocolException;
import org.eclipse.angus.mail.iap.Response;
import org.eclipse.angus.mail.imap.protocol.BODY;
import org.eclipse.angus.mail.imap.protocol.BODYSTRUCTURE;
import org.eclipse.angus.mail.imap.protocol.FetchItem;
import org.eclipse.angus.mail.imap.protocol.FetchResponse;
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol;
import org.eclipse.angus.mail.imap.protocol.IMAPResponse;
import org.eclipse.angus.mail.imap.protocol.RFC822DATA;
import org.eclipse.angus.mail.imap.protocol.UIDSet;
import org.eclipse.angus.mail.util.MailLogger;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.voxrox.mailbackend.core.config.mail.ImapProperties;
import org.voxrox.mailbackend.exception.MailFailureCause;
import org.voxrox.mailbackend.util.LogCategory;

/**
 * Angus's IMAP connection with one check in front of it: a server response that
 * states a size Angus will allocate for is held against a bound before Angus
 * sees it, and one past the bound ends the connection instead (IMAP/SMTP audit
 * B1-3). Every store the backend opens talks through this class; see
 * {@link BoundedImapStore}.
 * <p>
 * Angus trusts three such sizes, all of them before any code of ours runs, and
 * each is one short line from a hostile server:
 * <ul>
 * <li>{@code * n EXISTS} — the SELECT's message count sizes the folder's
 * message cache, one reference per message.</li>
 * <li>{@code * VANISHED (EARLIER) set} — {@code IMAPFolder.open} expands the
 * set into one {@code long} per UID. It does so on every open, not just the
 * QRESYNC one the sync asks for: Angus collects VANISHED from any SELECT or
 * EXAMINE reply.</li>
 * <li>{@code * VANISHED set} — {@code IMAPFolder.handleResponse} expands it the
 * same way, plus a message object per UID, whenever a folder is open, and does
 * not check that QRESYNC was ever enabled.</li>
 * </ul>
 * {@link #readResponse()} is the one point between the wire and those
 * allocations: Angus parses a response only after reading it in full through
 * here, so the check sees each response before anything is sized from it.
 * <p>
 * A fourth size is stated lower down, and needs a second hook. A literal
 * announces its length as {@code {n}} at the end of a line, and
 * {@code ResponseInputStream.readResponse} grows the buffer to hold {@code n}
 * before the literal's first byte arrives — before the response exists as an
 * object {@link #refusal} could look at (B1-7). Its one allocation point is
 * {@code ByteArray.grow}, on the buffer {@link #getResponseBuffer()} hands
 * Angus, so the buffer this class hands over is a {@link BoundedByteArray} that
 * refuses to grow past {@link #MAX_RESPONSE_BYTES}.
 * <p>
 * One more thing a response states is not a size but a depth. Angus parses a
 * FETCH's {@code BODYSTRUCTURE} by calling itself once per level of nesting,
 * and an {@code ENVELOPE}'s address groups the same way, and enough levels
 * overflow the stack of the thread reading it (B1-10). The
 * {@link StackOverflowError} is an {@code Error}, which nothing between here
 * and Spring's {@code @Async} interceptor catches, and that one only logs it,
 * so the sync pass ended unrecorded on every cycle. Catching it is not the fix:
 * an overflow can land inside a class initializer and leave that class unusable
 * for the life of the process. So {@link #readResponse()} has Angus parse a
 * FETCH through {@link DepthBoundedFetchResponse}, which counts the levels
 * Angus's own parser opens as it opens them and stops the parse past
 * {@link #MAX_NESTING}, and drops that response.
 * <p>
 * A refusal of a size is an {@link IOException} on purpose. Angus ends a
 * command that fails to read a response with a synthetic BYE, so the command
 * fails with a {@code ConnectionException}, the folder or store closes, and the
 * sync records the failure like any dropped connection. A
 * {@link ProtocolException} would not do: {@code Protocol.command} logs and
 * <em>skips</em> a response that fails that way, which here would quietly drop
 * an EXISTS and leave Angus counting a folder wrongly.
 * <p>
 * A FETCH nested too deeply is the one response dropped that way, with one
 * whose parse stops consuming it (B1-15) and one with an address group inside
 * another (B1-17), and on purpose too. It has been read in full, so the
 * connection is in step. It describes one message, whose structure a sender may
 * have chosen rather than the server, and closing the connection over it would
 * stop the folder's sync at that message on every cycle, since the sync
 * downloads the newest mail first. Dropped, it leaves Angus without that
 * message's items: it loads the envelope and flags with FETCHes of their own,
 * and loading the structure fails, which the sync already keeps as an
 * envelope-only stub.
 * <p>
 * A FETCH that Angus's own parse rejects is skipped the same way, and no longer
 * in silence: the parser's reason is logged, which Angus kept at its FINE
 * level. One rejected for an empty list in its structure, which Seznam's server
 * writes where IMAP has {@code NIL}, is read once more with NIL in its place
 * ({@link EmptyListsAsNil}), through the same bounded parse, and kept if it
 * parses then.
 * <p>
 * The bounds above are per response; {@link #readResponse()} adds one per
 * command (B1-8), because Angus holds all of a command's responses until the
 * tagged one, and refuses the response that overspends it the same way. And two
 * per selected folder: on what is spent in time rather than memory, since each
 * EXPUNGE costs Angus a pass over the folder, however short its line (B1-13),
 * and on what the folder keeps of the FETCH responses it is handed, which
 * outlives the command that brought it (B1-14). And the last across all of an
 * account's connections: what their folders keep and their commands carry is
 * summed in the account's {@link AccountMemoryBudget}, which this connection
 * reports to and is refused by like the others.
 * <p>
 * The superclass constructor reads the server greeting through
 * {@link #readResponse()}, which runs before any field of this class is
 * initialized. So the per-response checks keep no state, and the fields the
 * budgets need have no initializer — null is what that first read must see.
 * {@link #isEnabled(String)} is safe there: Angus null-checks its set.
 * <p>
 * One change here is not a bound: the read timeout of an IDLE's end counts from
 * the {@code DONE}, not from the read that was running when it went out
 * ({@link #readIdleResponse}, #971).
 */
final class BoundedImapProtocol extends IMAPProtocol implements AccountMemoryBudget.Holder {

    private static final Logger log = LoggerFactory.getLogger(BoundedImapProtocol.class);

    /**
     * Messages in one folder. Priced per connection, since that is what a hostile
     * server gets to size, with compressed pointers:
     * <ul>
     * <li>The SELECT's count sizes the message cache, 4 bytes a message: 8 MB
     * here.</li>
     * <li>A later EXISTS on the open folder costs up to three times that.
     * {@code IMAPFolder.handleResponse} allocates a {@code Message[]} for the new
     * messages whether or not anyone listens, the cache grows its array, and a
     * cache that has seen an EXPUNGE grows its sequence-number array too: 24 MB
     * when a folder opened empty is then told it holds the full count.</li>
     * </ul>
     * An account opens several such connections at once. Its two Stores open one
     * per open folder: a move's source and destination on one, a body fetch on the
     * other. Three at 24 MB is 72 MB, under a fifth of the packaged 384 MB heap.
     * That is also less than the sync itself allocates for an honest folder this
     * size on a CONDSTORE server. A folder wider than
     * {@link #MAX_EARLIER_VANISHED_UIDS} is not resynchronized, so its deletions
     * are found by listing every UID on the server into a set. The bound still
     * leaves twice the size at which the sync stops using QRESYNC.
     */
    static final int MAX_MESSAGES = 2_000_000;

    /**
     * UIDs in one {@code VANISHED (EARLIER)}: 8 MB of {@code long}. The sync asks
     * for QRESYNC only over a known-UID range narrower than this
     * ({@code MailSyncService.buildResyncRequest}), so a server that keeps to that
     * range — RFC 7162 §3.2.5.1 says it "should" — never reaches it.
     */
    static final long MAX_EARLIER_VANISHED_UIDS = 1_000_000;

    /**
     * UIDs in one untagged {@code VANISHED}, which costs a message object per UID
     * on top of the {@code long}. A server sends one for messages expunged while
     * the folder is selected, so a real one is bounded by the folder, and a sync
     * keeps a folder selected for seconds. A larger one costs a retried cycle, not
     * the folder: the reconnected QRESYNC SELECT reports the same expunges as
     * {@code VANISHED (EARLIER)}, under the bound above.
     */
    static final long MAX_LIVE_VANISHED_UIDS = 100_000;

    /**
     * Bytes one response may occupy, which is what a literal's declared size buys a
     * hostile server (B1-7). Measured against Angus 2.0.5 on the packaged 384 MB
     * heap: {@code {300000000}} followed by nothing allocates 300,000,042 bytes and
     * holds them until the read timeout, and {@code {2000000000}} ends in an
     * {@code OutOfMemoryError}.
     * <p>
     * 32 MiB is far above any literal this client asks for and far below what hurts
     * it. Bodies are fetched in partial fetches — {@code partialfetch} is pinned on
     * in {@code ImapConnectionManager} and Angus's {@code fetchsize} default is 16
     * KiB — so a body literal is three orders of magnitude under the bound,
     * whatever the message weighs; the largest single literal left is a header
     * block or an envelope string. The headroom is for a server that ignores the
     * partial request and answers with the whole part: that stays readable up to 32
     * MiB, above which {@code MimePartExtractor}'s own 8 MiB cap would have served
     * the "message too large" placeholder anyway.
     */
    static final int MAX_RESPONSE_BYTES = 32 * 1024 * 1024;

    /**
     * Levels Angus's parse of one FETCH response may open, which bounds the
     * recursion of its {@code BODYSTRUCTURE} and address-group parsers (B1-10), as
     * {@link DepthBoundedFetchResponse} counts them: the lists open at once, plus
     * every address that starts or ends a group. A structure spends one level per
     * MIME level and a few around them — the FETCH list, the structure's own pair,
     * a parameter list, a disposition — so 256 admits MIME nested some 250 deep,
     * where {@code MimePartExtractor} walks 20 and Postfix by default accepts 100;
     * and an envelope that names a hundred groups. The audit measured Angus 2.0.5
     * on a test thread's stack: a structure 3,000 levels deep parses and 5,000
     * overflow, and 3,000 nested address groups parse and 10,000 overflow. The
     * bound leaves an order of magnitude for a thread that is already deep, or
     * small.
     */
    static final int MAX_NESTING = 256;

    /**
     * Calls in a row Angus's parse of one FETCH may make through
     * {@link DepthBoundedFetchResponse}'s methods without consuming a byte, past
     * which the parse has stopped making progress and is dropped (B1-15). Angus
     * 2.0.5's {@code parseBodyExtension} loops on an element it cannot read, a bare
     * atom, calling {@code readString} and {@code isNextNonSpace} at the same index
     * for ever. An honest parse makes a few such calls in a row at most — an
     * {@code isNextNonSpace} that finds no {@code )} before the read that consumes
     * the next element — so 64 leaves a wide margin.
     */
    static final int MAX_STALLED_CALLS = 64;

    /**
     * The longest content type, as {@link #partTypeChars} counts it, that a part of
     * a {@code BODYSTRUCTURE} may render to; a FETCH with a longer one is dropped
     * (B1-20). The sync reads every message's type, and Angus renders it from the
     * structure's parameters and keeps it while the folder is open; Jakarta Mail
     * splits a value longer than 60 characters into segments and writes the
     * parameter's name again in each, so the type grows with the product of the
     * name's length and the value's. A 60 KB line of a 30,000-character name and
     * value rendered to 15 million characters and held 16.9 MB, some 92 times what
     * its response was charged (measured by the pass over 1.61). The split itself
     * copies the rest of the value at every segment, so its time grows the same
     * way. An honest type stays under a thousand: a 255-character file name, split
     * into five segments, counts some 400.
     */
    static final int MAX_TYPE_CHARS = 16 * 1024;

    /**
     * How much of Angus's reason for rejecting a FETCH the log keeps. The reason
     * for a structure names a part's type, which the server wrote and the parse had
     * not bounded yet when it stopped.
     */
    private static final int MAX_LOGGED_REASON_CHARS = 200;

    /**
     * What {@link #partTypeChars} counts for each segment Jakarta Mail writes a
     * parameter as, besides the name: {@code "; "}, the {@code "\r\n\t"} that may
     * start a line, a {@code *}, up to ten digits and another {@code *} for its
     * number, {@code =} and the value's quotes.
     */
    private static final int TYPE_SEGMENT_CHARS = 20;

    /**
     * What the responses of one command may add up to, as {@link CommandBudget}
     * charges them (B1-8). Every bound above holds one response, and Angus keeps
     * every response of a command until the tagged one arrives —
     * {@code Protocol.command} does, and so does its authentication, in a loop of
     * its own — so without this a server that repeats a response the bounds admit
     * (60 {@code VANISHED (EARLIER)} lines held 499 MB at 1.16) sums past the heap.
     * Every response is charged, tagged or not, from the command's
     * {@link #writeCommand} to the next.
     * <p>
     * Twice {@link #MAX_RESPONSE_BYTES}, so the one command that may legitimately
     * carry a response that large still fits, with the same room again for the
     * responses around it. The per-message answers of the client's own commands
     * that grow with the folder are not charged: {@code ImapCondstoreCommands}
     * reads the UID listing's and the {@code CHANGEDSINCE} flags' FETCH responses
     * one at a time, keeps what it needs, and bounds that itself; anything else
     * those commands bring is charged. What is left is small per message and
     * batched (envelopes, bodies in 16 KiB partial fetches), or a SELECT's report
     * of what changed since the last cycle; a QRESYNC SELECT that a mass flag
     * change pushes past the budget is refused and {@code ImapFolderExecutor} opens
     * the folder again without resynchronization.
     */
    static final long MAX_COMMAND_BYTES = 2L * MAX_RESPONSE_BYTES;

    /**
     * What each response costs {@link CommandBudget} beyond its bytes on the wire:
     * the objects Angus parses it into. Measured at 1.16 for the smallest response
     * a folder answers per message, {@code * n FETCH (UID u)}: 308 bytes retained
     * for some 25 on the wire. Without the charge a server could send a few million
     * short lines that are cheap on the wire and not in the heap.
     */
    static final int RESPONSE_OVERHEAD_BYTES = 280;

    /**
     * UIDs the VANISHED responses of one command may name together (B1-8). Each is
     * bounded on its own ({@link #MAX_EARLIER_VANISHED_UIDS}), and
     * {@code IMAPFolder.open} expands all of them into {@code long[]}s it holds
     * until it returns. As many as a folder may hold messages
     * ({@link #MAX_MESSAGES}): 16 MB of UIDs, and more than an honest server can
     * report as vanished from a local range the resync asks about, which
     * {@code MailSyncService.buildResyncRequest} keeps under
     * {@link #MAX_EARLIER_VANISHED_UIDS}.
     */
    static final long MAX_COMMAND_VANISHED_UIDS = MAX_MESSAGES;

    /**
     * What the EXPUNGEs of one selected folder may cost together, in the steps
     * {@link SelectionBudget} counts (B1-13). Angus's {@code MessageCache} handles
     * each EXPUNGE, and each UID of a live VANISHED it knows, with a pass over an
     * array as long as the folder, so a server repeating {@code * 1 EXPUNGE} spends
     * the sync thread's time rather than the heap: measured at 1.26, 0.45 ms an
     * EXPUNGE at 2,000,000 messages and linear in their number, where the command
     * budget alone admitted some 229,000 a command, command after command.
     * <p>
     * Just under a thousand EXPUNGEs in the largest folder {@link #MAX_MESSAGES}
     * admits, about half a second at that rate, or some 46,000 in a folder of
     * 20,000: each one lengthens the next pass, since Angus keeps the expunged
     * entry until the folder closes, so k of them in a folder of n cost
     * {@code k·n + k(k-1)/2} steps. One action of the user's expunges one message
     * from the folder it opens. More come from other clients while the folder is
     * selected, from the replay of moves and deletes that waited for the server,
     * and from emptying the trash or the junk folder, which selects the folder
     * again for each share that fits in half of this budget
     * ({@code ImapActionService.emptyChunkSize}). A burst past the budget costs a
     * retried cycle, not the folder: the reconnected SELECT reports what is left in
     * its EXISTS count, with no EXPUNGE to process.
     */
    static final long MAX_SELECTION_EXPUNGE_STEPS = 1_000L * MAX_MESSAGES;

    /**
     * What one selected folder may keep from the FETCH responses handed to it, as
     * {@link #keptBytes} estimates the heap it takes, unless
     * {@code mail.client.imap.open-folder-budget} says otherwise (B1-14). Angus
     * keeps what a FETCH gives a message — envelope, structure, flags, headers, a
     * UID-table entry — until the folder closes, whether or not it was asked for,
     * and every command to the open folder adds to it, so the command budget bounds
     * each of them and nothing bounded the sum.
     * <p>
     * An estimate, not a measurement of an honest pass, and configurable for that
     * reason. The sync opens a folder for one pass and the user's actions open it
     * for one action, so a selection is one of those. Ordinary new mail fits many
     * times over; the largest honest pass does not, by choice. A pass that catches
     * up {@code local-window-limit} (10,000) new messages is charged some 169 MB at
     * the 16.9 KB an ordinary message costs since 1.65 (envelope with six
     * addresses, a three-part structure, three threading headers; 16.4 KB at 1.61,
     * before the rendered types, and 8.7 KB before that, computed with this
     * charge), and on a server without CONDSTORE some 1.7 KB more for each mirrored
     * message, whose flags and UIDs the pass reads through the folder — up to twice
     * the window before the pruner runs, 35 MB. Such a pass is refused like any
     * implausible response: the connection closes, which releases what the folder
     * kept, the batches stored so far stay, newest first, and the sync's next
     * attempt opens the folder again and brings the rest down as holes; what a
     * pass's attempts leave, the next pass takes.
     * <p>
     * The owner chose that cost over a budget the largest pass fits in
     * (2026-10-06), because the budget is per connection: an account has three that
     * may each hold a folder open — the two lanes, and a background move opens its
     * destination on a connection of its own (1.52) — each with up to
     * {@link #MAX_COMMAND_BYTES} of a command's responses besides. What a hostile
     * server can make one folder keep is the budget scaled by the worst ratio
     * measured of what a folder keeps to what it is charged, 0.88 for header lines
     * at 1.61 — some 59 MB, so the three connections together some 3 × (59 + 67)
     * MB, about the packaged 384 MB heap (computed, not measured). At 1.49 the
     * bound was stated for two connections and from shapes the sync's own reads
     * exceed, and at 1.61 without the types the sync's read renders, two shapes of
     * which kept more than their charge (B1-20, found by the pass over 1.61): since
     * 1.65 they are charged, and kept at most 0.66 of it (measured).
     * <p>
     * The budget has to hold what a pass spends on the window it already mirrors,
     * plus one batch: below that, every attempt is refused at the same point and
     * the folder's sync stops there. At the defaults that is up to some 35 MB and 2
     * MB.
     */
    static final long DEFAULT_OPEN_FOLDER_BUDGET = 64L * 1024 * 1024;

    /**
     * What {@link #keptBytes} charges a FETCH for each object its parse made
     * ({@link DepthBoundedFetchResponse#parsedObjects}), on top of its bytes.
     * Measured at 1.49 against Angus 2.0.5, as the heap retained by the items a
     * folder keeps less their bytes on the wire, per object: 82 for a bare UID, 73
     * for an ordinary message, 66 for a structure dense with parameters, 67 for a
     * capitalised flag (counted twice), 25 for an envelope dense with addresses.
     * Per byte on the wire the same items cost from 2.5 to 18 times their size, so
     * a charge by bytes alone would leave the budget one a server could exceed
     * eighteen-fold.
     */
    static final int PARSED_OBJECT_BYTES = 96;

    /**
     * What {@link #headerBytes} charges for each header Jakarta Mail makes of a
     * body item, besides the header block's bytes twice more (B1-16). A header
     * section is one object to the parse, so the per-object charge saw one, while
     * each of its lines becomes an {@code InternetHeader} with two strings.
     * Measured at 1.56 against Jakarta Mail 2.1.5, as the heap
     * {@code InternetHeaders} retains against what {@link #keptBytes} charges the
     * whole FETCH: 0.90 for 200,000 lines {@code a:b} (128.6 bytes a header, 25.7
     * times their 5 on the wire, which 1.52 found), 0.95 with each line ended by a
     * CR alone, 0.68 for 1,000-character names with a colon (2,164 bytes a header,
     * the name kept besides the line), 0.61 for folded lines; an honest section of
     * three fields, 192 bytes on the wire, keeps some 736.
     */
    static final int HEADER_LINE_BYTES = 128;

    /**
     * What {@link #keptBytes} charges for each character of every string the parse
     * read, past its bytes on the wire: a second copy, at two bytes a character
     * (B1-14, reopened at 1.52). What a folder keeps holds copies of what it read:
     * a user flag with a capital beside its lower-cased copy, a subject and a
     * personal name decoded beside their encoded form once the sync reads them, an
     * RFC 2231 parameter encoded and decoded (all measured at 1.61, at up to twice
     * the charge without this). Inside an address group each character counts twice
     * over, since the group's address repeats its members' text.
     */
    static final int COPIED_CHAR_BYTES = 2;

    /**
     * What {@link #keptBytes} charges for each header set a body item becomes,
     * besides its lines ({@link #headerBytes}): Angus loads the item into an
     * {@code InternetHeaders} made by the constructor without arguments, which
     * holds a placeholder for some forty standard headers before a line is read,
     * 905 bytes (measured at 1.61).
     */
    static final int HEADER_SET_BYTES = 1024;

    /**
     * What {@link #keptBytes} charges for each part of a {@code BODYSTRUCTURE}, the
     * message's own included. The sync reads every message's structure for its
     * attachments ({@code MimePartExtractor}), and the message then keeps a data
     * source and a multipart over its parts, each part an {@code IMAPBodyPart} with
     * a header set of its own; a nested message besides. Measured at 1.61: the
     * sync's reads added some 4.7 KB to an ordinary message of three parts, past
     * what its parse was charged, which left it kept at 1.33 times its charge.
     */
    static final int STRUCTURE_PART_BYTES = 1280;

    /**
     * The session property, under {@code mail.<protocol>.}, that carries
     * {@code mail.client.imap.open-folder-budget} to the protocol in bytes;
     * {@link BoundedImapStore#install} writes it.
     */
    static final String OPEN_FOLDER_BUDGET_PROPERTY = "voxrox.openfolderbudget";

    /**
     * The session property, under {@code mail.<protocol>.}, that names the setting
     * the open-folder budget was read from, for the log lines that tell the owner
     * what to raise: {@code mail.client.imap.open-folder-budget}, or the Inbox
     * watch's own (#971). {@link BoundedImapStore#install} writes it.
     */
    static final String OPEN_FOLDER_BUDGET_KEY_PROPERTY = "voxrox.openfolderbudgetkey";

    /**
     * The session property, under {@code mail.<protocol>.}, that carries the
     * account's {@link AccountMemoryBudget} to the protocol: the object itself, not
     * a string, so that every session of the account hands its connections the same
     * one. {@link BoundedImapStore#install} writes it, and nothing else reads it.
     */
    static final String ACCOUNT_BUDGET_PROPERTY = "voxrox.accountbudget";

    /** The body sections {@link #isContentSection} counts as content. */
    private static final Pattern CONTENT_SECTION = Pattern.compile("(?i)(\\d+(\\.\\d+)*)?(\\.?TEXT)?");

    /** What Angus starts a response buffer at when it is handed none. */
    private static final int INITIAL_RESPONSE_BYTES = 128;

    /*
     * The budget of the command in progress, started afresh by writeCommand (the
     * greeting, read before any command, gets one of its own), and whether the
     * command's FETCH responses are being read one at a time. No initializers: the
     * constructor reads the greeting through readResponse before any field of this
     * class is initialized, and an initializer would run after that read. Volatile
     * because Angus does not promise that the thread reading a response is the one
     * that sent the command, though today it always is.
     */
    private volatile @Nullable CommandBudget budget;
    private volatile boolean oneAtATime;
    /*
     * What the EXPUNGEs of the folder selected on this connection have cost,
     * started afresh by the SELECT or EXAMINE that selects it. Same initializer and
     * visibility reasoning as the two above.
     */
    private volatile @Nullable SelectionBudget selection;
    /*
     * Whether the command in progress fetches content for a caller that reads it
     * and lets it go (see fetchSectionBody). Same initializer and visibility
     * reasoning as the three above.
     */
    private volatile boolean fetchingContent;
    /*
     * What the open-folder budget is on this connection. Zero while the constructor
     * reads the greeting, before it is assigned; openFolderBudget() reads the
     * default then.
     */
    private final long configuredOpenFolderBudget;
    /*
     * The setting configuredOpenFolderBudget was read from. Null while the
     * constructor reads the greeting, like the budget; openFolderBudgetKey() reads
     * the lanes' then.
     */
    private final @Nullable String configuredOpenFolderBudgetKey;
    /*
     * The account this connection's holdings count against, or null for a session
     * that carries none. Null too while the constructor reads the greeting, which
     * is charged to no account: the connection registers once it exists.
     */
    private final @Nullable AccountMemoryBudget account;
    /*
     * What this connection holds as the account reads it from other threads: what
     * the selected folder keeps plus what the command in progress has been charged
     * (CommandBudget.held). Volatile and republished after every change, so a
     * reader never has to lock this connection.
     */
    private volatile long held;
    /*
     * Whether DONE has gone out for the IDLE in progress (readIdleResponse). Set by
     * the thread that ends the IDLE, read by the one reading it, and cleared as the
     * next IDLE starts. Same initializer reasoning as the fields above.
     */
    private volatile boolean idleEndSent;

    BoundedImapProtocol(String name, String host, int port, Properties props, boolean isSSL, MailLogger logger)
            throws IOException, ProtocolException {
        super(name, host, port, props, isSSL, logger);
        configuredOpenFolderBudget = openFolderBudget(props, name);
        configuredOpenFolderBudgetKey = props.getProperty("mail." + name + "." + OPEN_FOLDER_BUDGET_KEY_PROPERTY);
        account = accountBudget(props, "mail." + name);
        if (account != null) {
            account.opened(this);
        }
    }

    /**
     * The account budget a session carries under {@code prefix} (
     * {@code mail.<protocol>}), or null when it carries none.
     */
    private static @Nullable AccountMemoryBudget accountBudget(Properties props, String prefix) {
        return props.get(prefix + "." + ACCOUNT_BUDGET_PROPERTY) instanceof AccountMemoryBudget shared ? shared : null;
    }

    @Override
    public long heldBytes() {
        return held;
    }

    private void publishHeld() {
        SelectionBudget folder = selection;
        CommandBudget command = budget;
        held = (folder == null ? 0 : folder.kept()) + (command == null ? 0 : command.held());
    }

    /**
     * The open-folder budget a session carries for {@code protocol}, or
     * {@link #DEFAULT_OPEN_FOLDER_BUDGET} when it carries none it can use: a
     * session this backend opens always carries one, written by
     * {@link BoundedImapStore#install} from a value its configuration has already
     * checked to be positive. Anything else falls back to the default rather than
     * failing the connection, since the default is a bound too.
     */
    static long openFolderBudget(Properties props, String protocol) {
        String value = props.getProperty("mail." + protocol + "." + OPEN_FOLDER_BUDGET_PROPERTY);
        if (value == null) {
            return DEFAULT_OPEN_FOLDER_BUDGET;
        }
        try {
            long budget = Long.parseLong(value.trim());
            return budget > 0 ? budget : DEFAULT_OPEN_FOLDER_BUDGET;
        } catch (NumberFormatException e) {
            return DEFAULT_OPEN_FOLDER_BUDGET;
        }
    }

    private long openFolderBudget() {
        long configured = configuredOpenFolderBudget;
        return configured > 0 ? configured : DEFAULT_OPEN_FOLDER_BUDGET;
    }

    private String openFolderBudgetKey() {
        String configured = configuredOpenFolderBudgetKey;
        return configured != null ? configured : ImapProperties.OPEN_FOLDER_BUDGET_KEY;
    }

    /**
     * Every body section Angus fetches comes through here: the content of a message
     * or a part, an attachment in 16 KiB pieces, and the headers of a message or a
     * part. The content goes to a caller that reads it and lets it go, so its data
     * is not charged to the {@link SelectionBudget} (B1-14); the folder's handler
     * takes only flags, UIDs and MODSEQs from the responses. Headers are charged:
     * {@code IMAPMessage} and {@code IMAPBodyPart} keep what they load this way.
     * <p>
     * Which of the two a fetch is goes by the section the client asked for, never
     * by the one the server's answer names. Angus returns the one {@code BODY} a
     * response carries for the message whatever section it names, so a server that
     * labelled the headers it was asked for as content would otherwise have them
     * kept uncharged.
     */
    @Override
    protected BODY fetchSectionBody(int msgno, @Nullable String section, String body) throws ProtocolException {
        fetchingContent = isContentSection(section);
        try {
            return super.fetchSectionBody(msgno, section, body);
        } finally {
            fetchingContent = false;
        }
    }

    /**
     * A refused fetch of content is an error. Angus returns nothing for a tagged
     * {@code NO}, and {@code IMAPInputStream} takes nothing for the end of the
     * part: a server that refuses one block would cut a body, which is stored once
     * read, or a downloaded file, without a word. The responses go to the folder
     * first, as they do for one that is answered, since an {@code EXPUNGE} among
     * them moves its sequence numbers. An answer with less data than was asked for
     * stays the end of the part, because a server's size of it can be wrong.
     */
    @Override
    public Response[] fetch(int msg, String what) throws ProtocolException {
        Response[] responses = super.fetch(msg, what);
        Response end = responses[responses.length - 1];
        if (fetchingContent && end.isNO()) {
            notifyResponseHandlers(responses);
            throw new CommandFailedException(end);
        }
        return responses;
    }

    /**
     * {@link #fetchSectionBody} for a server that speaks IMAP4 rather than
     * IMAP4rev1: the whole message ({@code what} null) or its text is content, its
     * headers are not.
     */
    @Override
    public RFC822DATA fetchRFC822(int msgno, @Nullable String what) throws ProtocolException {
        fetchingContent = what == null || "TEXT".equalsIgnoreCase(what);
        try {
            return super.fetchRFC822(msgno, what);
        } finally {
            fetchingContent = false;
        }
    }

    /**
     * Whether a body section names content rather than headers: the whole message
     * (none), a part's number, or {@code TEXT}, alone or after a part's number —
     * what Angus's {@code IMAPMessage}, {@code IMAPBodyPart} and
     * {@code IMAPInputStream} ask for to read content. Anything else is charged:
     * {@code HEADER}, {@code HEADER.FIELDS (…)}, a part's {@code MIME}, and any
     * section this does not know.
     */
    static boolean isContentSection(@Nullable String section) {
        return section == null || CONTENT_SECTION.matcher(section).matches();
    }

    /**
     * Whether the untagged FETCH responses of the command in progress go one at a
     * time to a caller that keeps what it needs of them and hands them to no
     * response handler — {@code ImapCondstoreCommands.readEach}, which bounds what
     * it keeps itself — and so are not charged to a {@link CommandBudget}. Every
     * other response is, in that command too: not only {@code Protocol.command}'s,
     * but Angus's authentication's, which collects the responses to AUTHENTICATE in
     * a loop of its own.
     */
    void readingOneAtATime(boolean on) {
        oneAtATime = on;
    }

    /**
     * Starts a command, and with it a fresh {@link CommandBudget}. The one place a
     * budget starts over: a command's end is not a response the server can be
     * trusted to mark, since it may send tagged lines that are not the command's
     * own, and every command the client sends — {@code Protocol.command}, the
     * AUTHENTICATE loops, {@code readEach} — begins here. A SELECT or EXAMINE also
     * starts a fresh {@link SelectionBudget}, for the folder it selects, and a
     * CLOSE or UNSELECT ends the one in force: Angus closes a folder with one of
     * the two, and the folder's messages go with it, so what they kept no longer
     * counts against the account.
     */
    @Override
    public String writeCommand(String command, @Nullable Argument args) throws IOException, ProtocolException {
        budget = null;
        if ("SELECT".equalsIgnoreCase(command) || "EXAMINE".equalsIgnoreCase(command)
                || "CLOSE".equalsIgnoreCase(command) || "UNSELECT".equalsIgnoreCase(command)) {
            selection = null;
        }
        publishHeld();
        return super.writeCommand(command, args);
    }

    /**
     * A command's responses stop counting against the account when it returns: its
     * caller has handled them by then and lets them go, and what a folder kept of
     * them is counted as the folder's. Only the account's sum: the command's own
     * budget still runs until the next command starts.
     */
    @Override
    public synchronized Response[] command(String command, @Nullable Argument args) {
        try {
            return super.command(command, args);
        } finally {
            CommandBudget current = budget;
            if (current != null) {
                current.returned();
            }
            publishHeld();
        }
    }

    /**
     * A connection that ends holds nothing, so its account stops counting it.
     * Synchronized as {@code Protocol.disconnect} is, which the call below takes
     * anyway. The budget is read from the session rather than from this class's
     * field: the superclass constructor disconnects when the greeting fails, before
     * the field is assigned, and its own fields are set by then.
     */
    @Override
    public synchronized void disconnect() {
        try {
            super.disconnect();
        } finally {
            AccountMemoryBudget shared = accountBudget(props, prefix);
            if (shared != null) {
                shared.closed(this);
            }
        }
    }

    /** Starts an IDLE, for which no DONE has gone out yet. */
    @Override
    public synchronized void idleStart() throws ProtocolException {
        idleEndSent = false;
        super.idleStart();
    }

    /**
     * Sends DONE, marked as sent before it is written. The reply cannot arrive
     * before the DONE does, so the next IDLE, whose {@link #idleStart} clears the
     * mark, always starts after this; Angus calls this under the folder's lock
     * ({@code IMAPFolder.waitIfIdle}), and handles that reply only under the same
     * lock, besides.
     */
    @Override
    public void idleAbort() {
        idleEndSent = true;
        super.idleAbort();
    }

    /**
     * The next response of an IDLE, with the read timeout counted from the DONE
     * rather than from whenever the read running at the DONE began (#971).
     *
     * <p>
     * While an IDLE runs, Angus reads with the read timeout and ignores a read that
     * times out having transferred nothing ({@code IMAPFolder.handleIdle}, read
     * from the 2.0.5 bytecode): the server owes no answer then. Once DONE has gone
     * out it does not, and the read already running when it went out keeps its own
     * deadline: the last response, or the last read that timed out, plus the read
     * timeout, which can be milliseconds after the DONE. An answer that came within
     * a round trip ended the connection whenever the end of an IDLE landed just
     * before that deadline (Outlook.com, 2026-12-16), which by default the Inbox
     * watch's end met about every other time: it ends an IDLE nine minutes in, nine
     * read timeouts.
     *
     * <p>
     * So a read that times out with nothing read is read again here, without Angus
     * seeing it, unless DONE had already gone out when it began: that one had the
     * whole read timeout after the DONE, and its timeout goes to Angus, which ends
     * the connection. The server gets at least one read timeout after the DONE to
     * answer, and at most two, and while the IDLE runs nothing changes but where
     * the next read starts. Any other response, a failure among them, goes to Angus
     * as it came.
     */
    @Override
    public synchronized @Nullable Response readIdleResponse() {
        while (true) {
            boolean endSentBefore = idleEndSent;
            Response response = super.readIdleResponse();
            if (endSentBefore || response == null || !quietTimeout(response)) {
                return response;
            }
        }
    }

    /**
     * Whether {@code response} is the BYE Angus makes of a read that timed out
     * having transferred nothing: the read {@code IMAPFolder.handleIdle} ignores
     * while an IDLE runs.
     */
    private static boolean quietTimeout(Response response) {
        return response.isBYE() && response.isSynthetic()
                && response.getException() instanceof SocketTimeoutException timeout && timeout.bytesTransferred == 0;
    }

    @Override
    public Response readResponse() throws IOException, ProtocolException {
        Read read;
        try {
            read = readNestingChecked();
        } catch (RuntimeException e) {
            /*
             * A response Angus cannot read leaves the connection mid-response, with the
             * bytes of whatever it was reading still to come, so it must not go back to the
             * pool: the next command would parse the remainder as its own reply. An
             * unchecked exception would leave it there, because ImapFolderExecutor turns
             * one into a MailOperationException and closes only the folder.
             *
             * The refusal from BoundedByteArray arrives this way, and so does the one shape
             * of a literal at the top of the int range that gets past it, both measured: a
             * declared size in 2147483603..2147483631 would overflow the array length
             * inside grow, which the bounded buffer refuses first, and 2147483632 and up
             * overflow the "does it fit" test, so Angus skips the grow and reads past the
             * buffer (IndexOutOfBoundsException) having allocated nothing. A genuine parser
             * fault lands here too and is handled the same way on purpose — the
             * connection's state is unknown either way — with the cause kept for the log.
             * An Error is not caught: the one a parse of hostile input used to raise, a
             * StackOverflowError, is prevented instead, by stopping the parse of a FETCH
             * once it opens more than MAX_NESTING levels and dropping the response.
             */
            log.warn("{} Could not read a response from IMAP server {} ({}). Closing the connection.", LogCategory.IMAP,
                    host, e.toString());
            throw new ImplausibleResponseException("the response could not be read (" + e + ")", e);
        }
        Response response = read.response();
        boolean charged = false;
        if (response instanceof IMAPResponse imapResponse) {
            String refusal = refusal(imapResponse, isEnabled("QRESYNC"));
            if (refusal != null) {
                throw refused(refusal);
            }
            SelectionBudget folder = selection;
            if (folder == null) {
                folder = new SelectionBudget();
                selection = folder;
            }
            String overworked = folder.charge(imapResponse);
            if (overworked != null) {
                throw refused(overworked);
            }
            /*
             * What the folder keeps of a FETCH (B1-14). Not a FETCH that readEach streams
             * to its caller, which goes to no handler, as for the command budget below.
             */
            if (response instanceof FetchResponse fetch && !oneAtATime) {
                long budget = openFolderBudget();
                long before = folder.kept();
                String overkept = folder.chargeKept(keptBytes(fetch, read.wireSize(), fetchingContent), budget,
                        openFolderBudgetKey());
                charged = true;
                if (overkept != null) {
                    throw refused(overkept);
                }
                // Once per selection, so an honest folder nearing the budget shows in the
                // log before it is refused.
                if (before <= budget / 2 && folder.kept() > budget / 2) {
                    log.warn(
                            "{} A folder open on IMAP server {} keeps over half of its {}-byte budget from FETCH "
                                    + "responses ({}); past it the connection is closed.",
                            LogCategory.IMAP, host, budget, openFolderBudgetKey());
                }
            }
        }
        /*
         * Every response is charged, tagged or not, until writeCommand starts the next
         * command: Protocol.command and the AUTHENTICATE loops collect a tagged
         * response whose tag is not their own and read on, so a budget that started
         * over at any tagged line was one a server could reset at will (1.24). The one
         * exception is a FETCH that readEach streams to a caller bounding what it
         * keeps.
         */
        if (!(oneAtATime && response instanceof FetchResponse)) {
            CommandBudget current = budget;
            if (current == null) {
                current = new CommandBudget();
                budget = current;
            }
            long vanished = response instanceof IMAPResponse imapResponse && imapResponse.keyEquals("VANISHED")
                    ? vanishedUids(imapResponse)
                    : 0;
            String overspent = current.charge(read.wireSize(), vanished);
            charged = true;
            if (overspent != null) {
                throw refused(overspent);
            }
        }
        /*
         * And what the account's connections hold together, this one with what it just
         * charged. Checked after this connection's own bounds, so a response past one
         * of them is refused for that, the narrower reason.
         */
        AccountMemoryBudget shared = account;
        if (charged && shared != null) {
            publishHeld();
            String overheld = shared.refusal();
            if (overheld != null) {
                throw refused(overheld);
            }
        }
        return response;
    }

    /**
     * {@code IMAPProtocol.readResponse} with the FETCH parse depth-bounded. Angus's
     * own reads the whole response and then, in the same call, parses a FETCH's
     * items, which is where a {@code BODYSTRUCTURE} and an {@code ENVELOPE} are
     * parsed; this makes the same two calls, the way
     * {@code IMAPProtocol.readResponse} makes them in 2.0.5, with the second one
     * through {@link DepthBoundedFetchResponse}. A FETCH is the only response Angus
     * parses further, and so the only one bounded. A later Angus may read responses
     * differently, so {@code BoundedImapProtocolTest} pins the version.
     */
    private Read readNestingChecked() throws IOException, ProtocolException {
        WireSizedResponse response = new WireSizedResponse(this);
        if (!response.keyEquals("FETCH")) {
            return new Read(response, response.wireSize());
        }
        return new Read(parseFetch(response, getFetchItems(), this, host), response.wireSize());
    }

    /**
     * Angus's parse of a FETCH, stopped once it opens more than
     * {@link #MAX_NESTING} levels: then the response is dropped, with
     * {@link NestedTooDeepException}. A parsed structure with a part whose type
     * would render past {@link #MAX_TYPE_CHARS} is dropped too, with
     * {@link OversizedTypeException}, before anything renders it (B1-20).
     */
    static FetchResponse parseFetch(IMAPResponse response, FetchItem @Nullable [] fetchItems, Protocol protocol,
            String host) throws IOException, ProtocolException {
        FetchResponse fetch = parseBounded(response, fetchItems, protocol, host);
        for (int i = 0; i < fetch.getItemCount(); i++) {
            if (fetch.getItem(i) instanceof BODYSTRUCTURE structure && longestType(structure) > MAX_TYPE_CHARS) {
                log.warn(
                        "{} Dropped a FETCH response from IMAP server {} whose structure gives a part a content type "
                                + "of more than {} characters; the message it describes is left without its structure.",
                        LogCategory.IMAP, host, MAX_TYPE_CHARS);
                throw new OversizedTypeException();
            }
        }
        return fetch;
    }

    private static FetchResponse parseBounded(IMAPResponse response, FetchItem @Nullable [] fetchItems,
            Protocol protocol, String host) throws IOException, ProtocolException {
        try {
            return new DepthBoundedFetchResponse(response, fetchItems, protocol);
        } catch (NestingLimitReached e) {
            log.warn(
                    "{} Dropped a FETCH response from IMAP server {} nested more than {} levels deep; "
                            + "the message it describes is left without its structure.",
                    LogCategory.IMAP, host, MAX_NESTING);
            throw new NestedTooDeepException();
        } catch (NestedGroup e) {
            log.warn(
                    "{} Dropped a FETCH response from IMAP server {} with an address group inside another; "
                            + "the message it describes is left without its envelope or structure.",
                    LogCategory.IMAP, host);
            throw new NestedGroupException();
        } catch (ParseStalled e) {
            log.warn("{} Dropped a FETCH response from IMAP server {} that the parser stopped consuming; "
                    + "the message it describes is left without its structure.", LogCategory.IMAP, host);
            throw new StalledParseException();
        } catch (ParsingException e) {
            IMAPResponse reread = EmptyListsAsNil.of(response);
            if (reread == null) {
                log.warn(
                        "{} IMAP server {} sent a FETCH response the parser rejected ({}); "
                                + "the message it describes is left without the items it carried.",
                        LogCategory.IMAP, host, parseReason(e));
                throw e;
            }
            log.info("{} IMAP server {} wrote an empty list in a message structure, where IMAP has NIL; "
                    + "reading the response again with NIL in its place.", LogCategory.IMAP, host);
            return parseBounded(reread, fetchItems, protocol, host);
        }
    }

    /**
     * Angus's reason for rejecting a response, cut to
     * {@link #MAX_LOGGED_REASON_CHARS}.
     */
    private static String parseReason(ParsingException e) {
        String reason = Objects.requireNonNullElse(e.getMessage(), "no reason given");
        return reason.length() <= MAX_LOGGED_REASON_CHARS
                ? reason
                : reason.substring(0, MAX_LOGGED_REASON_CHARS) + "...";
    }

    /**
     * A response as Angus parsed it, and its length on the wire, which the budget
     * charges.
     */
    private record Read(Response response, int wireSize) {
    }

    /**
     * What a FETCH may leave in the selected folder, as the heap it takes: its
     * bytes on the wire, {@link #PARSED_OBJECT_BYTES} for each object its parse
     * made, numbers included, {@link #COPIED_CHAR_BYTES} for each character of its
     * strings, {@link #RESPONSE_OVERHEAD_BYTES} for the response (B1-14), the
     * headers each charged body item becomes ({@link #headerBytes}, B1-16) in a
     * header set of its own ({@link #HEADER_SET_BYTES}), and
     * {@link #STRUCTURE_PART_BYTES} for each part of a structure, which the sync's
     * read makes into a part (B1-14, reopened at 1.52), and the type each part
     * renders to, another copy at {@link #COPIED_CHAR_BYTES} a character
     * ({@link #typeChars}, B1-20), so a response the header lines would take past
     * the budget is refused before Angus loads them. An upper bound for every shape
     * measured at 1.61, through the sync's own reads: at most 0.88 of the charge,
     * for header lines, and an ordinary message of three parts at 0.71; and at 1.65
     * for the parameters a type renders, at most 0.66, a value of quotes and a long
     * name over a long value under {@link #MAX_TYPE_CHARS} among them.
     * <p>
     * The whole response is charged, whatever was asked for: {@code IMAPFolder}'s
     * fetch gives a message every item a response names, a whole body included,
     * which Angus parses into the message and keeps. The one exception is a fetch
     * of content ({@link #fetchSectionBody}): there Angus hands the body item to
     * the caller and the folder's handler takes no body from any response, so the
     * data of every body item in the command's responses goes uncharged.
     */
    static long keptBytes(FetchResponse fetch, int wireBytes, boolean content) {
        long objects = 0;
        long copiedChars = 0;
        if (fetch instanceof DepthBoundedFetchResponse counted) {
            objects = counted.parsedObjects();
            copiedChars = counted.copiedChars();
        }
        long bytes = wireBytes;
        long headers = 0;
        long parts = 0;
        for (int i = 0; i < fetch.getItemCount(); i++) {
            ByteArray data = switch (fetch.getItem(i)) {
                case BODY body -> body.getByteArray();
                case RFC822DATA rfc822 -> rfc822.getByteArray();
                case BODYSTRUCTURE structure -> {
                    parts += structureParts(structure);
                    copiedChars += typeChars(structure);
                    yield null;
                }
                default -> null;
            };
            if (data == null) {
                continue;
            }
            if (content) {
                bytes -= data.getCount();
            } else {
                headers += HEADER_SET_BYTES + headerBytes(data);
            }
        }
        return Math.max(0, bytes) + objects * PARSED_OBJECT_BYTES + copiedChars * COPIED_CHAR_BYTES
                + parts * STRUCTURE_PART_BYTES + headers + RESPONSE_OVERHEAD_BYTES;
    }

    /**
     * The parts of a structure, itself included, each a part the sync's read of the
     * structure makes ({@link #STRUCTURE_PART_BYTES}). As deep as the parse that
     * made it, which {@link #MAX_NESTING} bounds.
     */
    static long structureParts(BODYSTRUCTURE structure) {
        long parts = 1;
        if (structure.bodies != null) {
            for (BODYSTRUCTURE part : structure.bodies) {
                if (part != null) {
                    parts += structureParts(part);
                }
            }
        }
        return parts;
    }

    /**
     * The characters of the content types the parts of a structure render to, each
     * as {@link #partTypeChars} counts it: a copy the folder keeps, charged as one
     * (B1-20).
     */
    static long typeChars(BODYSTRUCTURE structure) {
        long chars = partTypeChars(structure);
        if (structure.bodies != null) {
            for (BODYSTRUCTURE part : structure.bodies) {
                if (part != null) {
                    chars += typeChars(part);
                }
            }
        }
        return chars;
    }

    /** The longest type any part of a structure renders to. */
    static long longestType(BODYSTRUCTURE structure) {
        long longest = partTypeChars(structure);
        if (structure.bodies != null) {
            for (BODYSTRUCTURE part : structure.bodies) {
                if (part != null) {
                    longest = Math.max(longest, longestType(part));
                }
            }
        }
        return longest;
    }

    /**
     * An upper bound on the characters of the type one part renders to, as Angus
     * renders it — {@code new ContentType(type, subtype, cParams).toString()}, in
     * {@code IMAPMessage.getContentType} for a message and in the constructor of
     * {@code IMAPBodyPart} for each of its parts (read from Angus 2.0.5). Counted
     * the way Jakarta Mail 2.1.5's {@code ParameterList.toString} writes a value it
     * holds as a plain string, which a parameter the server named plainly is:
     * longer than 60 characters, split into segments of 60, each with the name
     * again and {@link #TYPE_SEGMENT_CHARS}; a quote, a backslash, a CR or an LF
     * escaped, a space or a tab possibly preceded by a fold's CR LF, and a CR or an
     * LF possibly followed by the space {@code MimeUtility} makes safe with. A
     * value the server encoded (RFC 2231) is written as it came, unsplit, which the
     * wire bytes and the copy charge already pay for; it is counted here by its
     * decoded value, which is the most this can see.
     */
    private static long partTypeChars(BODYSTRUCTURE part) {
        long chars = 1L + length(part.type) + length(part.subtype);
        ParameterList params = part.cParams;
        if (params == null) {
            return chars;
        }
        for (Enumeration<String> names = params.getNames(); names.hasMoreElements();) {
            String name = names.nextElement();
            String value = Objects.requireNonNullElse(params.get(name), "");
            long segments = Math.max(1, (value.length() + 59) / 60);
            chars += segments * (name.length() + TYPE_SEGMENT_CHARS);
            for (int i = 0; i < value.length(); i++) {
                chars += switch (value.charAt(i)) {
                    case '"', '\\' -> 2;
                    case ' ', '\t' -> 3;
                    case '\r', '\n' -> 5;
                    default -> 1;
                };
            }
        }
        return chars;
    }

    private static int length(@Nullable String s) {
        return s == null ? 0 : s.length();
    }

    /**
     * What Jakarta Mail keeps of the header block at the start of a body item, past
     * its bytes on the wire (B1-16): {@link #HEADER_LINE_BYTES} for each header and
     * the block's bytes twice more. A folder's handler loads every body item it is
     * handed into {@code InternetHeaders} — a header section as the message's
     * headers, anything else through {@code MimeMessage.parse}, which loads the
     * headers at its start the same way — and {@code InternetHeaders.load} makes
     * each line that does not start with a space or a tab an
     * {@code InternetHeader}, keeping the line as a string and its name, up to the
     * colon or the whole line, as another, until the first empty line
     * ({@link #headerBlock}).
     */
    static long headerBytes(ByteArray data) {
        return headerBytes(data.getBytes(), data.getStart(), data.getStart() + data.getCount());
    }

    /**
     * {@link #headerBytes(ByteArray)} for the bytes from {@code start} to
     * {@code end}: what parsing the header block at their start into
     * {@code InternetHeaders} keeps, past the bytes themselves. Also charges the
     * untouched send's draft, which {@code MimeMessage} loads the same way (B1-18).
     */
    static long headerBytes(byte[] bytes, int start, int end) {
        HeaderBlock block = headerBlock(bytes, start, end);
        return block.headers() * HEADER_LINE_BYTES + 2L * block.length();
    }

    /**
     * The header block at the start of {@code bytes} from {@code start} to
     * {@code end}, as {@code InternetHeaders.load} reads it: the headers it makes,
     * one for each line before the first empty one that does not start with a space
     * or a tab, and the block's length. Lines are split the way
     * {@code LineInputStream} splits them — at an LF, a CR LF, a CR CR LF, or a CR
     * alone — since a line end it splits at and this did not would hide a header,
     * and a CR CR LF read as two ends would end the block early. The first line
     * counts whatever it starts with: {@code load} keeps a folded first line as a
     * header of its own, and one of spaces alone as none, the one place this counts
     * one more.
     */
    static HeaderBlock headerBlock(byte[] bytes, int start, int end) {
        long headers = 0;
        int i = start;
        while (i < end) {
            int line = i;
            while (i < end && bytes[i] != '\n' && bytes[i] != '\r') {
                i++;
            }
            if (i == line) {
                break;
            }
            if (line == start || (bytes[line] != ' ' && bytes[line] != '\t')) {
                headers++;
            }
            i = afterLineEnd(bytes, i, end);
        }
        return new HeaderBlock(headers, i - start);
    }

    /** What {@link #headerBlock} found. */
    record HeaderBlock(long headers, int length) {
    }

    /**
     * Where the line end at {@code i} stops, as {@code LineInputStream} reads it.
     */
    private static int afterLineEnd(byte[] bytes, int i, int end) {
        if (i >= end || bytes[i] == '\n') {
            return Math.min(i + 1, end);
        }
        if (i + 1 < end && bytes[i + 1] == '\n') {
            return i + 2;
        }
        if (i + 2 < end && bytes[i + 1] == '\r' && bytes[i + 2] == '\n') {
            return i + 3;
        }
        return i + 1;
    }

    private ImplausibleResponseException refused(String reason) {
        log.warn("{} Refused an implausible response from IMAP server {}: {}. Closing the connection.",
                LogCategory.IMAP, host, reason);
        return new ImplausibleResponseException(reason);
    }

    /**
     * The buffer Angus reads the next response into: the one it was given for a
     * body fetch, or a fresh one of the size Angus would have made itself, in
     * either case bounded. Angus reads only {@code getBytes()} and
     * {@code getCount()} back off it, so wrapping the caller's buffer keeps its
     * backing array in use and changes nothing else.
     * <p>
     * It must be non-null: {@code ResponseInputStream.readResponse} makes a plain
     * {@code ByteArray} of its own for a null, which no bound would reach.
     */
    @Override
    protected ByteArray getResponseBuffer() {
        ByteArray reused = super.getResponseBuffer();
        return reused == null
                ? new BoundedByteArray(new byte[INITIAL_RESPONSE_BYTES], 0, INITIAL_RESPONSE_BYTES)
                : new BoundedByteArray(reused.getBytes(), reused.getStart(), reused.getCount());
    }

    /**
     * A response buffer that will not grow past {@link #MAX_RESPONSE_BYTES}. Both
     * of Angus's growth paths run through here: the doubling that reads a long
     * line, and the one jump to a literal's declared size, which is the one a
     * server chooses.
     */
    static final class BoundedByteArray extends ByteArray {

        BoundedByteArray(byte[] bytes, int start, int count) {
            super(bytes, start, count);
        }

        @Override
        public void grow(int increment) {
            int current = getBytes().length;
            // Subtraction rather than current + increment, which overflows for exactly
            // the increments this refuses.
            if (increment < 0 || current > MAX_RESPONSE_BYTES - increment) {
                throw new OversizedResponseException(current, increment);
            }
            super.grow(increment);
        }
    }

    /**
     * A response as Angus reads it, before a FETCH's items are parsed, with its
     * length on the wire. A subclass because the length is Angus's protected field.
     */
    static final class WireSizedResponse extends IMAPResponse {

        WireSizedResponse(Protocol protocol) throws IOException, ProtocolException {
            super(protocol);
        }

        /** The response's length as read, literals included. */
        int wireSize() {
            return size;
        }
    }

    /**
     * A FETCH as Angus 2.0.5 parses it, counting the levels the parse opens as it
     * opens them, and stopping it with {@link NestingLimitReached} past
     * {@link #MAX_NESTING} — before the recursion can come near the end of the
     * stack (B1-10).
     * <p>
     * The count is taken from Angus's parser itself rather than from a scan of the
     * bytes beforehand. Three scans in turn modelled how Angus tokenizes a FETCH —
     * quoted strings, literals, a {@code BODY} section, then each item's own
     * reading — and each was bypassed by the next reading it did not model: a
     * {@code "} where the scan saw a string and Angus a flag or a NIL (reopened at
     * 1.24 and 1.31). Here nothing is modelled about where data ends: the parser
     * consumes every byte through the methods overridden below, and they see what
     * it consumes as structure and what as data.
     * <p>
     * Every recursion of the parse in 2.0.5 starts by consuming a {@code (}: a
     * {@code BODYSTRUCTURE} with {@code readByte}, a body-extension list with
     * {@code skip(1)}, an address with {@code readByte}. So:
     * <ul>
     * <li><b>Lists.</b> A {@code (} consumed by {@code readByte}, {@code skip} or
     * {@code isNextNonSpace} opens a level; a {@code )} consumed by
     * {@code readByte} or {@code isNextNonSpace} closes one. Within the parse each
     * such close ends a list the same frame opened, so the count is the lists open
     * at once. The one {@code )} that is data to Angus, the byte {@code BODY}
     * consumes after its section, can only come at the top of the FETCH list, and
     * the count stops at zero, so it can hide one level at most. The lists
     * {@code readStringList} reads are data — it opens them by moving the index,
     * not through these methods — so the {@code )} it consumes with
     * {@code isNextNonSpace} is not counted either.</li>
     * <li><b>Address groups.</b> An address opens and closes its own list before
     * the next address recurses inside its group, so the lists open at once do not
     * grow with groups nested inside groups, and 10,000 of them overflow the stack.
     * An address is a {@code (}, four {@code readString}s and a {@code )}, and
     * starts or ends a group exactly when the fourth, the host, is NIL; each such
     * address is counted. Nothing Angus consumes says where a group ends, but every
     * group of a list ends when the list does: the recursion happens only inside
     * the list's own loop, where the count of lists never drops below the list's
     * level, and it has returned by the time the list's {@code )} is consumed. So
     * the addresses counted are forgotten once the count of lists drops below the
     * level they were counted at, and an envelope's groups do not add up with the
     * next envelope's.</li>
     * <li><b>Groups inside groups.</b> A counted address with a NIL mailbox ends a
     * group and one with a mailbox starts one. A group that starts while another of
     * its list is open stops the parse with {@link NestedGroup} (B1-17): Angus
     * builds a group's address from its members' text after reading them, so each
     * level of nesting held the whole subtree's text again — 200 levels, 4,487
     * bytes on the wire, held 264,513 characters — inside the parse, before any
     * bound on a response could refuse it. RFC 5322 has no group inside a group.
     * The parse stops at the inner group's {@code )}, before Angus reads its
     * members. Open groups are forgotten with the list, as the count above is, so a
     * group a list leaves open does not carry into the next.</li>
     * <li><b>Progress.</b> Every one of these methods notes whether the parse has
     * consumed anything since the last; {@link #MAX_STALLED_CALLS} in a row without
     * a byte consumed stop it with {@link ParseStalled} (B1-15).</li>
     * </ul>
     * The bound is on the two together. A miscount can only be one way that
     * matters: a level counted that Angus did not open costs an honest response at
     * worst, and a level opened uncounted is what the above rules out for 2.0.5.
     * <p>
     * No field has an initializer: {@code FetchResponse}'s constructor parses,
     * through these overrides, before an initializer would run.
     */
    static final class DepthBoundedFetchResponse extends FetchResponse {

        /** Lists open in the parse. */
        private int depth;
        /** Addresses read with a NIL host: group starts and ends. */
        private int groupMarkers;
        /** Inside {@code readStringList}, whose list is data. */
        private int inStringList;
        /**
         * Where the parse is in what may be an address: 0 none, 1 after its {@code (},
         * 2 to 5 after its first to fourth string.
         */
        private int addressStage;
        private boolean addressMailboxNil;
        private boolean addressHostNil;
        /** The lowest level of lists at which an address now counted was read. */
        private int groupLevel;
        /** Groups started and not yet ended in the list being read. */
        private int openGroups;
        /**
         * Where the last call left the parse, and how many calls in a row left it
         * there.
         */
        private int lastIndex;
        private int stalledCalls;
        /**
         * Objects the parse has made: every string, byte array and list it read, and
         * every list it opened (an address, a structure, an envelope). What a folder
         * keeps of a FETCH costs per object far more than per byte on the wire, so the
         * selection budget charges this count (B1-14). Counted, not modelled, for the
         * reason the depth is: every object Angus 2.0.5 makes from a FETCH comes out of
         * one of these methods. A list read with {@code readStringList} counts once
         * here and each of its strings once in {@code readString} or
         * {@code readAtomString}, which it calls; {@code readSimpleList} reads its
         * items itself, so they count there. A number read counts as one too
         * ({@code readNumber}, {@code readLong}): a UID item read as nothing but a
         * number makes an entry in the folder's UID table, 64 bytes, which a charge by
         * its bytes alone left at six times the charge (B1-14, reopened at 1.52;
         * measured at 1.61).
         */
        private long parsedObjects;
        /**
         * Characters of the strings the parse read, each counted once more inside an
         * open address group, which {@link #keptBytes} charges a second copy of
         * ({@link #COPIED_CHAR_BYTES}).
         */
        private long copiedChars;

        DepthBoundedFetchResponse(IMAPResponse response, FetchItem @Nullable [] fetchItems, Protocol protocol)
                throws IOException, ProtocolException {
            super(response, fetchItems, protocol);
        }

        /** What the parse made, as {@link #parsedObjects} counts it. */
        long parsedObjects() {
            return parsedObjects;
        }

        /** The characters the parse read, as {@link #copiedChars} counts them. */
        long copiedChars() {
            return copiedChars;
        }

        @Override
        public byte readByte() {
            byte b = super.readByte();
            if (b == '(') {
                open();
                addressStage = 1;
            } else {
                if (b == ')') {
                    close();
                }
                addressStage = 0;
            }
            progress();
            return b;
        }

        @Override
        public void skip(int count) {
            for (int i = index; i < Math.min(size, index + count); i++) {
                if (buffer[i] == '(') {
                    open();
                }
            }
            addressStage = 0;
            super.skip(count);
            progress();
        }

        @Override
        public boolean isNextNonSpace(char c) {
            boolean consumed = super.isNextNonSpace(c);
            if (consumed && inStringList == 0) {
                if (c == '(') {
                    open();
                } else if (c == ')') {
                    close();
                    if (addressStage == 5 && addressHostNil) {
                        groupLevel = groupMarkers == 0 ? depth : Math.min(groupLevel, depth);
                        groupMarkers++;
                        checkBound();
                        if (!addressMailboxNil) {
                            if (openGroups > 0) {
                                throw new NestedGroup();
                            }
                            openGroups++;
                        } else if (openGroups > 0) {
                            openGroups--;
                        }
                    }
                }
            }
            addressStage = 0;
            progress();
            return consumed;
        }

        @Override
        public @Nullable String readString() {
            String read = super.readString();
            if (addressStage >= 1 && addressStage <= 4) {
                if (addressStage == 3) {
                    addressMailboxNil = read == null;
                } else if (addressStage == 4) {
                    addressHostNil = read == null;
                }
                addressStage++;
            } else {
                addressStage = 0;
            }
            progress();
            return made(copied(read));
        }

        @Override
        public @Nullable String readString(char delim) {
            return made(copied(super.readString(delim)));
        }

        @Override
        public @Nullable String readAtom() {
            return made(copied(super.readAtom()));
        }

        @Override
        public @Nullable String readAtomString() {
            return made(copied(super.readAtomString()));
        }

        @Override
        public int readNumber() {
            parsedObjects++;
            return super.readNumber();
        }

        @Override
        public long readLong() {
            parsedObjects++;
            return super.readLong();
        }

        @Override
        public @Nullable ByteArray readByteArray() {
            return made(super.readByteArray());
        }

        /**
         * A FETCH's {@code FLAGS}, the one list Angus reads this way: each item counts
         * twice, since {@code Flags} keeps a user flag in a table keyed by its
         * lower-cased copy, a second string whenever the flag has a capital — measured
         * at 1.49, 134 bytes a flag against some 80 for every other object.
         */
        @Override
        public String @Nullable [] readSimpleList() {
            String[] read = super.readSimpleList();
            if (read != null) {
                parsedObjects += 1 + 2L * read.length;
                for (String item : read) {
                    copied(item);
                }
            }
            return read;
        }

        @Override
        public String @Nullable [] readStringList() {
            inStringList++;
            addressStage = 0;
            try {
                return made(super.readStringList());
            } finally {
                inStringList--;
            }
        }

        @Override
        public String @Nullable [] readAtomStringList() {
            inStringList++;
            addressStage = 0;
            try {
                return made(super.readAtomStringList());
            } finally {
                inStringList--;
            }
        }

        private <T> @Nullable T made(@Nullable T read) {
            if (read != null) {
                parsedObjects++;
            }
            return read;
        }

        /**
         * Counts a string's characters for the copy {@link #keptBytes} charges, twice
         * inside an open address group, whose address repeats its members' text.
         */
        private @Nullable String copied(@Nullable String read) {
            if (read != null) {
                copiedChars += (long) read.length() * (openGroups > 0 ? 2 : 1);
            }
            return read;
        }

        private void open() {
            depth++;
            parsedObjects++;
            checkBound();
        }

        private void close() {
            if (depth > 0) {
                depth--;
            }
            if (depth < groupLevel) {
                groupMarkers = 0;
                groupLevel = 0;
                openGroups = 0;
            }
        }

        private void progress() {
            if (index != lastIndex) {
                lastIndex = index;
                stalledCalls = 0;
            } else if (++stalledCalls > MAX_STALLED_CALLS) {
                throw new ParseStalled();
            }
        }

        private void checkBound() {
            if (depth + groupMarkers > MAX_NESTING) {
                throw new NestingLimitReached();
            }
        }
    }

    /**
     * Thrown from inside Angus's parse by {@link DepthBoundedFetchResponse}, whose
     * overrides cannot declare a checked exception; {@link #parseFetch} turns it
     * into {@link NestedTooDeepException}, and it must not escape this class. No
     * stack trace: it is thrown on purpose, from up to {@link #MAX_NESTING} levels
     * down.
     */
    static final class NestingLimitReached extends RuntimeException {

        NestingLimitReached() {
            super("nested past " + MAX_NESTING + " levels", null, false, false);
        }
    }

    /**
     * Thrown from inside Angus's parse by {@link DepthBoundedFetchResponse} at an
     * address group that starts inside another; {@link #parseFetch} turns it into
     * {@link NestedGroupException}, and it must not escape this class. No stack
     * trace, as for {@link NestingLimitReached}.
     */
    static final class NestedGroup extends RuntimeException {

        NestedGroup() {
            super("an address group inside another", null, false, false);
        }
    }

    /**
     * Thrown from inside Angus's parse by {@link DepthBoundedFetchResponse} when it
     * stops consuming the response; {@link #parseFetch} turns it into
     * {@link StalledParseException}, and it must not escape this class. No stack
     * trace, as for {@link NestingLimitReached}.
     */
    static final class ParseStalled extends RuntimeException {

        ParseStalled() {
            super("no byte consumed in " + MAX_STALLED_CALLS + " calls", null, false, false);
        }
    }

    /**
     * Thrown from {@link BoundedByteArray#grow}, which cannot declare a checked
     * exception. {@link #readResponse()} turns it into the connection-closing
     * {@link ImplausibleResponseException}; it must not escape this class.
     */
    static final class OversizedResponseException extends RuntimeException {

        OversizedResponseException(int current, int increment) {
            super("a response asking to grow " + current + " bytes by " + increment + " past " + MAX_RESPONSE_BYTES);
        }
    }

    /**
     * Why the response must not reach Angus, or {@code null} when it may. Reads a
     * copy, so the response Angus goes on to parse is untouched.
     */
    static @Nullable String refusal(IMAPResponse response, boolean qresyncEnabled) {
        if (response.keyEquals("EXISTS")) {
            int count = response.getNumber();
            return count < 0 || count > MAX_MESSAGES ? "EXISTS " + count + " is outside 0.." + MAX_MESSAGES : null;
        }
        if (!response.keyEquals("VANISHED")) {
            return null;
        }
        if (!qresyncEnabled) {
            // RFC 7162 §3.2.10: the EARLIER form answers a QRESYNC SELECT or UID FETCH
            // (VANISHED), the other replaces EXPUNGE once QRESYNC is enabled. A client
            // that never enabled it has asked for neither.
            return "VANISHED on a connection that never enabled QRESYNC";
        }
        IMAPResponse copy = new IMAPResponse(response);
        boolean earlier;
        long bound;
        long count;
        try {
            // The two shapes Angus acts on: "(EARLIER) set" in a SELECT reply, a bare
            // set anywhere else. Any other parenthesized list gets the larger bound.
            earlier = copy.readAtomStringList() != null;
            bound = earlier ? MAX_EARLIER_VANISHED_UIDS : MAX_LIVE_VANISHED_UIDS;
            count = uidCount(copy.readAtom(), bound);
        } catch (RuntimeException e) {
            // Angus's reader runs off the end of a truncated line ("* VANISHED" and
            // nothing else), as it would on the original once Angus parsed it.
            return "VANISHED that cannot be parsed (" + e.getClass().getSimpleName() + ")";
        }
        if (count < 0) {
            return "VANISHED with a malformed UID set";
        }
        return count > bound
                ? "VANISHED " + (earlier ? "(EARLIER) " : "") + "names more than " + bound + " UIDs"
                : null;
    }

    /**
     * How many UIDs Angus would expand the set into, read with Angus's own parser
     * so the two cannot disagree; {@code bound + 1} once it passes the bound, and
     * -1 for a set Angus would size wrongly. A descending range is that case: Angus
     * counts it negative, then writes nothing for it, which under-sizes the array
     * for the ranges around it.
     */
    private static long uidCount(@Nullable String uids, long bound) {
        UIDSet[] sets = UIDSet.parseUIDSets(uids);
        if (sets == null || sets.length == 0) {
            return -1;
        }
        long count = 0;
        for (UIDSet set : sets) {
            if (set.start < 1 || set.end < set.start) {
                return -1;
            }
            long size = set.end - set.start + 1;
            if (size > bound - count) {
                return bound + 1;
            }
            count += size;
        }
        return count;
    }

    /**
     * How many UIDs a VANISHED response names, read the way {@link #refusal} reads
     * it — so a response it let through parses here too — and counted only up to
     * one past {@link #MAX_COMMAND_VANISHED_UIDS}, which is all the budget needs.
     */
    static long vanishedUids(IMAPResponse response) {
        IMAPResponse copy = new IMAPResponse(response);
        try {
            copy.readAtomStringList();
            return Math.max(0, uidCount(copy.readAtom(), MAX_COMMAND_VANISHED_UIDS));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /**
     * What one command's responses have cost so far (B1-8): each response its bytes
     * on the wire plus {@link #RESPONSE_OVERHEAD_BYTES}, and the UIDs its VANISHED
     * names. A new one per command, started by {@link #writeCommand}, so nothing
     * carries over from one command into the next and nothing the server sends can
     * start one over.
     */
    static final class CommandBudget {

        private long bytes;
        private long vanishedUids;
        private long held;

        /**
         * What the account counts of this command: what it was charged until it
         * returned, and after that only what arrives later. The budget itself runs on
         * until the next command, since its end is not something the server can be
         * trusted to mark.
         */
        long held() {
            return held;
        }

        /**
         * The command has returned: its caller has handled its responses and lets them
         * go, and what a folder kept of them is the folder's to count.
         */
        void returned() {
            held = 0;
        }

        /** Charges one untagged response: the reason to refuse it, or null. */
        @Nullable
        String charge(int wireBytes, long vanished) {
            bytes += wireBytes + (long) RESPONSE_OVERHEAD_BYTES;
            held += wireBytes + (long) RESPONSE_OVERHEAD_BYTES;
            vanishedUids += vanished;
            if (bytes > MAX_COMMAND_BYTES) {
                return "one command's responses passed " + MAX_COMMAND_BYTES + " bytes";
            }
            if (vanishedUids > MAX_COMMAND_VANISHED_UIDS) {
                return "one command's VANISHED responses named more than " + MAX_COMMAND_VANISHED_UIDS + " UIDs";
            }
            return null;
        }
    }

    /**
     * What the EXPUNGEs of one selected folder have cost Angus so far (B1-13), in
     * steps of the pass {@code MessageCache.expungeMessage} makes over its array:
     * each EXPUNGE, and each UID a live VANISHED names, charged the length that
     * array may have reached — the largest EXISTS since the folder was selected,
     * plus the expunged entries Angus keeps in it until the folder closes. An upper
     * bound: Angus ignores an EXPUNGE past its count, and a VANISHED UID it does
     * not know. A new one per selection, started by {@link #writeCommand} for a
     * SELECT or EXAMINE, so it spans every command sent to the open folder.
     * <p>
     * It also sums what the folder keeps of the FETCH responses it is handed, as
     * {@link #keptBytes} estimates it (B1-14).
     */
    static final class SelectionBudget {

        private long largestExists;
        private long expunged;
        private long steps;
        private long kept;

        /** What the folder keeps of its FETCH responses so far, in estimated bytes. */
        long kept() {
            return kept;
        }

        /**
         * Charges what one FETCH leaves in the folder against {@code budget}, read from
         * the setting {@code key}: the reason to refuse it, or null.
         */
        @Nullable
        String chargeKept(long bytes, long budget, String key) {
            kept += bytes;
            return kept > budget
                    ? "the FETCH responses kept since the folder was selected passed its budget of " + budget
                            + " bytes (" + key + ")"
                    : null;
        }

        /** Charges one untagged response: the reason to refuse it, or null. */
        @Nullable
        String charge(IMAPResponse response) {
            if (response.keyEquals("EXISTS")) {
                largestExists = Math.max(largestExists, response.getNumber());
                return null;
            }
            long count;
            if (response.keyEquals("EXPUNGE")) {
                count = 1;
            } else if (response.keyEquals("VANISHED")) {
                count = liveVanishedUids(response);
            } else {
                return null;
            }
            steps += count * (largestExists + expunged);
            expunged += count;
            return steps > MAX_SELECTION_EXPUNGE_STEPS
                    ? "the EXPUNGE responses since the folder was selected passed " + MAX_SELECTION_EXPUNGE_STEPS
                            + " steps of the message cache"
                    : null;
        }
    }

    /**
     * The UIDs of a live VANISHED — the form that replaces EXPUNGE once QRESYNC is
     * enabled, and the only one Angus expunges messages for; zero for the EARLIER
     * form, which answers a SELECT or UID FETCH, and for a response that does not
     * parse. Called after {@link #refusal}, which has bounded the set.
     */
    static long liveVanishedUids(IMAPResponse response) {
        IMAPResponse copy = new IMAPResponse(response);
        try {
            if (copy.readAtomStringList() != null) {
                return 0;
            }
            return Math.max(0, uidCount(copy.readAtom(), MAX_LIVE_VANISHED_UIDS));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /**
     * A response refused by {@link #refusal}; see the class for why it is an
     * IOException.
     */
    static final class ImplausibleResponseException extends IOException {
        ImplausibleResponseException(String reason) {
            super(MailFailureCause.REFUSED_RESPONSE_MARKER + ": " + reason);
        }

        ImplausibleResponseException(String reason, Throwable cause) {
            super(MailFailureCause.REFUSED_RESPONSE_MARKER + ": " + reason, cause);
        }
    }

    /**
     * A FETCH nested past {@link #MAX_NESTING}, dropped with its parse stopped
     * there; see the class for why it is a ProtocolException.
     */
    static final class NestedTooDeepException extends ProtocolException {
        NestedTooDeepException() {
            super("Dropped an IMAP FETCH response nested more than " + MAX_NESTING + " levels deep");
        }
    }

    /**
     * A FETCH with an address group inside another, dropped with its parse stopped
     * there (B1-17); a ProtocolException for the same reason as
     * {@link NestedTooDeepException}.
     */
    static final class NestedGroupException extends ProtocolException {
        NestedGroupException() {
            super("Dropped an IMAP FETCH response with an address group inside another");
        }
    }

    /**
     * A FETCH whose structure gives a part a type past {@link #MAX_TYPE_CHARS},
     * dropped once parsed and before anything renders it (B1-20); a
     * ProtocolException for the same reason as {@link NestedTooDeepException}.
     */
    static final class OversizedTypeException extends ProtocolException {
        OversizedTypeException() {
            super("Dropped an IMAP FETCH response whose structure gives a part a content type of more than "
                    + MAX_TYPE_CHARS + " characters");
        }
    }

    /**
     * A FETCH whose parse stopped consuming it, dropped there (B1-15); a
     * ProtocolException for the same reason as {@link NestedTooDeepException}.
     */
    static final class StalledParseException extends ProtocolException {
        StalledParseException() {
            super("Dropped an IMAP FETCH response whose parse made no progress in " + MAX_STALLED_CALLS + " calls");
        }
    }
}
