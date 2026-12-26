package org.voxrox.mailbackend.util;

import java.util.stream.Collectors;

/** What a test asks of a body: all its text, and whether it is HTML. */
final class ExtractedBodies {

    private ExtractedBodies() {
    }

    static String textOf(MimePartExtractor.ExtractedBody body) {
        return body.texts().stream().map(MimePartExtractor.BodyText::text).collect(Collectors.joining());
    }

    /** Fails on a body of more than one text, which has no one answer. */
    static boolean isHtml(MimePartExtractor.ExtractedBody body) {
        if (body.texts().size() != 1) {
            throw new AssertionError("expected one text, got " + body.texts());
        }
        return body.texts().getFirst().isHtml();
    }
}
