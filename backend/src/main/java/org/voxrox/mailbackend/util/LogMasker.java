package org.voxrox.mailbackend.util;

import jakarta.mail.internet.InternetAddress;

import org.jspecify.annotations.Nullable;

/**
 * Masks sensitive identifiers (currently only e-mail addresses) in logs so the
 * full value never leaks. Other variants ({@code maskUsername}, {@code lazy})
 * are package-private helpers used by {@link #maskEmail} and
 * {@link #lazyEmail}; they are not part of the public API.
 */
public final class LogMasker {

    private static final String EMPTY = "[EMPTY]";

    private LogMasker() {
    }

    /**
     * jan.novak@seznam.cz -> j***k@seznam.cz
     * <p>
     * For one address. The local part ends at the last '@', so a text that holds
     * more than one never shows the ones before it; a recipient field belongs to
     * {@link #maskRecipients}.
     */
    public static String maskEmail(@Nullable String email) {

        if (email == null) {
            return EMPTY;
        }

        email = email.trim();

        if (email.isEmpty()) {
            return EMPTY;
        }

        int atIndex = email.lastIndexOf('@');

        if (atIndex < 0) {
            return maskUsername(email);
        }

        if (atIndex == 0) {
            return "***" + email.substring(atIndex);
        }

        String user = email.substring(0, atIndex);
        String domain = email.substring(atIndex);
        int length = user.codePointCount(0, user.length());

        if (length == 1) {
            return user + "***" + domain;
        }

        if (length == 2) {
            return first(user) + "***" + domain;
        }

        return first(user) + "***" + last(user) + domain;
    }

    /**
     * A recipient field, which may name several people: the first address masked,
     * and how many follow it. {@code jan.novak@seznam.cz, Eva <eva@example.org>} ->
     * {@code j***k@seznam.cz +1 more}. Names are left out.
     */
    public static String maskRecipients(@Nullable String field) {

        if (field == null || field.isBlank()) {
            return EMPTY;
        }

        InternetAddress[] recipients = HeaderAddresses.parseValidTokens(field);

        if (recipients.length == 0) {
            return "[INVALID]";
        }

        String first = maskEmail(recipients[0].getAddress());
        return recipients.length == 1 ? first : first + " +" + (recipients.length - 1) + " more";
    }

    /*
     * Lazy variant for log calls: SLF4J evaluates arguments eagerly, so
     * maskEmail(email) is called even when the log level is below DEBUG. The
     * wrapper defers the computation to toString(), which SLF4J only invokes when
     * actually writing the log entry.
     */
    public static Object lazyEmail(@Nullable String email) {
        return lazy(email, LogMasker::maskEmail);
    }

    private static String maskUsername(@Nullable String username) {

        if (username == null) {
            return EMPTY;
        }

        username = username.trim();

        if (username.isEmpty()) {
            return EMPTY;
        }

        if (username.codePointCount(0, username.length()) <= 2) {
            return "***";
        }

        return first(username) + "***" + last(username);
    }

    /*
     * The first and last character, whole: a character outside the Basic
     * Multilingual Plane is two chars, and half of one is no text.
     */
    private static String first(String value) {
        return Character.toString(value.codePointAt(0));
    }

    private static String last(String value) {
        return Character.toString(value.codePointBefore(value.length()));
    }

    private static Object lazy(@Nullable String value, java.util.function.Function<@Nullable String, String> masker) {
        return new Object() {
            @Override
            public String toString() {
                return masker.apply(value);
            }
        };
    }
}
