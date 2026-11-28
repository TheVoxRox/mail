package org.voxrox.mailbackend.feature.mail.service;

import java.io.InputStream;
import java.util.UUID;

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/**
 * A message this application writes, whose {@code Message-ID} names no computer
 * (IMAP/SMTP audit B1-29).
 * <p>
 * {@link MimeMessage#updateMessageID()} takes the part after the {@code @} from
 * {@code InternetAddress.getLocalAddress}, which falls back to
 * {@code InetAddress.getLocalHost()} when the session sets neither
 * {@code mail.from} nor {@code mail.host}, and until B1-30 no session here set
 * either; the session a draft is built in still sets neither. So every message
 * sent went out as {@code <…@computer-name>}: every recipient keeps that
 * header, and every reply quotes it in {@code In-Reply-To} and
 * {@code References}. The id here is a random UUID under the application's
 * domain, the form a draft's identity was already minted in.
 * <p>
 * The other names a send gave away are the one in {@code EHLO} and the envelope
 * sender of a message with no {@code From} or {@code Sender}, both of which
 * {@link SmtpTransportFactory} pins.
 */
class OutgoingMimeMessage extends MimeMessage {

    OutgoingMimeMessage(Session session) {
        super(session);
    }

    OutgoingMimeMessage(Session session, InputStream in) throws MessagingException {
        super(session, in);
    }

    /** A new {@code Message-ID}, angle brackets included. */
    static String newMessageId() {
        return "<" + UUID.randomUUID() + "@voxrox.org>";
    }

    @Override
    protected void updateMessageID() throws MessagingException {
        setHeader("Message-ID", newMessageId());
    }
}
