package io.github.pickleflow.gherkin.model.query;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Logical OR of two expressions; renders as {@code (left or right)}, a chain of them as one group,
 * {@code (a or b or c)}.
 * Built by {@link QueryExpressions} and the Query Language parser.
 *
 * @param left first expression
 * @param right second expression
 * @since 0.1.0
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
        for (QueryExpression operand : operands()) {
            if (operand.matches(target)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        return operands().stream().map(String::valueOf).collect(Collectors.joining(" or ", "(", ")"));
    }

    /** The operands of the chain of {@code or}s this one ends, left to right, read without recursing. */
    private List<QueryExpression> operands() {
        Deque<QueryExpression> operands = new ArrayDeque<>();
        QueryExpression at = this;
        while (at instanceof OrQueryExpression chained) {
            operands.push(chained.right());
            at = chained.left();
        }
        operands.push(at);
        return List.copyOf(operands);
    }
}
