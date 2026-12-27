package org.voxrox.mailbackend.util;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Quoted-printable text, still encoded, with each run of soft line breaks
 * reduced to one.
 * <p>
 * A soft line break ({@code =} at the end of a line) stands for nothing, so a
 * run of them decodes to what one does. Angus's {@code QPDecoderStream} calls
 * itself for each that follows another, and some thousands in a row overflow
 * the stack of the thread reading the message. The sender chooses how many
 * there are. Everything else passes unchanged, a lone break and a malformed
 * {@code =} included, so what a text decodes to stays Angus's decision. The one
 * exception is a text that ends in {@code =} and a lone CR: Angus makes a byte
 * of its end, and from here it gets a whole line end to read.
 */
final class SoftBreakRunInputStream extends FilterInputStream {

    /** No byte is held back; -1 is the end of the stream, which may be held. */
    private static final int NONE = -2;

    /** A byte read ahead that is still to be looked at. */
    private int ahead = NONE;
    /** The second byte of a soft line break whose {@code =} was just given out. */
    private boolean owesLineFeed;
    private boolean afterBreak;

    SoftBreakRunInputStream(InputStream encoded) {
        super(encoded);
    }

    @Override
    public int read() throws IOException {
        if (owesLineFeed) {
            owesLineFeed = false;
            return '\n';
        }
        while (true) {
            int c = next();
            if (c != '=' || !takeLineEnd()) {
                afterBreak = false;
                return c;
            }
            if (!afterBreak) {
                afterBreak = true;
                owesLineFeed = true;
                return '=';
            }
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int count = 0;
        while (count < length) {
            int c = read();
            if (c == -1) {
                return count == 0 ? -1 : count;
            }
            buffer[offset + count++] = (byte) c;
        }
        return count;
    }

    @Override
    public long skip(long n) throws IOException {
        long skipped = 0;
        while (skipped < n && read() != -1) {
            skipped++;
        }
        return skipped;
    }

    @Override
    public boolean markSupported() {
        return false;
    }

    /** Takes LF, CR LF or a lone CR, which Angus reads as a line end too. */
    private boolean takeLineEnd() throws IOException {
        int c = next();
        if (c == '\r') {
            int following = next();
            if (following != '\n') {
                ahead = following;
            }
            return true;
        }
        if (c != '\n') {
            ahead = c;
            return false;
        }
        return true;
    }

    private int next() throws IOException {
        if (ahead != NONE) {
            int c = ahead;
            ahead = NONE;
            return c;
        }
        return in.read();
    }
}
