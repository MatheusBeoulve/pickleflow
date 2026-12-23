package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

/**
 * Immutable representation of a doc string (multi-line string argument) attached to a Gherkin step.
 *
 * <p>Doc strings are delimited by triple-quote ({@code """}) or triple-backtick
 * ({@code ```}) markers in feature files. They may optionally specify a content
 * type hint (e.g. {@code json}, {@code xml}) on the opening delimiter line.</p>
 *
 * @param contentType optional content type hint (e.g. {@code "json"}, {@code "xml"}), or {@code null}
 * @param content     the doc string body content
 * @param delimiter   the marker it is written between: {@link #QUOTES} (the default) or {@link #BACKTICKS}
 * @param line        1-based line of the opening delimiter in the source, or {@code 0} if unknown
 * @since 0.1.0
 */
public record DocString(@Nullable String contentType, String content, String delimiter, int line) {

    /** The {@code """} delimiter, the default. */
    public static final String QUOTES = "\"\"\"";

    /** The {@code ```} delimiter. */
    public static final String BACKTICKS = "```";

    /**
     * @throws IllegalArgumentException if {@code delimiter} is neither {@link #QUOTES} nor {@link #BACKTICKS}
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public DocString {
        content = content != null ? content : "";
        delimiter = delimiter != null ? delimiter : QUOTES;
        line = Math.max(line, 0);
        if (!delimiter.equals(QUOTES) && !delimiter.equals(BACKTICKS)) {
            throw new IllegalArgumentException("A DocString is delimited by " + QUOTES + " or " + BACKTICKS + ", not "
                    + delimiter);
        }
    }

    /**
     * A doc string delimited by {@link #QUOTES}.
     *
     * @param contentType optional content type hint, or {@code null}
     * @param content     the doc string body content
     */
    public DocString(@Nullable String contentType, String content) {
        this(contentType, content, QUOTES, 0);
    }

    /**
     * A doc string whose opening delimiter line is unknown.
     *
     * @param contentType optional content type hint, or {@code null}
     * @param content     the doc string body content
     * @param delimiter   the marker it is written between
     */
    public DocString(@Nullable String contentType, String content, String delimiter) {
        this(contentType, content, delimiter, 0);
    }

    /**
     * Creates a doc string without a content type hint.
     *
     * @param content the doc string body
     * @return a new {@link DocString}
     */
    public static DocString of(String content) {
        return new DocString(null, content);
    }

    /**
     * Creates a doc string with a content type hint.
     *
     * @param contentType content type hint (e.g. {@code "json"}, {@code "xml"}, {@code "sql"})
     * @param content     the doc string body
     * @return a new {@link DocString}
     */
    public static DocString of(String contentType, String content) {
        return new DocString(contentType, content);
    }

    /**
     * Returns a new {@link Builder} for constructing {@link DocString} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this doc string's values.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder().contentType(contentType).content(content).delimiter(delimiter).line(line);
    }

    /**
     * Fluent builder for constructing {@link DocString} instances.
     */
    public static final class Builder {

        private @Nullable String contentType;
        private String content = "";
        private String delimiter = QUOTES;
        private int line;

        private Builder() {}

        /**
         * @param contentType the content type hint, such as {@code json}, or {@code null} for none
         * @return this builder
         */
        public Builder contentType(@Nullable String contentType) {
            this.contentType = contentType;
            return this;
        }

        /**
         * @param content the body
         * @return this builder
         */
        public Builder content(String content) {
            this.content = content;
            return this;
        }

        /**
         * @param delimiter {@link DocString#QUOTES} (the default) or {@link DocString#BACKTICKS}
         * @return this builder
         */
        public Builder delimiter(String delimiter) {
            this.delimiter = delimiter;
            return this;
        }

        /**
         * @param line 1-based line of the opening delimiter, or {@code 0} if unknown
         * @return this builder
         */
        public Builder line(int line) {
            this.line = line;
            return this;
        }

        /** @return the DocString */
        public DocString build() {
            return new DocString(contentType, content, delimiter, line);
        }
    }
}
