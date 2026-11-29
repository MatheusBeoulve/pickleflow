package io.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * Logical negation of an expression; renders as {@code not (operand)}.
 */
record NotQueryExpression(QueryExpression operand) implements QueryExpression {

    NotQueryExpression {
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
