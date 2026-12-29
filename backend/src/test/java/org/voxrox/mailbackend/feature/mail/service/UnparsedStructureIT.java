package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.Store;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.unit.DataSize;
import org.voxrox.mailbackend.core.config.mail.ImapProperties;
import org.voxrox.mailbackend.feature.mail.dto.AttachmentResponse;
import org.voxrox.mailbackend.feature.mail.dto.MessageProtection;
import org.voxrox.mailbackend.util.MimePartExtractor;
import org.voxrox.mailbackend.util.MimePartExtractor.BodyText;

/**
 * A part the server names a multipart or a message without describing what is
 * in it (IMAP/SMTP audit B1-35). Angus builds no parts for it, and asked for
 * its content it fetches the whole part and parses it in memory, whatever its
 * size. Such a part is a file here. Each one below has data that parses, so
 * reading it would show in what is listed. GreenMail writes every structure
 * itself and cannot be made to describe one.
 */
class UnparsedStructureIT {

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

    private static final String ENVELOPE = "(NIL \"x\" NIL NIL NIL NIL NIL NIL NIL NIL)";
    private static final String TEXT = "(\"text\" \"plain\" NIL NIL NIL \"7bit\" 5 1)";
    private static final String HTML = "(\"text\" \"html\" NIL NIL NIL \"7bit\" 5 1)";

