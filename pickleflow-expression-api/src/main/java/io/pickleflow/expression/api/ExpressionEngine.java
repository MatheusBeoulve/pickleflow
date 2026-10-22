package io.pickleflow.expression.api;

import java.util.Optional;

/**
 * Evaluates expression strings against an {@link ExpressionContext}.
 */
public interface ExpressionEngine {

    /**
     * Evaluates {@code expression} with {@code context} and returns its result converted or cast to {@code clazz}, or
     * empty when the expression evaluates to {@code null}.
     *
     * @param expression expression text
     * @param context    evaluation context
     * @param clazz      expected result type
     * @param <T>        expected result type
     * @return the evaluation result, or empty if the expression evaluated to {@code null}
     * @throws ExpressionException if the expression is malformed, fails to evaluate, or violates
     *                             {@link ExpressionContext#restricted()}
     * @throws ClassCastException  if the non-null result cannot be converted or cast to {@code clazz}
     */
    <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz)
            throws ExpressionException, ClassCastException;
}
