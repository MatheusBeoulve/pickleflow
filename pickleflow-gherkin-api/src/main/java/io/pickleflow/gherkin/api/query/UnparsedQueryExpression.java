package io.pickleflow.gherkin.api.query;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Function;

/**
 * Query Language text not parsed yet. Whoever runs the query parses it
 * ({@link #resolve(Function)}); evaluating it before that fails.
 */
final class UnparsedQueryExpression implements QueryExpression {

    private final String text;

    UnparsedQueryExpression(String text) {
        this.text = Objects.requireNonNull(text, "text must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        throw new IllegalStateException("Query '" + text + "' is not parsed; resolve it first");
    }

    @Override
    public QueryExpression resolve(Function<String, @Nullable QueryExpression> parser) {
        Objects.requireNonNull(parser, "parser");
        QueryExpression parsed;
        try {
            parsed = parser.apply(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid query '" + text + "': " + e.getMessage(), e);
        }
        if (parsed == null) {
            throw new IllegalArgumentException("No query parser reads the query '" + text + "'");
        }
        return parsed;
    }

    @Override
    public String asString() {
        return text;
    }

    @Override
    public String toString() {
        return text;
    }
}
