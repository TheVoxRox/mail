package org.voxrox.mailbackend.feature.mail.service;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import org.jspecify.annotations.Nullable;

/**
 * An IMAP server written for the test: it speaks just enough of the protocol
 * for the backend to log in, list INBOX and open it, and it answers the open
 * with whatever lines the test hands it. Those are the responses no real server
 * sends and GreenMail cannot be made to — a message count or a UID range sized
 * to exhaust the client's heap (IMAP/SMTP audit B1-3) — and one a real server
 * does send that GreenMail cannot either, since it writes every structure
 * itself: Seznam's, with an empty parameter list
 * ({@code EmptyParameterListIT}).
 * <p>
 * It listens over TLS with {@link TestTls}'s certificate, because the backend
 * connects to nothing else (audit B1-4), or with a certificate chain a test
 * builds itself, from the first byte or behind STARTTLS ({@link #implicitTls},
 * {@link #startTls}): the server that sends its leaf without the intermediate
 * ({@code LeafOnlyChainIT}). On request it offers IDLE and announces whatever
 * the test hands it during one ({@link #offerIdle}), answers the end of one
 * late or never ({@link #answerIdleEndAfter}), or ends the session under a
 * folder open ({@link #endSessionAtNextOpen}). The mailbox it describes is
 * always INBOX, in whichever case the test lists it ({@link #listInboxAs}),
 * empty unless the lines say otherwise; every command it does not know gets a
 * plain {@code OK}, which is enough for the handful the backend sends around a
 * sync.
 */
final class HostileImapServer implements AutoCloseable {

    private final ServerSocket server;
    /**
     * Upgrades a cleartext connection on STARTTLS; {@code null} when the listener
     * is TLS itself.
     */
    private final @Nullable SSLSocketFactory startTls;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private volatile String baseCapabilities = "IMAP4rev1";
    private volatile String inboxName = "INBOX";
    private volatile List<String> openResponse = List.of();
    private volatile int uidListing;
    private volatile boolean uidListingOneMessage;
    private volatile List<String> uidListingPadding = List.of();
    private volatile List<String> authenticateResponse = List.of();
    private volatile List<String> fetchResponse = List.of();
    private volatile Map<String, List<String>> fetchResponseOf = Map.of();
    private volatile @Nullable String refusedFetch;
    private volatile List<String> refusedFetchResponse = List.of();
    /** What an IDLE is answered with; {@code null} while IDLE is not offered. */
    private volatile @Nullable List<String> idleResponse;
    /**
     * The text of the BYE the next open ends its session with; {@code null} when
     * none waits.
     */
    private @Nullable String openBye;
    private final AtomicInteger opens = new AtomicInteger();
    private volatile CountDownLatch idleAnnouncement = new CountDownLatch(0);
    /** How long the answer to DONE waits; {@code null} for one that never comes. */
    private volatile @Nullable Duration idleEndDelay = Duration.ZERO;
    private final AtomicInteger idlesStarted = new AtomicInteger();

    HostileImapServer() throws IOException {
        this(TestTls.serverSocketFactory().createServerSocket(0, 50, InetAddress.getLoopbackAddress()), null);
    }

    private HostileImapServer(ServerSocket server, @Nullable SSLSocketFactory startTls) {
        this.server = server;
        this.startTls = startTls;
        threads.execute(this::acceptLoop);
    }

    /**
     * A server presenting the key and certificate chain of {@code identity}'s key
     * manager from the first byte, as {@code imaps} does.
     */
    static HostileImapServer implicitTls(SSLContext identity) throws IOException {
        return new HostileImapServer(
                identity.getServerSocketFactory().createServerSocket(0, 50, InetAddress.getLoopbackAddress()), null);
    }

    /**
     * A server that greets in cleartext, offers {@code STARTTLS}, and presents
     * {@code identity}'s chain once the client takes it up.
     */
    static HostileImapServer startTls(SSLContext identity) throws IOException {
        return new HostileImapServer(new ServerSocket(0, 50, InetAddress.getLoopbackAddress()),
                identity.getSocketFactory());
    }

    int port() {
        return server.getLocalPort();
    }

    /**
     * The spelling every later LIST and LSUB gives the Inbox, INBOX until a test
     * says otherwise; Outlook.com's is "Inbox". The name means the same folder in
     * any case (RFC 3501, section 5.1).
     */
    void listInboxAs(String name) {
        inboxName = name;
    }

