package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Properties;
import java.util.Set;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.Store;

import org.eclipse.angus.mail.util.DecodingException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.unit.DataSize;
import org.voxrox.mailbackend.core.config.mail.ImapProperties;
import org.voxrox.mailbackend.util.MimePartExtractor;
import org.voxrox.mailbackend.util.MimePartExtractor.BodyText;

/**
 * A server that refuses one block of a part with a {@code NO} and goes on.
 * Angus takes that for the end of the part, and the body, stored once read,
 * would stay without the rest. GreenMail refuses no block.
 */
class RefusedFetchIT {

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

    /** What Angus asks for at a time. */
    private static final int BLOCK = 16 * 1024;
    private static final String PLAIN = "(\"text\" \"plain\" NIL NIL NIL \"7bit\" 5 1)";

    private Store store;

    @BeforeEach
    void connect() throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        ImapTransportSecurity.configure(props, "imaps", true, new MailTlsContext().socketFactory());
        ImapSocketTimeouts.configure(props, "imaps",
                new ImapProperties(993, Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5), "imaps",
                        "imap", Duration.ofSeconds(1), Duration.ofMinutes(5), DataSize.ofMegabytes(64),
                        DataSize.ofMegabytes(96)));
        Session session = Session.getInstance(props);
        BoundedImapStore.install(session, "imaps", DataSize.ofMegabytes(64), ImapProperties.OPEN_FOLDER_BUDGET_KEY,
                new AccountMemoryBudget(DataSize.ofMegabytes(96).toBytes(), 1L));
        store = session.getStore("imaps");
        store.connect("127.0.0.1", SERVER.port(), "jan.novak@example.com", "secret");
        SERVER.answerOpenWith("* 2 EXISTS");
    }

    @AfterEach
    void disconnect() throws Exception {
        store.close();
    }

    @AfterAll
    static void tearDown() throws IOException {
        SERVER.close();
    }

    /**
     * The first block ends on a group of four characters of base64 with the one
     * start, so what came decodes, and inside a group with the other.
     */
    @ParameterizedTest
    @ValueSource(strings = {"", "\r\n"})
    @DisplayName("Of the HTML beside a plain text: the read fails, and shows neither a piece nor the plain text")
    void ofTheHtml(String start) throws Exception {
        Message message = message("alternative", "\"text\" \"html\" NIL NIL NIL \"base64\"", start);
        assertThat(MimePartExtractor.extractBody(message).texts()).extracting(BodyText::isHtml).containsExactly(true);

        SERVER.refuseFetchOf("[2]<" + BLOCK + ".");

        assertRefused(() -> MimePartExtractor.extractBody(message));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\r\n"})
    @DisplayName("Of a picture: the read fails, and the message is not shown without it")
    void ofAPicture(String start) throws Exception {
        Message message = message("related", "\"image\" \"png\" NIL \"<pic@x>\" NIL \"base64\"", start);
        // Its headers are not asked for: the server would give none here.
        assertThat(MimePartExtractor.collectInlineImages(message, Set.of("pic@x")).images()).hasSize(1);

        SERVER.refuseFetchOf("[2]<" + BLOCK + ".");

        assertRefused(() -> MimePartExtractor.collectInlineImages(message, Set.of("pic@x")));
    }

    @Test
    @DisplayName("Of the first block: the text is not taken for an empty one")
    void ofTheFirstBlock() throws Exception {
        Message message = message("mixed", "\"application\" \"pdf\" NIL NIL NIL \"base64\"", "");
        SERVER.refuseFetchOf("[1]<0.");

        assertRefused(() -> MimePartExtractor.extractBody(message));
    }

    @Test
    @DisplayName("Of a file: the download fails and does not end early")
    void ofADownload() throws Exception {
        Message message = message("mixed", "\"application\" \"pdf\" NIL NIL NIL \"base64\"", "");
        SERVER.refuseFetchOf("[2]<" + BLOCK + ".");

        try (InputStream file = MimePartExtractor.decodedStream(((Multipart) message.getContent()).getBodyPart(1))) {
            assertRefused(file::readAllBytes);
        }
    }

    @Test
    @DisplayName("What the server says of the folder beside its refusal still counts, once")
    void anExpungeBesideIt() throws Exception {
        SERVER.answerOpenWith("* 3 EXISTS");
        Message message = message("mixed", "\"application\" \"pdf\" NIL NIL NIL \"base64\"", "");
        Message other = message.getFolder().getMessage(2);
        Message last = message.getFolder().getMessage(3);
        SERVER.refuseFetchOf("[1]<0.", "* 2 EXPUNGE");

        assertRefused(() -> MimePartExtractor.extractBody(message));
        assertThat(other.isExpunged()).isTrue();
        assertThat(last.isExpunged()).isFalse();
    }

    /**
     * How an untouched draft is read before it is sent. Cut short, it would go out
     * so, and the whole one would be deleted.
     */
    @Test
    @DisplayName("Of a draft read whole: the read fails and gives no shorter draft")
    void ofAWholeMessage() throws Exception {
        Message message = message("mixed", "\"application\" \"pdf\" NIL NIL NIL \"base64\"", "");
        String block = "x".repeat(BLOCK);
        SERVER.answerFetchOf("[]<0.", "* 1 FETCH (BODY[]<0> {" + BLOCK + "}\r\n" + block + ")");
        SERVER.answerFetchOf("[]<" + BLOCK + ".", "* 1 FETCH (BODY[]<" + BLOCK + "> {4}\r\nrest)");
        ByteArrayOutputStream whole = new ByteArrayOutputStream();
        message.writeTo(whole);
        assertThat(whole.size()).isEqualTo(BLOCK + 4);

        SERVER.refuseFetchOf("[]<" + BLOCK + ".");

        assertRefused(() -> message.writeTo(new ByteArrayOutputStream()));
    }

    @Test
    @DisplayName("On a server of IMAP4 alone: of a whole message and of its text")
    void onAnOlderServer() throws Exception {
        SERVER.speakRev1(false);
        try {
            store.close();
            connect();
            Message message = message("mixed", "\"application\" \"pdf\" NIL NIL NIL \"base64\"", "");
            SERVER.answerFetchOf("BODYSTRUCTURE", "* 1 FETCH (BODYSTRUCTURE " + PLAIN + ")");
            SERVER.answerFetchOf("RFC822.TEXT", "* 1 FETCH (RFC822.TEXT {5}\r\nHello)");
            assertThat(MimePartExtractor.extractBody(message).texts()).extracting(BodyText::text)
                    .containsExactly("Hello");

            SERVER.refuseFetchOf("RFC822.TEXT");
            assertThatThrownBy(() -> MimePartExtractor.extractBody(message)).hasMessageContaining("cannot give that");

            SERVER.refuseFetchOf("RFC822");
            assertThatThrownBy(() -> message.writeTo(new ByteArrayOutputStream()))
                    .hasMessageContaining("cannot give that");
        } finally {
            SERVER.answerFetchOf("RFC822.TEXT");
            SERVER.speakRev1(true);
        }
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable read) {
        assertThatThrownBy(read).isInstanceOf(IOException.class).isNotInstanceOf(DecodingException.class)
                .hasMessageContaining("cannot give that");
    }

    /** "Hello" and a second part of two blocks of base64, {@code start} first. */
    private Message message(String subtype, String second, String start) throws MessagingException {
        String data = start + ("A".repeat(76) + "\r\n").repeat(400);
        SERVER.answerFetchOf("ENVELOPE",
                "* 1 FETCH (ENVELOPE (NIL \"x\" NIL NIL NIL NIL NIL NIL NIL NIL) RFC822.SIZE 100)");
        SERVER.answerFetchOf("BODYSTRUCTURE", "* 1 FETCH (BODYSTRUCTURE (" + PLAIN + "(" + second + " " + data.length()
                + (second.contains("text") ? " 400" : "") + ") \"" + subtype + "\"))");
        SERVER.answerFetchOf("[1]", "* 1 FETCH (BODY[1]<0> {5}\r\nHello)");
        SERVER.answerFetchOf("[2]<0.", block(0, data.substring(0, BLOCK)));
        SERVER.answerFetchOf("[2]<" + BLOCK + ".", block(BLOCK, data.substring(BLOCK)));
        SERVER.refuseFetchOf("nothing");
        Folder inbox = store.getFolder("INBOX");
        inbox.open(Folder.READ_ONLY);
        return inbox.getMessage(1);
    }

    private static String block(int origin, String data) {
        return "* 1 FETCH (BODY[2]<" + origin + "> {" + data.length() + "}\r\n" + data + ")";
    }
}