    /**
     * Two parts and a signature's type, so that every walk would find something.
     */
    private static final String MULTIPART_DATA = """
            --b
            Content-Type: text/plain

            inner
            --b
            Content-Type: application/pkcs7-signature; name=inner.p7s

            x
            --b--
            """.replace("\n", "\r\n");
    private static final String MESSAGE_DATA = """
            Content-Type: multipart/related; boundary=b

            --b
            Content-Type: text/plain

            inner
            --b
            Content-Type: image/png
            Content-ID: <pic@x>

            x
            --b--
            """.replace("\n", "\r\n");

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
        store = Session.getInstance(props).getStore("imaps");
        store.connect("127.0.0.1", SERVER.port(), "jan.novak@example.com", "secret");
        SERVER.answerOpenWith("* 1 EXISTS");
    }

    @AfterEach
    void disconnect() throws Exception {
        store.close();
    }

    @AfterAll
    static void tearDown() throws IOException {
        SERVER.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"mixed", "signed", "alternative"})
    @DisplayName("A message that is a multipart without parts is one file")
    void aWholeMessage(String subtype) throws Exception {
        Message message = message(multipart(subtype), "TEXT", MULTIPART_DATA);

        assertThat(files(message)).containsExactly("1 unnamed multipart/" + subtype);
        assertThat(texts(message)).isEmpty();
        assertThat(MimePartExtractor.protectionOf(message)).isEqualTo(MessageProtection.NONE);
    }

    @Test
    @DisplayName("A part that is a multipart without parts is a file beside the text")
    void aPart() throws Exception {
        Message message = message("(" + TEXT + multipart("mixed") + " \"mixed\")", "2", MULTIPART_DATA);

        assertThat(files(message)).containsExactly("2 unnamed multipart/mixed");
        assertThat(texts(message)).containsExactly("Hello");
    }

    @Test
    @DisplayName("It takes the place of neither the text of a multipart/related nor a form of an alternative")
    void isNoText() throws Exception {
        assertThat(files(message("(" + multipart("mixed") + TEXT + " \"related\")", "1", MULTIPART_DATA)))
                .containsExactly("1 unnamed multipart/mixed");
        assertThat(files(message(
                "(" + multipart("mixed") + "(\"text\" \"x-amp-html\" NIL NIL NIL \"7bit\" 5 1)" + " \"alternative\")",
                "1", MULTIPART_DATA))).containsExactly("1 unnamed multipart/mixed", "2 unnamed text/x-amp-html");
    }

    @Test
    @DisplayName("It is a file also where a part of the mail program's own is expected")
    void isNoControlPart() throws Exception {
        assertThat(files(message("(" + TEXT + multipart("mixed") + " \"report\")", "2", MULTIPART_DATA)))
                .containsExactly("2 unnamed multipart/mixed");
        assertThat(files(message("(" + multipart("mixed") + TEXT + " \"encrypted\")", "1", MULTIPART_DATA)))
                .containsExactly("1 unnamed multipart/mixed");
    }

    @Test
    @DisplayName("A message described without an envelope is a file, and its text and pictures are not read")
    void aMessage() throws Exception {
        String nested = "(\"message\" \"rfc822\" NIL NIL NIL \"7bit\" " + MESSAGE_DATA.length() + ")";
        String pdf = "(\"application\" \"pdf\" NIL NIL NIL \"7bit\" 5)";

        Message textless = message("(" + pdf + nested + " \"mixed\")", "2", MESSAGE_DATA);
        assertThat(files(textless)).containsExactly("1 unnamed.pdf application/pdf", "2 unnamed.eml message/rfc822");
        assertThat(texts(textless)).isEmpty();

        Message withHtml = message("(" + HTML + nested + " \"mixed\")", "2", MESSAGE_DATA);
        assertThat(MimePartExtractor.collectInlineImages(withHtml, Set.of("pic@x")).images()).isEmpty();
    }

    @Test
    @DisplayName("A picture inside a multipart without parts is not read either")
    void aPictureInAMultipart() throws Exception {
        String parts = MESSAGE_DATA.substring(MESSAGE_DATA.indexOf("--b"));
        Message message = message("(" + HTML + multipart("related") + " \"mixed\")", "2", parts);

        assertThat(MimePartExtractor.collectInlineImages(message, Set.of("pic@x")).images()).isEmpty();
    }

    @Test
    @DisplayName("A message described in full after such a one still gives the body")
    void aMessageAfterIt() throws Exception {
        String unparsed = "(\"message\" \"rfc822\" NIL NIL NIL \"7bit\" 9)";
        String parsed = "(\"message\" \"rfc822\" NIL NIL NIL \"7bit\" 9 " + ENVELOPE + " " + TEXT + " 1)";
        Message message = message("(" + unparsed + parsed + " \"mixed\")", "1", "\r\n");

        assertThat(texts(message)).containsExactly("Hello");
    }

    private static String multipart(String subtype) {
        return "(\"multipart\" \"" + subtype + "\" (\"boundary\" \"b\") NIL NIL \"7bit\" " + MULTIPART_DATA.length()
                + ")";
    }

    /** The message of a structure; every section but the given one is a text. */
    private Message message(String structure, String section, String data) throws Exception {
        SERVER.answerFetchOf("ENVELOPE", "* 1 FETCH (ENVELOPE " + ENVELOPE + " RFC822.SIZE 100)");
        SERVER.answerFetchOf("BODYSTRUCTURE", "* 1 FETCH (BODYSTRUCTURE " + structure + ")");
        for (String other : List.of("TEXT", "1", "2", "2.1", "2.TEXT")) {
            String answer = other.equals(section) ? data : "Hello";
            SERVER.answerFetchOf("[" + other + "]",
                    "* 1 FETCH (BODY[" + other + "]<0> {" + answer.length() + "}\r\n" + answer + ")");
        }
        Folder inbox = store.getFolder("INBOX");
        inbox.open(Folder.READ_ONLY);
        return inbox.getMessage(1);
    }

    private static List<String> files(Message message) throws Exception {
        return MimePartExtractor.extractAttachmentMetadata(message, "").stream().map(UnparsedStructureIT::shown)
                .toList();
    }

    private static String shown(AttachmentResponse file) {
        return file.partPath() + " " + file.fileName() + " " + file.contentType();
    }

    private static List<String> texts(Message message) throws Exception {
        return MimePartExtractor.extractBody(message).texts().stream().map(BodyText::text).toList();
    }
}
