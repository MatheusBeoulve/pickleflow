package io.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * Logical AND of two expressions; renders as {@code (left and right)}.
 */
record AndQueryExpression(QueryExpression left, QueryExpression right) implements QueryExpression {

    AndQueryExpression {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(right, "right");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return left.matches(target) && right.matches(target);
    }

    @Override
    public String toString() {
        return "(" + left + " and " + right + ")";
    }
}
