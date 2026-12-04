package io.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * Logical OR of two expressions; renders as {@code (left or right)}.
 * Built by {@link QueryExpressions} and the Query Language parser.
 *
 * @param left first expression
 * @param right second expression
 * @since 1.0.0
 */
public record OrQueryExpression(QueryExpression left, QueryExpression right) implements QueryExpression {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public OrQueryExpression {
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