    /**
     * Untagged lines every later EXAMINE or SELECT is answered with, after the ones
     * describing an empty INBOX — so a count in them is the one the client ends up
     * with.
     */
    void answerOpenWith(String... lines) {
        openResponse = List.of(lines);
    }

    /**
     * Answers the next EXAMINE or SELECT, on whichever connection it comes, with
     * {@code * BYE text} and nothing else, and closes that connection: a server
     * ending the session under the open, as Outlook.com does to a session whose
     * OAuth token has expired. Opens after it are answered as usual.
     */
    synchronized void endSessionAtNextOpen(String text) {
        openBye = text;
    }

    /**
     * EXAMINE and SELECT commands received so far, the ones ended by a BYE
     * included.
     */
    int opens() {
        return opens.get();
    }

    private synchronized @Nullable String takeOpenBye() {
        String text = openBye;
        openBye = null;
        return text;
    }

    /**
     * From the next connection on, offers {@code IDLE}, and answers every IDLE with
     * its continuation and then, once the test calls {@link #announceIdle}, these
     * untagged lines, while it waits for the client's {@code DONE} — what a server
     * announces to the connection that watches the Inbox (#971). Held back so the
     * test chooses when they arrive, rather than racing what the client does as it
     * opens the folder.
     */
    void offerIdle(String... lines) {
        idleAnnouncement = new CountDownLatch(1);
        idleResponse = List.of(lines);
    }

    /**
     * Sends {@link #offerIdle}'s lines, on the IDLE running and on every later one.
     */
    void announceIdle() {
        idleAnnouncement.countDown();
    }

    /** Stops offering {@code IDLE}, from the next connection on. */
    void offerNoIdle() {
        idleResponse = null;
    }

    /**
     * Answers the client's {@code DONE} that long after it arrives, or, with
     * {@code null}, never: a server slow to end an IDLE, and one whose connection
     * died while it idled. At once until a test says otherwise.
     */
    void answerIdleEndAfter(@Nullable Duration delay) {
        idleEndDelay = delay;
    }

    /** IDLE commands the server has sent its continuation for. */
    int idlesStarted() {
        return idlesStarted.get();
    }

    /**
     * How many messages every later {@code UID FETCH} lists, one
     * {@code * n FETCH (UID n)} each — the answer to the sync's UID listing for a
     * folder that size (IMAP/SMTP audit B1-8). Zero answers with nothing but the
     * completion.
     */
    void listUids(int count) {
        uidListing = count;
        uidListingOneMessage = false;
    }

    /**
     * Like {@link #listUids}, but every line names sequence number 1, each time
     * with a new UID — one message the server keeps renaming, which a folder's
     * response handler records a UID-table entry for per line (IMAP/SMTP audit
     * B1-8, reopened at 1.24).
     */
    void listUidsOfOneMessage(int count) {
        uidListing = count;
        uidListingOneMessage = true;
    }

    /**
     * Untagged lines every later {@code UID FETCH} sends ahead of its listing —
     * responses a listing read one at a time does not hand to its caller.
     */
    void padUidListingWith(String... lines) {
        uidListingPadding = List.of(lines);
    }

    /**
     * From the next connection on, offers {@code AUTH=PLAIN}, so the client signs
     * in with {@code AUTHENTICATE PLAIN} rather than {@code LOGIN}, and answers it
     * with these untagged lines before the completion. Angus collects the responses
     * to AUTHENTICATE in a loop of its own, outside {@code Protocol.command}
     * (IMAP/SMTP audit B1-8). Called with nothing, it stops offering the mechanism.
     */
    void authenticateWith(String... lines) {
        authenticateResponse = List.of(lines);
    }

    /**
     * Untagged lines every later {@code FETCH} by sequence number is answered with
     * before its completion, whatever it asked for — a body section, say, under
     * whichever section name the test chooses (IMAP/SMTP audit B1-14).
     */
    void answerFetchWith(String... lines) {
        fetchResponse = List.of(lines);
    }

