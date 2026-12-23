package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * An unquoted word in a tag attribute, such as the enum constant of {@code @Timeout(unit = SECONDS)} or
 * {@code TimeUnit.SECONDS}, or {@code 250ms}. It is kept apart from a quoted string so that a tag prints back as it
 * was written; wherever its value is read (binding to a {@code @Meta} annotation, queries), it stands for its text.
 *
 * @param text the word, which must read back as one: not blank, without whitespace or the characters
 *             {@code ()[]{},="'#}, not starting with {@code @}, not a number, and not {@code true}, {@code false} or
 *             {@code null}
 * @since 0.1.0
 */
public record Word(String text) {

    /**
     * @throws IllegalArgumentException if {@code text} would not read back as a word
     */
    public Word {
        Objects.requireNonNull(text, "text");
        if (!isWord(text)) {
            throw new IllegalArgumentException("'" + text + "' does not read as an unquoted word; use a string");
        }
    }

    /**
     * Whether {@code text} reads back as one unquoted word: not empty, without whitespace or delimiters, not starting
     * with {@code @}, not a number, and not {@code true}, {@code false} or {@code null}.
     *
     * @param text a text
     * @return whether it is a word
     */
    public static boolean isWord(@Nullable String text) {
        if (text == null || text.isEmpty() || text.startsWith("@") || text.equals("true") || text.equals("false")
                || text.equals("null")) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i)) || isDelimiter(text.charAt(i))) {
                return false;
            }
        }
        return !isNumber(text);
    }

    /**
     * @param c a character
     * @return whether it ends a word in Extended Gherkin tags: a bracket, comma, equals sign, comment or quote
     */
    public static boolean isDelimiter(char c) {
        return switch (c) {
            case '(', ')', '[', ']', '{', '}', ',', '=', '#', '"', '\'' -> true;
            default -> false;
        };
    }

    /**
     * @param text a run of non-delimiter characters
     * @return whether a tag reads it as a number, such as {@code 3}, {@code 5L} or {@code 2.50}, rather than a word
     */
    public static boolean isNumber(CharSequence text) {
        Objects.requireNonNull(text, "text");
        return isNumber(text, 0, text.length());
    }

    /**
     * @param text  a character sequence
     * @param start start offset, inclusive
     * @param end   end offset, exclusive
     * @return whether the slice {@code [start, end)} reads as a number
     */
    public static boolean isNumber(CharSequence text, int start, int end) {
        Objects.requireNonNull(text, "text");
        Objects.checkFromToIndex(start, end, text.length());
        int i = start;
        if (i == end) {
            return false;
        }
        char c = text.charAt(i);
        if (c == '-' || c == '+') {
            i++;
            if (i == end) {
                return false;
            }
        }
        int intDigits = 0;
        while (i < end && isAsciiDigit(text.charAt(i))) {
            intDigits++;
            i++;
        }
        int fracDigits = 0;
        if (i < end && text.charAt(i) == '.') {
            i++;
            while (i < end && isAsciiDigit(text.charAt(i))) {
                fracDigits++;
                i++;
            }
        }
        if (intDigits == 0 && fracDigits == 0) {
            return false;
        }
        if (i < end && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            i++;
            if (i < end && (text.charAt(i) == '-' || text.charAt(i) == '+')) {
                i++;
            }
            int expDigits = 0;
            while (i < end && isAsciiDigit(text.charAt(i))) {
                expDigits++;
                i++;
            }
            if (expDigits == 0) {
                return false;
            }
        }
        if (i < end) {
            char suffix = text.charAt(i);
            if (suffix == 'l' || suffix == 'L' || suffix == 'd' || suffix == 'D' || suffix == 'f' || suffix == 'F') {
                i++;
            }
        }
        return i == end;
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /**
     * @return the word itself
     */
    @Override
    public String toString() {
        return text;
    }
}
