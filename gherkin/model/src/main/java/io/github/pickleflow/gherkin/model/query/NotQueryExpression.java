package io.github.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * Logical negation of an expression; renders as {@code not (operand)}.
 * Built by {@link QueryExpressions} and the Query Language parser.
 *
 * @param operand expression negated
 * @since 0.1.0
 */
public record NotQueryExpression(QueryExpression operand) implements QueryExpression {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public NotQueryExpression {
        Objects.requireNonNull(operand, "operand");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return !operand.matches(target);
    }

    @Override
    public String toString() {
        return "not (" + operand + ")";
    }
}
