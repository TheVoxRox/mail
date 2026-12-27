package org.voxrox.mailbackend.util;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

import org.eclipse.angus.mail.util.DecodingException;

/**
 * Uuencoded text, still encoded, that ends in an error at a line past
 * {@link #MAX_LINE_BYTES}.
 * <p>
 * Angus's {@code UUDecoderStream} reads its input by the line and keeps the
 * line whole before it decodes any of it, so one line as long as the message
 * fills the heap whatever its reader caps (IMAP/SMTP audit finding B1-34). A
 * line of a uuencoded file has 61 characters; the bound leaves room for a
 * paragraph written before the file, which the decoder reads the same way.
 */
final class BoundedLineInputStream extends FilterInputStream {

    static final int MAX_LINE_BYTES = 64 * 1024;

    private int lineBytes;

    BoundedLineInputStream(InputStream encoded) {
        super(encoded);
    }

    @Override
    public int read() throws IOException {
        int c = in.read();
        if (c != -1) {
            count(c);
        }
        return c;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int read = in.read(buffer, offset, length);
        for (int i = 0; i < read; i++) {
            count(buffer[offset + i]);
        }
        return read;
    }

    @Override
    public long skip(long n) throws IOException {
        long skipped = 0;
        while (skipped < n && read() != -1) {
            skipped++;
        }
        return skipped;
    }

    /** A line gone back over would be counted twice. Angus manages without. */
    @Override
    public boolean markSupported() {
        return false;
    }

    private void count(int c) throws DecodingException {
        if (c == '\n' || c == '\r') {
            lineBytes = 0;
        } else if (++lineBytes > MAX_LINE_BYTES) {
            throw new DecodingException("A line of uuencode is longer than " + MAX_LINE_BYTES + " bytes");
        }
    }
}
