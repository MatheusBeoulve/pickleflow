package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

/**
 * Immutable representation of a single step AST node within a Gherkin scenario or background.
 *
 * <p>Renamed from {@code Step} to {@code StepNode} to avoid name collisions with the
 * {@code @Step} step-definition annotation in glue classes.</p>
 *
 * @param keyword    the canonical {@link StepKeyword} (defaults to {@link StepKeyword#GIVEN})
 * @param rawKeyword exact raw keyword token matched in the source document (e.g. {@code "Dado"}, {@code "*"}), or {@code null}
 * @param text       step text without the keyword
 * @param dataTable  optional {@link DataTable} argument, or {@code null}
 * @param docString  optional {@link DocString} argument, or {@code null}
 * @param line       1-based line number in the source document (defaults to {@code 1})
 * @param column      1-based column of its keyword, or {@code 0} if unknown
 * @since 0.1.0
 */
public record StepNode(
        StepKeyword keyword,
        @Nullable String rawKeyword,
        String text,
        @Nullable DataTable dataTable,
        @Nullable DocString docString,
        int line,
        int column
) implements Located {

    /**
     * Fills what is missing: a {@code null} keyword becomes {@link StepKeyword#GIVEN}, a {@code null} text empty, a
     * line below 1 becomes 1 and a negative column 0.
     */
    @SuppressWarnings("ConstantValue") // defensive: callers outside NullAway (Wasm/JS data, reflection, JSON) may pass null
    public StepNode {
        if (keyword == null) {
            keyword = StepKeyword.GIVEN;
        }
        text = text != null ? text : "";
        line = line > 0 ? line : 1;
        column = Math.max(column, 0);
    }

    /**
     * Constructs a step node with keyword, text, and optional table/docstring arguments.
     *
     * @param keyword   step keyword
     * @param text      step text
     * @param dataTable optional data table, or {@code null}
     * @param docString optional doc string, or {@code null}
     */
    public StepNode(StepKeyword keyword, String text, @Nullable DataTable dataTable, @Nullable DocString docString) {
        this(keyword, null, text, dataTable, docString, 1, 0);
    }

    /**
     * Creates a {@code Given} step node with the specified text.
     *
     * @param text step text
     * @return a new {@link StepNode}
     */
    public static StepNode given(String text) {
        return new StepNode(StepKeyword.GIVEN, text, null, null);
    }

    /**
     * Creates a {@code When} step node with the specified text.
     *
     * @param text step text
     * @return a new {@link StepNode}
     */
    public static StepNode when(String text) {
        return new StepNode(StepKeyword.WHEN, text, null, null);
    }

    /**
     * Creates a {@code Then} step node with the specified text.
     *
     * @param text step text
     * @return a new {@link StepNode}
     */
    public static StepNode then(String text) {
        return new StepNode(StepKeyword.THEN, text, null, null);
    }

    /**
     * Creates an {@code And} step node with the specified text.
     *
     * @param text step text
     * @return a new {@link StepNode}
     */
    public static StepNode and(String text) {
        return new StepNode(StepKeyword.AND, text, null, null);
    }

    /**
     * Creates a {@code But} step node with the specified text.
     *
     * @param text step text
     * @return a new {@link StepNode}
     */
    public static StepNode but(String text) {
        return new StepNode(StepKeyword.BUT, text, null, null);
    }

    /**
     * Checks whether this step carries a {@link DataTable} argument.
     *
     * @return {@code true} if a data table is present
     */
    public boolean hasDataTable() {
        return dataTable != null;
    }

    /**
     * Checks whether this step carries a {@link DocString} argument.
     *
     * @return {@code true} if a doc string is present
     */
    public boolean hasDocString() {
        return docString != null;
    }

    /**
     * Returns a new {@link Builder} for constructing {@link StepNode} instances.
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a new {@link Builder} pre-populated with this step node's values.
     *
     * @return a pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder()
                .keyword(keyword)
                .rawKeyword(rawKeyword)
                .text(text)
                .dataTable(dataTable)
                .docString(docString)
                .line(line)
                .column(column);
    }

    /**
     * Fluent builder for constructing {@link StepNode} instances.
     */
    public static final class Builder {

        private StepKeyword keyword = StepKeyword.GIVEN;
        private @Nullable String rawKeyword;
        private String text = "";
        private @Nullable DataTable dataTable;
        private @Nullable DocString docString;
        private int line = 1;
        private int column;

        private Builder() {}

        /**
         * @param keyword the canonical keyword
         * @return this builder
         */
        public Builder keyword(StepKeyword keyword) {
            this.keyword = keyword;
            return this;
        }

        /**
         * @param rawKeyword the keyword as written, such as {@code Dado} or {@code *}, or {@code null}
         * @return this builder
         */
        public Builder rawKeyword(@Nullable String rawKeyword) {
            this.rawKeyword = rawKeyword;
            return this;
        }

        /**
         * @param text the step text without the keyword
         * @return this builder
         */
        public Builder text(String text) {
            this.text = text;
            return this;
        }

        /**
         * @param dataTable the step's table, or {@code null} for none
         * @return this builder
         */
        public Builder dataTable(@Nullable DataTable dataTable) {
            this.dataTable = dataTable;
            return this;
        }

        /**
         * @param docString the step's DocString, or {@code null} for none
         * @return this builder
         */
        public Builder docString(@Nullable DocString docString) {
            this.docString = docString;
            return this;
        }

        /**
         * @param line the 1-based line of the step
         * @return this builder
         */
        public Builder line(int line) {
            this.line = line;
            return this;
        }

        /**
         * @param column the 1-based column of the keyword, or {@code 0} if unknown
         * @return this builder
         */
        public Builder column(int column) {
            this.column = column;
            return this;
        }

        /** @return the step */
        public StepNode build() {
            return new StepNode(keyword, rawKeyword, text, dataTable, docString, line, column);
        }
    }
}
