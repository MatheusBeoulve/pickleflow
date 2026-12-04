package io.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * Logical combinations of {@link QueryExpression}s, rendering as the query text that reads them back.
 *
 * @since 0.1.0
 */
public final class QueryExpressions {

    private QueryExpressions() {}

    /**
     * @param left  first expression
     * @param right second expression
     * @return expression matching targets both match; renders as {@code (left and right)}
     */
    public static QueryExpression and(QueryExpression left, QueryExpression right) {
        return new AndQueryExpression(left, right);
    }

    /**
     * @param left  first expression
     * @param right second expression
     * @return expression matching targets either matches; renders as {@code (left or right)}
     */
    public static QueryExpression or(QueryExpression left, QueryExpression right) {
        return new OrQueryExpression(left, right);
    }

    /**
     * @param expression expression to negate
     * @return expression matching targets {@code expression} does not; negating a negation returns its operand
     */
    public static QueryExpression not(QueryExpression expression) {
        Objects.requireNonNull(expression, "expression");
        return expression instanceof NotQueryExpression negated ? negated.operand() : new NotQueryExpression(expression);
    }
}
