package io.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * How dynamic values are written in a text: the delimiters of placeholders, the separator of a placeholder's default,
 * and the delimiters of expressions. {@link #DEFAULT} is {@code ${key:default}} and {@code #{expression}}.
 *
 * <pre>{@code
 * ValueSyntax mustache = ValueSyntax.builder()
 *         .placeholder("{{", "}}")        // {{gateway.url|https://sandbox}}
 *         .placeholderDefault("|")
 *         .expression("<%=", "%>")        // <%= #isCI %>
 *         .build();
 * }</pre>
 *
 * <p>Either kind can be turned off ({@code null}). A placeholder may nest placeholders ({@code ${service.${env}.url}}),
 * and quotes inside an expression hide its delimiters ({@code #{'}'}}). Nesting counts the opening delimiter; when the
 * closing delimiter is a single bracket, as the defaults are, it counts that bracket's opening one too, so a placeholder
 * default may hold balanced braces ({@code ${json:{"a": 1}}}).</p>
 *
 * @param placeholder        the delimiters of placeholders, or {@code null} when there are none
 * @param placeholderDefault what separates a placeholder's key from its default, such as {@code :}
 * @param expression         the delimiters of expressions, or {@code null} when there are none
 * @since 0.1.0
 */
public record ValueSyntax(@Nullable Delimiters placeholder, String placeholderDefault, @Nullable Delimiters expression) {

    /** {@code ${key:default}} and {@code #{expression}}. */
    public static final ValueSyntax DEFAULT = new ValueSyntax(new Delimiters("${", "}"), ":", new Delimiters("#{", "}"));

    /**
     * What opens and closes a placeholder or an expression.
     *
     * @param open  the opening delimiter, such as <code>${</code>
     * @param close the closing delimiter, such as <code>}</code>
     */
    public record Delimiters(String open, String close) {

        /**
         * @throws IllegalArgumentException if a delimiter is empty
         */
        public Delimiters {
            if (Objects.requireNonNull(open, "open").isEmpty() || Objects.requireNonNull(close, "close").isEmpty()) {
                throw new IllegalArgumentException("A delimiter cannot be empty");
            }
        }
    }

    /**
     * @throws IllegalArgumentException if the text it describes could not be read unambiguously: an empty default
     *                                  separator, one holding the placeholder's closing delimiter, or opening
     *                                  delimiters that are equal or where one starts with the other
     */
    public ValueSyntax {
        Objects.requireNonNull(placeholderDefault, "placeholderDefault");
        if (placeholder != null) {
            if (placeholderDefault.isEmpty()) {
                throw new IllegalArgumentException("A placeholder's default separator cannot be empty");
            }
            if (placeholderDefault.contains(placeholder.close())) {
                throw new IllegalArgumentException("The default separator '" + placeholderDefault
                        + "' holds the placeholder's closing delimiter '" + placeholder.close() + "'");
            }
        }
        if (placeholder != null && expression != null
                && (placeholder.open().startsWith(expression.open()) || expression.open().startsWith(placeholder.open()))) {
            throw new IllegalArgumentException("Placeholders and expressions need opening delimiters that tell them "
                    + "apart, not '" + placeholder.open() + "' and '" + expression.open() + "'");
        }
    }

    /**
     * @param text a text, or {@code null}
     * @return its outermost placeholders and expressions, in order; one never closed runs to the end of the text
     */
    public List<ValueSpan> find(@Nullable String text) {
        if (text == null || text.isEmpty() || (placeholder == null && expression == null)) {
            return List.of();
        }
        char pFirst = placeholder != null ? placeholder.open().charAt(0) : 0;
        char eFirst = expression != null ? expression.open().charAt(0) : 0;
        List<ValueSpan> spans = null;
        int len = text.length();
        int at = 0;
        while (at < len) {
            char c = text.charAt(at);
            ValueSpan.Kind kind;
            Delimiters delimiters;
            if (placeholder != null && c == pFirst && text.startsWith(placeholder.open(), at)) {
                kind = ValueSpan.Kind.PLACEHOLDER;
                delimiters = placeholder;
            } else if (expression != null && c == eFirst && text.startsWith(expression.open(), at)) {
                kind = ValueSpan.Kind.EXPRESSION;
                delimiters = expression;
            } else {
                at++;
                continue;
            }
            if (spans == null) {
                spans = new ArrayList<>();
            }
            int from = at + delimiters.open().length();
            int close = spanEnd(text, from, delimiters, kind == ValueSpan.Kind.EXPRESSION);
            if (close < 0) {
                spans.add(new ValueSpan(kind, at, len, text.substring(from), false));
                break;
            }
            int end = close + delimiters.close().length();
            spans.add(new ValueSpan(kind, at, end, text.substring(from, close), true));
            at = end;
        }
        return spans == null ? List.of() : spans;
    }

    private static int spanEnd(String text, int from, Delimiters delimiters, boolean quotes) {
        String nesting = nesting(delimiters);
        boolean nests = !nesting.equals(delimiters.close());
        int depth = 0;
        char quote = 0;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (quotes && (c == '\'' || c == '"')) {
                quote = c;
            } else if (nests && text.startsWith(nesting, i)) {
                depth++;
                i += nesting.length() - 1;
            } else if (text.startsWith(delimiters.close(), i)) {
                if (depth == 0) {
                    return i;
                }
                depth--;
                i += delimiters.close().length() - 1;
            }
        }
        return -1;
    }

    private static String nesting(Delimiters delimiters) {
        String close = delimiters.close();
        if (close.length() == 1) {
            int bracket = ")]}>".indexOf(close.charAt(0));
            if (bracket >= 0) {
                return String.valueOf("([{<".charAt(bracket));
            }
        }
        return delimiters.open();
    }

    /**
     * @return a builder starting from {@link #DEFAULT}
     */
    public static Builder builder() {
        return new Builder(DEFAULT);
    }

    /**
     * @return a builder starting from this syntax
     */
    public Builder toBuilder() {
        return new Builder(this);
    }

    /** Configures a {@link ValueSyntax}. */
    public static final class Builder {

        private @Nullable Delimiters placeholder;
        private String placeholderDefault;
        private @Nullable Delimiters expression;

        private Builder(ValueSyntax from) {
            this.placeholder = from.placeholder;
            this.placeholderDefault = from.placeholderDefault;
            this.expression = from.expression;
        }

        /**
         * @param open  what opens a placeholder
         * @param close what closes it
         * @return this builder
         */
        public Builder placeholder(String open, String close) {
            this.placeholder = new Delimiters(open, close);
            return this;
        }

        /**
         * @param separator what separates a placeholder's key from its default
         * @return this builder
         */
        public Builder placeholderDefault(String separator) {
            this.placeholderDefault = Objects.requireNonNull(separator, "separator");
            return this;
        }

        /**
         * @return this builder, with placeholders turned off
         */
        public Builder noPlaceholders() {
            this.placeholder = null;
            return this;
        }

        /**
         * @param open  what opens an expression
         * @param close what closes it
         * @return this builder
         */
        public Builder expression(String open, String close) {
            this.expression = new Delimiters(open, close);
            return this;
        }

        /**
         * @return this builder, with expressions turned off
         */
        public Builder noExpressions() {
            this.expression = null;
            return this;
        }

        /**
         * @return the syntax
         * @throws IllegalArgumentException if it could not be read unambiguously
         */
        public ValueSyntax build() {
            return new ValueSyntax(placeholder, placeholderDefault, expression);
        }
    }
}
