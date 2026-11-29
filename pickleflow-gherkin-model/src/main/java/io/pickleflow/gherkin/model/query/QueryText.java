package io.pickleflow.gherkin.model.query;

import java.util.Locale;

/**
 * The lexical rules of Query Language text: which characters make up tag names and bare words, where operators are,
 * and how values are rendered as literals that a parser reads back.
 *
 * @since 1.0.0
 */
public final class QueryText {

    private QueryText() {}

    /**
     * @param value a value
     * @return {@code value} as a bare word when it reads as one word, otherwise as a double-quoted string with
     *         {@code "} and {@code \} escaped
     */
    public static String literal(String value) {
        return isWord(value) ? value : quoted(value);
    }

    /**
     * @param value a value
     * @return {@code value} as a double-quoted string with {@code "} and {@code \} escaped
     */
    public static String quoted(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static boolean isWord(String value) {
        if (value.isEmpty() || value.charAt(0) == '@' || value.charAt(0) == '!') {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.equals("and") || lower.equals("or") || lower.equals("not")) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (endsWord(value, i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @param c a character
     * @return whether it can be part of a tag name
     */
    public static boolean isTagChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.';
    }

    /**
     * @param s a text
     * @param i an index into it
     * @return the length of the comparison operator starting at {@code i}, or {@code 0}
     */
    public static int operatorLength(String s, int i) {
        char c = s.charAt(i);
        boolean equalsNext = i + 1 < s.length() && s.charAt(i + 1) == '=';
        return switch (c) {
            case '=', '<', '>' -> equalsNext ? 2 : 1;
            case '!', '~' -> equalsNext ? 2 : 0;
            default -> 0;
        };
    }

    /**
     * @param s a text
     * @param i an index into it
     * @return whether the character at {@code i} ends a bare word (or cannot be part of one)
     */
    public static boolean endsWord(String s, int i) {
        char c = s.charAt(i);
        if (Character.isWhitespace(c) || "(){}:,\"'".indexOf(c) >= 0) {
            return true;
        }
        if (operatorLength(s, i) > 0) {
            return true;
        }
        char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
        return (c == '&' && next == '&') || (c == '|' && next == '|');
    }
}
