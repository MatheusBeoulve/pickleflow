package io.github.pickleflow.gherkin.model.query;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Logical AND of two expressions; renders as {@code (left and right)}, a chain of them as one group,
 * {@code (a and b and c)}.
 * Built by {@link QueryExpressions} and the Query Language parser.
 *
 * @param left first expression
 * @param right second expression
 * @since 0.1.0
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
        for (QueryExpression operand : operands()) {
            if (!operand.matches(target)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return operands().stream().map(String::valueOf).collect(Collectors.joining(" and ", "(", ")"));
    }

    /** The operands of the chain of {@code and}s this one ends, left to right, read without recursing. */
    private List<QueryExpression> operands() {
        Deque<QueryExpression> operands = new ArrayDeque<>();
        QueryExpression at = this;
        while (at instanceof AndQueryExpression chained) {
            operands.push(chained.right());
            at = chained.left();
        }
        operands.push(at);
        return List.copyOf(operands);
    }
}
