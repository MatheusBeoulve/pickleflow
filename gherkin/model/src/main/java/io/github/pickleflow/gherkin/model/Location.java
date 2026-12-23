package io.github.pickleflow.gherkin.model;

/**
 * A position in a Gherkin source: the 1-based line and the 1-based column (a tab counts as one character) of the
 * first character of an element, such as its keyword, its {@code @} or its {@code |}. {@code 0} means unknown, as for
 * an element built in code.
 *
 * @param line   the line, or {@code 0} if unknown
 * @param column the column, or {@code 0} if unknown
 * @since 0.1.0
 */
public record Location(int line, int column) {

    /** An unknown position. */
    public static final Location UNKNOWN = new Location(0, 0);

    /**
     * @throws IllegalArgumentException if {@code line} or {@code column} is negative
     */
    public Location {
        if (line < 0 || column < 0) {
            throw new IllegalArgumentException("A location cannot be negative: " + line + ":" + column);
        }
    }

    /**
     * @return whether the line is known
     */
    public boolean isKnown() {
        return line > 0;
    }

    @Override
    public String toString() {
        return column > 0 ? line + ":" + column : String.valueOf(line);
    }
}
