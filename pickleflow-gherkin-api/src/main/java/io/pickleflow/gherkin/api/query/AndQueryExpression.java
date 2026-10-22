package io.pickleflow.gherkin.api.query;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Function;

/**
 * Logical AND of two expressions; renders as {@code (left and right)}.
 */
record AndQueryExpression(QueryExpression left, QueryExpression right) implements QueryExpression {

    AndQueryExpression {
        Objects.requireNonNull(left, "left must not be null");
        Objects.requireNonNull(right, "right must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return left.matches(target) && right.matches(target);
    }

    @Override
    @SuppressWarnings("ReferenceEquality") // identity short-circuit when children are unchanged
    public QueryExpression resolve(Function<String, @Nullable QueryExpression> parser) {
        QueryExpression resolvedLeft = left.resolve(parser);
        QueryExpression resolvedRight = right.resolve(parser);
        return resolvedLeft == left && resolvedRight == right ? this : resolvedLeft.and(resolvedRight);
    }

    @Override
    public String asString() {
        return "(" + left.asString() + " and " + right.asString() + ")";
    }

    @Override
    public String toString() {
        return asString();
    }
}
