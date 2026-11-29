package io.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * Logical OR of two expressions; renders as {@code (left or right)}.
 */
record OrQueryExpression(QueryExpression left, QueryExpression right) implements QueryExpression {

    OrQueryExpression {
        Objects.requireNonNull(left, "left");
        Objects.requireNonNull(right, "right");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return left.matches(target) || right.matches(target);
    }

    @Override
    public String toString() {
        return "(" + left + " or " + right + ")";
    }
}
