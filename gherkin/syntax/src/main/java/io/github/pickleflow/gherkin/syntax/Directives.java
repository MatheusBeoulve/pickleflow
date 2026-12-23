package io.github.pickleflow.gherkin.syntax;

import org.jspecify.annotations.Nullable;

/**
 * The file header comments: {@code # language: xx} and {@code # extended: true}.
 */
final class Directives {

    private Directives() {}

    /** The language a trimmed comment names, or {@code null} if it is not a {@code # language:} directive. */
    static @Nullable String language(String comment) {
        return language(comment, 0, comment.length());
    }

    /** The language a trimmed comment slice names, or {@code null} if it is not a {@code # language:} directive. */
    static @Nullable String language(CharSequence text, int start, int end) {
        return match(text, start, end, "language", false);
    }

    /** The value a trimmed comment gives, as written, or {@code null} if it is not a {@code # extended:} directive. */
    static @Nullable String extended(String comment) {
        return extended(comment, 0, comment.length());
    }

    /** The value a trimmed comment slice gives, as written, or {@code null} if it is not a {@code # extended:} directive. */
    static @Nullable String extended(CharSequence text, int start, int end) {
        return match(text, start, end, "extended", true);
    }

    private static @Nullable String match(CharSequence text, int start, int end, String keyword, boolean ignoreCase) {
        if (start >= end || text.charAt(start) != '#') {
            return null;
        }
        int at = skipSpace(text, start + 1, end);
        int kwLen = keyword.length();
        if (at + kwLen > end) {
            return null;
        }
        for (int i = 0; i < kwLen; i++) {
            char actual = text.charAt(at + i);
            char expected = keyword.charAt(i);
            if (actual != expected && (!ignoreCase || toAsciiLower(actual) != expected)) {
                return null;
            }
        }
        at = skipSpace(text, at + kwLen, end);
        if (at >= end || text.charAt(at) != ':') {
            return null;
        }
        at = skipSpace(text, at + 1, end);
        int valueStart = at;
        while (at < end && !isSpace(text.charAt(at))) {
            at++;
        }
        if (at == valueStart) {
            return null;
        }
        int valueEnd = at;
        at = skipSpace(text, at, end);
        if (at != end) {
            return null;
        }
        return text.subSequence(valueStart, valueEnd).toString();
    }

    private static int skipSpace(CharSequence text, int at, int end) {
        while (at < end && isSpace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
    }

    private static char toAsciiLower(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }
}
