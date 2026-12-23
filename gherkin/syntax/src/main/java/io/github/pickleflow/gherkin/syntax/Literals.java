package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.Word;

import java.io.Serial;
import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * The values of tag attribute literals: {@link TokenKind#STRING} and {@link TokenKind#NUMBER} tokens.
 *
 * <p>Strings are quoted with {@code "} or {@code '} and take Java escapes ({@code \n}, {@code \t}, <code>&#92;uXXXX</code>,
 * ...). Integers are {@link Integer}, {@link Long} or {@link BigInteger} by size, a {@code L} suffix forcing at least
 * {@code Long}; decimals, and numbers suffixed {@code d} or {@code f}, are {@link BigDecimal}.</p>
 *
 * @since 0.1.0
 */
public final class Literals {

    private Literals() {}

    /**
     * A literal that cannot be read.
     */
    public static final class LiteralException extends IllegalArgumentException {

        @Serial
        private static final long serialVersionUID = 1L;

        /** What is wrong. */
        private final Problem problem;
        /** Where in the literal it is, 0-based. */
        private final int offset;
        /** How many characters it spans. */
        private final int length;

        LiteralException(Problem problem, int offset, int length, String message) {
            super(message);
            this.problem = problem;
            this.offset = offset;
            this.length = length;
        }

        /**
         * @return what is wrong: {@link Problem#STRING_NOT_CLOSED} or {@link Problem#ESCAPE_INVALID}
         */
        public Problem problem() {
            return problem;
        }

        /**
         * @return the offset of the problem in the literal
         */
        public int offset() {
            return offset;
        }

        /**
         * @return how many characters of the literal the problem spans, at least one
         */
        public int length() {
            return length;
        }
    }

    /**
     * @param literal a number literal, such as {@code 3}, {@code 5L} or {@code 2.50}
     * @return its value: an {@link Integer}, {@link Long}, {@link BigInteger} or {@link BigDecimal}
     * @throws IllegalArgumentException if it is not a number
     */
    public static Number number(String literal) {
        if (!Word.isNumber(literal)) {
            throw new IllegalArgumentException("Not a number: " + literal);
        }
        char last = Character.toLowerCase(literal.charAt(literal.length() - 1));
        boolean suffixed = "ldf".indexOf(last) >= 0;
        String digits = suffixed ? literal.substring(0, literal.length() - 1) : literal;
        if (digits.startsWith("+")) {
            digits = digits.substring(1);
        }
        if (last == 'd' || last == 'f' || digits.matches(".*[.eE].*")) {
            return new BigDecimal(digits);
        }
        BigInteger integer = new BigInteger(digits);
        if (last != 'l' && integer.bitLength() < 32) {
            return integer.intValue();
        }
        return integer.bitLength() < 64 ? (Number) integer.longValue() : integer;
    }

    /**
     * @param literal a string literal, quotes included
     * @return its value, escapes read
     * @throws LiteralException if it is never closed or has an unknown escape
     */
    public static String string(String literal) {
        if (literal.isEmpty() || (literal.charAt(0) != '"' && literal.charAt(0) != '\'')) {
            throw new IllegalArgumentException("Not a string: " + literal);
        }
        char quote = literal.charAt(0);
        StringBuilder value = new StringBuilder();
        int at = 1;
        while (at < literal.length()) {
            char c = literal.charAt(at++);
            if (c == quote) {
                if (at != literal.length()) {
                    throw new IllegalArgumentException("Not one string: " + literal);
                }
                return value.toString();
            }
            if (c != '\\') {
                value.append(c);
                continue;
            }
            if (at >= literal.length()) {
                break;
            }
            char escape = literal.charAt(at++);
            switch (escape) {
                case '"', '\'', '\\' -> value.append(escape);
                case 'n' -> value.append('\n');
                case 't' -> value.append('\t');
                case 'r' -> value.append('\r');
                case 'b' -> value.append('\b');
                case 'f' -> value.append('\f');
                case 'u' -> {
                    if (at + 4 > literal.length()) {
                        int end = literal.endsWith(String.valueOf(quote)) && literal.length() > at ? literal.length() - 1
                                : literal.length();
                        throw escape(literal, at - 2, Math.max(2, end - (at - 2)));
                    }
                    try {
                        String hex = literal.substring(at, at + 4);
                        for (int i = 0; i < 4; i++) {
                            if (Character.digit(hex.charAt(i), 16) < 0) {
                                throw new NumberFormatException("Invalid hex digit in \\u" + hex);
                            }
                        }
                        value.append((char) Integer.parseInt(hex, 16));
                    } catch (NumberFormatException e) {
                        LiteralException invalid = escape(literal, at - 2, 6);
                        invalid.initCause(e);
                        throw invalid;
                    }
                    at += 4;
                }
                default -> throw escape(literal, at - 2, 2);
            }
        }
        throw new LiteralException(Problem.STRING_NOT_CLOSED, 0, literal.length(),
                Problem.STRING_NOT_CLOSED.message(Diagnostic.argumentMap()));
    }

    private static LiteralException escape(String literal, int offset, int length) {
        String escape = literal.substring(offset, offset + length);
        return new LiteralException(Problem.ESCAPE_INVALID, offset, length,
                Problem.ESCAPE_INVALID.message(Diagnostic.argumentMap("escape", escape)));
    }
}
