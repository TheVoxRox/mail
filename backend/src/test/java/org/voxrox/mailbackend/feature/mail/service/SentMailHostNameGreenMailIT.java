package org.voxrox.mailbackend.feature.mail.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.voxrox.mailbackend.core.init.StorageContextInitializer;
import org.voxrox.mailbackend.feature.account.dto.AccountCreateRequest;
import org.voxrox.mailbackend.feature.account.dto.MailServerSettings;
import org.voxrox.mailbackend.feature.account.entity.AccountEntity;
import org.voxrox.mailbackend.feature.account.repository.AccountRepository;
import org.voxrox.mailbackend.feature.account.service.AccountService;
import org.voxrox.mailbackend.feature.mail.dto.DraftRequest;
import org.voxrox.mailbackend.feature.mail.dto.MailRequest;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetup;

/**
 * A sent message names no computer, on either send path (IMAP/SMTP audit
 * B1-29). Both paths deliver over SMTPS to GreenMail through the production
 * session and transport: a new message ({@code sendEmailAsync}) and an
 * untouched draft fetched back from Drafts ({@code sendDraftAsync}).
 * <p>
 * GreenMail writes {@code Received: from <client address> (HELO <name>)} into
 * what it delivers, so the name the client gave in {@code EHLO} is read off the
 * delivered message, as a recipient would read it from a server that does the
 * same. The rest of the message is what the client wrote, and it must not carry
 * the computer's name either; before the fix the {@code Message-ID} did, as
 * {@code <…@computer-name>}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "mail.client.sync.initial-delay=PT1H", "mail.test-context=SentMailHostNameGreenMailIT"})
@ContextConfiguration(initializers = StorageContextInitializer.class)
class SentMailHostNameGreenMailIT {

    private static final Path DATA_DIR = Path.of("target", "test-tmp", "SentMailHostNameGreenMailIT").toAbsolutePath()
            .normalize();

    private static final String EMAIL = "sender-it@greenmail.local";
    private static final String LOGIN = "sender-user";
    private static final String PASSWORD = "sender-password";
    private static final String RECIPIENT = "recipient@greenmail.local";
    private static final Duration AWAIT_TIMEOUT = Duration.ofSeconds(15);
    private static final Pattern HELO = Pattern.compile("\\(HELO ([^)]*)\\)");

    static {
        try {
            // Before the extension below opens GreenMail's TLS listeners: the backend
            // reaches a mail server over TLS only, and checks its name (audit B1-4).
            TestTls.install();
            deleteRecursively(DATA_DIR);
            Files.createDirectories(DATA_DIR.resolve("logs"));
            System.setProperty("app.data-dir", DATA_DIR.toString());
            System.setProperty("logging.file.name", DATA_DIR.resolve("logs").resolve("mail.log").toString());
            System.setProperty("spring.security.oauth2.client.registration.google.client-id", "dummy-client-id");
            System.setProperty("spring.security.oauth2.client.registration.google.client-secret",
                    "dummy-client-secret");
            System.setProperty("spring.security.oauth2.client.registration.microsoft.client-id", "dummy-client-id");
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * IMAPS for Drafts and Sent, SMTPS for the send; started once for the class.
     */
    @RegisterExtension
    static GreenMailExtension greenMail = new GreenMailExtension(
            new ServerSetup[]{new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_IMAPS),
                    new ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTPS)})
            .withPerMethodLifecycle(false);

    @AfterAll
    static void clearSystemProperties() {
        System.clearProperty("app.data-dir");
        System.clearProperty("logging.file.name");
        System.clearProperty("spring.security.oauth2.client.registration.google.client-id");
        System.clearProperty("spring.security.oauth2.client.registration.google.client-secret");
        System.clearProperty("spring.security.oauth2.client.registration.microsoft.client-id");
    }

    @Autowired
    private AccountService accountService;
    @Autowired
    private AccountRepository accountRepository;
    @Autowired
    private SmtpMessageService smtpMessageService;
    @Autowired
    private DraftPersistenceService draftPersistenceService;
    @Autowired
    private MessageService messageService;

    private AccountEntity account;

    @BeforeEach
    void setUpAccount() throws Exception {
        greenMail.setUser(EMAIL, LOGIN, PASSWORD);
        // Before any folder listing, so the roles resolve by name (GreenMail
        // advertises no SPECIAL-USE).
        createFolders("Drafts", "Sent");
        account = accountRepository.findByEmail(EMAIL).orElseGet(() -> {
            MailServerSettings imap = new MailServerSettings("127.0.0.1", greenMail.getImaps().getPort(), true);
            MailServerSettings smtp = new MailServerSettings("127.0.0.1", greenMail.getSmtps().getPort(), true);
            accountService.createAccount(
                    new AccountCreateRequest("Sender IT", null, EMAIL, null, imap, smtp, LOGIN, PASSWORD));
            return accountRepository.findByEmail(EMAIL).orElseThrow();
        });
    }

    @Test
    @DisplayName("A new message names no computer, in EHLO or in what it writes")
    void newMessageNamesNoComputer() throws Exception {
        String subject = "New message " + UUID.randomUUID();

        smtpMessageService.sendEmailAsync(account.getId(),
                new MailRequest(RECIPIENT, null, null, subject, "**Markdown**, so two parts", List.of(), null, null),
                "send-new", null);

        assertNamesNoComputer(awaitDelivered(subject));
    }

    @Test
    @DisplayName("An untouched draft names no computer, in EHLO or in the Message-ID its send mints")
    void untouchedDraftNamesNoComputer() throws Exception {
        String subject = "Draft " + UUID.randomUUID();
        DraftPersistenceService.DraftIdentity draft = draftPersistenceService.acceptDraftSave(account.getId(),
                new DraftRequest(RECIPIENT, null, null, subject, "Saved, then sent", List.of(), null, null), null);
        draftPersistenceService.saveDraftAsync(account.getId(), null, draft);
        await(() -> messageService.getByStableId(draft.stableId()).isPresent() ? Optional.of(true) : Optional.empty());

        smtpMessageService.sendDraftAsync(account.getId(), draft.stableId(), "send-draft");

        assertNamesNoComputer(awaitDelivered(subject));
    }

    private static void assertNamesNoComputer(MimeMessage delivered) throws Exception {
        String[] received = delivered.getHeader("Received");
        assertThat(received).as("GreenMail's Received header").hasSize(1);
        Matcher helo = HELO.matcher(received[0]);
        assertThat(helo.find()).as("HELO in %s", received[0]).isTrue();
        assertThat(helo.group(1)).isEqualTo(SmtpTransportFactory.EHLO_NAME);

        assertThat(delivered.getMessageID()).matches(MimeMessageBuilderTest.UUID_AT_VOXROX);

        // What the client wrote: the message without the two lines GreenMail puts on
        // top
        // (the Received line names the client address, which a reverse lookup of the
        // loopback may answer with the computer's name).
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        delivered.writeTo(out, new String[]{"Received", "Return-Path"});
        String written = out.toString(StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        InetAddress local = InetAddress.getLocalHost();
        for (String name : List.of(local.getHostName(), local.getCanonicalHostName())) {
            assertThat(written).as("the computer's name %s", name).doesNotContain(name.toLowerCase(Locale.ROOT));
        }
    }

    /**
     * The message delivered over SMTP with this subject; drafts and Sent copies
     * carry no Received.
     */
    private static MimeMessage awaitDelivered(String subject) {
        return await(() -> Arrays.stream(greenMail.getReceivedMessages()).filter(message -> {
            try {
                return message.getHeader("Received") != null && subject.equals(message.getSubject());
            } catch (MessagingException e) {
                throw new IllegalStateException(e);
            }
        }).findFirst());
    }

    private static <T> T await(Supplier<Optional<T>> probe) {
        long deadline = System.nanoTime() + AWAIT_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Optional<T> value = probe.get();
            if (value.isPresent()) {
                return value.get();
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while awaiting a send", e);
            }
        }
        throw new AssertionError("Not delivered within " + AWAIT_TIMEOUT);
    }

    private static void createFolders(String... names) throws Exception {
        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        try (Store store = Session.getInstance(props).getStore("imaps")) {
            store.connect("127.0.0.1", greenMail.getImaps().getPort(), LOGIN, PASSWORD);
            for (String name : names) {
                Folder folder = store.getFolder(name);
                if (!folder.exists()) {
                    folder.create(Folder.HOLDS_MESSAGES);
                }
            }
        }
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (Files.notExists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(item -> {
                try {
                    Files.deleteIfExists(item);
                } catch (Exception e) {
                    throw new IllegalStateException("Failed to delete test path " + item, e);
                }
            });
        }
    }
}
