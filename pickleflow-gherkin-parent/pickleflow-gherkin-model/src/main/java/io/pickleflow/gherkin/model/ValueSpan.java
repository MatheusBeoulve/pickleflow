package io.pickleflow.gherkin.model;

/**
 * Where a placeholder or expression is in a text, as {@link ValueSyntax#find(String)} reports it, for tools such as
 * syntax highlighting and diagnostics.
 *
 * @param kind   placeholder or expression
 * @param start  0-based offset of its opening delimiter
 * @param end    offset just past its closing delimiter, or the text's length if it is never closed
 * @param body   the text between the delimiters (to the end of the text if never closed)
 * @param closed whether its closing delimiter was found
 * @since 1.0.0
 */
public record ValueSpan(Kind kind, int start, int end, String body, boolean closed) {

    /** What a span is. */
    public enum Kind {
        /** {@code ${key}} or {@code ${key:default}} in the default syntax, which may nest placeholders. */
        PLACEHOLDER,
        /** {@code #{...}} in the default syntax; delimiters inside quotes do not count. */
        EXPRESSION
    }

    /**
     * @param syntax the syntax the span was found with
     * @return the placeholder's key, the body before its first default separator; the whole body for an expression
     */
    public String key(ValueSyntax syntax) {
        int separator = kind == Kind.PLACEHOLDER ? body.indexOf(syntax.placeholderDefault()) : -1;
        return (separator < 0 ? body : body.substring(0, separator)).strip();
    }
}
