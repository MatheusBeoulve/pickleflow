package io.pickleflow.gherkin.api.query;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Function;

/**
 * Logical negation of an expression; renders as {@code not (operand)}.
 */
record NotQueryExpression(QueryExpression operand) implements QueryExpression {

    NotQueryExpression {
        Objects.requireNonNull(operand, "operand must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return !operand.matches(target);
    }

    @Override
    public QueryExpression not() {
        return operand;
    }

    @Override
    @SuppressWarnings("ReferenceEquality") // identity short-circuit when operand is unchanged
    public QueryExpression resolve(Function<String, @Nullable QueryExpression> parser) {
        QueryExpression resolved = operand.resolve(parser);
        return resolved == operand ? this : resolved.not();
    }

    @Override
    public String asString() {
        return "not (" + operand.asString() + ")";
    }

    @Override
    public String toString() {
        return asString();
    }
}