    /**
     * Untagged lines a later {@code FETCH} by sequence number is answered with when
     * what it asks for names {@code item}, in place of {@link #answerFetchWith}'s —
     * a structure for {@code BODYSTRUCTURE}, a body section for {@code [1]} — so
     * each read a message takes can get an answer of its own. Called with no lines,
     * it stops answering that item apart.
     */
    void answerFetchOf(String item, String... lines) {
        Map<String, List<String>> answers = new LinkedHashMap<>(fetchResponseOf);
        if (lines.length == 0) {
            answers.remove(item);
        } else {
            answers.put(item, List.of(lines));
        }
        fetchResponseOf = Collections.unmodifiableMap(answers);
    }

    /**
     * Answers every later {@code FETCH} by sequence number that names {@code item}
     * with these untagged lines and a {@code NO}: a server that will not give one
     * block of a part, {@code [2]<16384.} say, and goes on.
     */
    void refuseFetchOf(String item, String... lines) {
        refusedFetchResponse = List.of(lines);
        refusedFetch = item;
    }

    /**
     * From the next connection on, a server of IMAP4rev1 or of IMAP4 alone, which
     * the client asks for a whole message or its text by another item, and not in
     * blocks.
     */
    void speakRev1(boolean rev1) {
        baseCapabilities = rev1 ? "IMAP4rev1" : "IMAP4";
    }

