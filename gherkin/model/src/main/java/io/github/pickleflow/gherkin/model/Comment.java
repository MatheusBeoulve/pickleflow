package io.github.pickleflow.gherkin.model;

/**
 * Immutable representation of a comment line from a Gherkin feature file.
 *
 * <p>Comments in Gherkin begin with {@code #}. This model stores the comment text
 * without the leading {@code #} character and optionally tracks the original line
 * number in the source file.</p>
 *
 * @param text the comment text without the leading {@code #}
 * @param line the original line number in the source file, or {@code -1} if unknown
 * @since 0.1.0
 */
public record Comment(String text, int line) {

    /** Reads a {@code null} text as empty. */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public Comment {
        text = text != null ? text : "";
    }

    /**
     * Constructs a comment with an unknown line number ({@code -1}).
     *
     * @param text the comment text without the leading {@code #}
     */
    public Comment(String text) {
        this(text, -1);
    }

    /**
     * Creates a comment with an unknown line number ({@code -1}).
     *
     * @param text the comment text
     * @return a new {@link Comment}
     */
    public static Comment of(String text) {
        return new Comment(text, -1);
    }

    /**
     * Creates a comment with the given text and line number.
     *
     * @param text the comment text
     * @param line the line number, or {@code -1} if unknown
     * @return a new {@link Comment}
     */
    public static Comment of(String text, int line) {
        return new Comment(text, line);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link Comment} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this comment's values.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder().text(text).line(line);
    }

    /**
     * Fluent builder for constructing {@link Comment} instances.
     */
    public static final class Builder {

        private String text = "";
        private int line = -1;

        private Builder() {}

        /**
         * @param text the comment text without the leading {@code #}
         * @return this builder
         */
        public Builder text(String text) {
            this.text = text;
            return this;
        }

        /**
         * @param line the line in the source file, or {@code -1} if unknown
         * @return this builder
         */
        public Builder line(int line) {
            this.line = line;
            return this;
        }

        /** @return the comment */
        public Comment build() {
            return new Comment(text, line);
        }
    }
}
