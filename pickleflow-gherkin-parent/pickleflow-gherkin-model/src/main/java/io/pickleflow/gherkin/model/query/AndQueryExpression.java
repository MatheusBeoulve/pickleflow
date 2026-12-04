package io.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * Logical AND of two expressions; renders as {@code (left and right)}.
 * Built by {@link QueryExpressions} and the Query Language parser.
 *
 * @param left first expression
 * @param right second expression
 * @since 1.0.0
 */
public record AndQueryExpression(QueryExpression left, QueryExpression right) implements QueryExpression {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public AndQueryExpression {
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
