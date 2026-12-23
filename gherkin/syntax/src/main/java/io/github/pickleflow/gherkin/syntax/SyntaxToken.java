package io.github.pickleflow.gherkin.syntax;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * A token of a {@link SyntaxTree}: a slice of the source text and what it is.
 *
 * @since 0.1.0
 */
public final class SyntaxToken implements SyntaxElement {

    private static final TokenKind[] KINDS = TokenKind.values();
    private static final int KIND_BITS = 6;
    private static final int KIND_MASK = (1 << KIND_BITS) - 1;
    private static final int MAX_LENGTH = (1 << (Integer.SIZE - KIND_BITS)) - 1;

    static {
        if (KINDS.length > KIND_MASK + 1) {
            throw new IllegalStateException("Too many TokenKind values: " + KINDS.length);
        }
    }

    private final String source;
    private final int offset;
    private final int lengthAndKind;

    /**
     * @param kind   what the token is
     * @param source the text the token slices into
     * @param offset the offset of its first character in {@code source}
     * @param end    the offset just after its last character in {@code source}
     * @throws IllegalArgumentException if the slice is empty, out of bounds, or exceeds the maximum token length
     */
    @SuppressWarnings("EnumOrdinal") // packed bit representation indexed by KINDS[ordinal]
    public SyntaxToken(TokenKind kind, String source, int offset, int end) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(source, "source");
        if (offset < 0 || end <= offset || end > source.length() || end - offset > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "A token spans 1.." + MAX_LENGTH + " characters in bounds, got " + offset + ".." + end);
        }
        this.source = source;
        this.offset = offset;
        this.lengthAndKind = ((end - offset) << KIND_BITS) | kind.ordinal();
    }

    /**
     * @return what the token is
     */
    public TokenKind kind() {
        return KINDS[lengthAndKind & KIND_MASK];
    }

    @Override
    public int offset() {
        return offset;
    }

    @Override
    public int end() {
        return offset + length();
    }

    /**
     * @return how many characters this token spans
     */
    public int length() {
        return lengthAndKind >>> KIND_BITS;
    }

    @Override
    public String text() {
        return source.substring(offset, end());
    }

    @Override
    @SuppressWarnings({"ReferenceEquality", "StringEquality"}) // O(1) same-source fast path before regionMatches
    public boolean equals(@Nullable Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof SyntaxToken other)) {
            return false;
        }
        int len = length();
        return lengthAndKind == other.lengthAndKind && offset == other.offset
                && (source == other.source || source.regionMatches(offset, other.source, other.offset, len));
    }

    @Override
    public int hashCode() {
        int hash = kind().hashCode();
        hash = 31 * hash + offset;
        int len = length();
        int textHash = 0;
        for (int i = 0; i < len; i++) {
            textHash = 31 * textHash + source.charAt(offset + i);
        }
        return 31 * hash + textHash;
    }

    @Override
    public String toString() {
        return kind() + "@" + offset + ".." + end();
    }

    String source() {
        return source;
    }

    char charAt(int index) {
        return source.charAt(offset + index);
    }

    boolean textEquals(String expected) {
        int len = length();
        return len == expected.length() && source.regionMatches(offset, expected, 0, len);
    }

    boolean contains(char c) {
        int stop = end();
        for (int i = offset; i < stop; i++) {
            if (source.charAt(i) == c) {
                return true;
            }
        }
        return false;
    }

    void appendTo(StringBuilder out) {
        out.append(source, offset, end());
    }
}