    private String capabilities(Socket socket) {
        String capabilities = startTls != null && !(socket instanceof SSLSocket)
                ? baseCapabilities + " STARTTLS"
                : baseCapabilities;
        if (idleResponse != null) {
            capabilities += " IDLE";
        }
        return authenticateResponse.isEmpty() ? capabilities : capabilities + " AUTH=PLAIN";
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket socket : open) {
            closeQuietly(socket);
        }
        threads.shutdownNow();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                open.add(client);
                threads.execute(() -> serve(client));
            } catch (IOException e) {
                // Closed by close(); anything else ends the test's server the same way.
                return;
            }
        }
    }

    private void serve(Socket client) {
        Socket socket = client;
        try {
            BufferedReader in = reader(socket);
            OutputStream out = socket.getOutputStream();
            send(out, List.of("* OK [CAPABILITY " + capabilities(socket) + "] test server ready"));
            String line;
            String authenticating = null;
            String idling = null;
            while ((line = in.readLine()) != null) {
                if (idling != null) {
                    // The client's DONE; nothing else may follow an IDLE (RFC 2177).
                    Duration delay = idleEndDelay;
                    if (delay != null) {
                        Thread.sleep(delay);
                        send(out, List.of(idling + " OK IDLE terminated"));
                    }
                    idling = null;
                    continue;
                }
                if (authenticating != null) {
                    // The client's SASL response to the "+" below; any credentials do.
                    List<String> lines = new ArrayList<>(authenticateResponse);
                    lines.add(authenticating + " OK [CAPABILITY " + capabilities(socket) + "] authenticated");
                    send(out, lines);
                    authenticating = null;
                    continue;
                }
                String[] parts = line.split(" ", 3);
                String tag = parts[0];
                String command = parts.length > 1 ? parts[1].toUpperCase(Locale.ROOT) : "";
                String arguments = parts.length > 2 ? parts[2] : "";
                if (command.equals("STARTTLS") && startTls != null && !(socket instanceof SSLSocket)) {
                    // Nothing follows the command until the client has read this, so the
                    // reader holds no byte of the handshake.
                    send(out, List.of(tag + " OK begin TLS now"));
                    SSLSocket tls = (SSLSocket) startTls.createSocket(socket, null, true);
                    // This overload makes the server end, which checks no hostname. Naming
                    // an algorithm changes nothing while the server asks for no client
                    // certificate, and it is what CodeQL's java/unsafe-cert-trust looks
                    // for: the rule knows server mode only on SSLEngine, so it reads every
                    // SSLSocket as a client.
                    SSLParameters parameters = tls.getSSLParameters();
                    parameters.setEndpointIdentificationAlgorithm("HTTPS");
                    tls.setSSLParameters(parameters);
                    tls.startHandshake();
                    open.add(tls);
                    socket = tls;
                    in = reader(tls);
                    out = tls.getOutputStream();
                    continue;
                }
                List<String> idle = idleResponse;
                if (command.equals("IDLE") && idle != null) {
                    idling = tag;
                    send(out, List.of("+ idling"));
                    idlesStarted.incrementAndGet();
                    if (idleAnnouncement.await(30, TimeUnit.SECONDS)) {
                        send(out, idle);
                    }
                    continue;
                }
                if (command.equals("AUTHENTICATE")) {
                    authenticating = tag;
                    send(out, List.of("+ "));
                    continue;
                }
                if (command.equals("EXAMINE") || command.equals("SELECT")) {
                    opens.incrementAndGet();
                    String bye = takeOpenBye();
                    if (bye != null) {
                        // No tagged answer: the session ends here, and the finally closes it.
                        send(out, List.of("* BYE " + bye));
                        return;
                    }
                }
                send(out, answer(tag, command, arguments, socket));
                if (command.equals("LOGOUT")) {
                    return;
                }
            }
        } catch (IOException e) {
            // The client hung up, which is what a client refusing a response or a
            // certificate does.
        } catch (InterruptedException e) {
            // close() shuts the threads down while one waits to announce.
            Thread.currentThread().interrupt();
        } finally {
            closeQuietly(socket);
            closeQuietly(client);
            open.remove(socket);
            open.remove(client);
        }
    }

    private static BufferedReader reader(Socket socket) throws IOException {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), US_ASCII));
    }

    private List<String> answer(String tag, String command, String arguments, Socket socket) {
        return switch (command) {
            case "CAPABILITY" -> List.of("* CAPABILITY " + capabilities(socket), tag + " OK done");
            case "LOGIN" -> List.of(tag + " OK [CAPABILITY " + capabilities(socket) + "] logged in");
            case "LIST",
                    "LSUB" ->
                List.of(arguments.endsWith("\"\"")
                        ? "* " + command + " (\\Noselect) \"/\" \"\""
                        : "* " + command + " (\\HasNoChildren) \"/\" " + inboxName, tag + " OK done");
            case "STATUS" ->
                List.of("* STATUS INBOX (MESSAGES 0 RECENT 0 UIDNEXT 1 UIDVALIDITY 1 UNSEEN 0)", tag + " OK done");
            case "EXAMINE", "SELECT" -> {
                List<String> lines = new ArrayList<>(List.of("* FLAGS (\\Seen \\Flagged \\Answered)", "* 0 EXISTS",
                        "* 0 RECENT", "* OK [UIDVALIDITY 1] UIDs valid", "* OK [UIDNEXT 1] predicted"));
                lines.addAll(openResponse);
                lines.add(tag + " OK [" + (command.equals("EXAMINE") ? "READ-ONLY" : "READ-WRITE") + "] done");
                yield lines;
            }
            case "UID" ->
                arguments.toUpperCase(Locale.ROOT).startsWith("FETCH") ? uidListing(tag) : List.of(tag + " OK done");
            case "FETCH" -> {
                String refused = refusedFetch;
                if (refused != null && arguments.toUpperCase(Locale.ROOT).contains(refused)) {
                    List<String> lines = new ArrayList<>(refusedFetchResponse);
                    lines.add(tag + " NO cannot give that");
                    yield lines;
                }
                List<String> lines = new ArrayList<>(fetchAnswer(arguments));
                lines.add(tag + " OK done");
                yield lines;
            }
            case "LOGOUT" -> List.of("* BYE logging out", tag + " OK done");
            default -> List.of(tag + " OK done");
        };
    }

    private List<String> fetchAnswer(String arguments) {
        String asked = arguments.toUpperCase(Locale.ROOT);
        for (Map.Entry<String, List<String>> answer : fetchResponseOf.entrySet()) {
            if (asked.contains(answer.getKey().toUpperCase(Locale.ROOT))) {
                return answer.getValue();
            }
        }
        return fetchResponse;
    }

    private List<String> uidListing(String tag) {
        int count = uidListing;
        boolean oneMessage = uidListingOneMessage;
        List<String> lines = new ArrayList<>(uidListingPadding);
        for (int n = 1; n <= count; n++) {
            lines.add("* " + (oneMessage ? 1 : n) + " FETCH (UID " + n + ")");
        }
        lines.add(tag + " OK done");
        return lines;
    }

    private static void send(OutputStream out, List<String> lines) throws IOException {
        StringBuilder text = new StringBuilder();
        for (String line : lines) {
            text.append(line).append("\r\n");
        }
        out.write(text.toString().getBytes(US_ASCII));
        out.flush();
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // Already closed, which is the point.
        }
    }
}
