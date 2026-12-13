package io.pickleflow.expression.spel;

import io.pickleflow.expression.api.ExpressionContext;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.expression.spel.support.StandardEvaluationContext;

/**
 * Extension SPI for customizing SpEL {@link org.springframework.expression.EvaluationContext}s created by
 * {@link SpelExpressionEngine}.
 */
@FunctionalInterface
public interface SpelCustomizer {

    /**
     * Ordering priority when multiple customizers are discovered (lower runs first).
     *
     * @return customizer order
     */
    default int order() {
        return 0;
    }

    /**
     * Customizes an unrestricted {@link StandardEvaluationContext}. Never invoked when
     * {@link ExpressionContext#restricted()} is {@code true}.
     *
     * @param evaluationContext mutable SpEL standard evaluation context
     * @param expressionContext active PickleFlow expression context
     */
    void customize(StandardEvaluationContext evaluationContext, ExpressionContext expressionContext);

    /**
     * Optional hook for customizing a restricted {@link SimpleEvaluationContext.Builder} when
     * {@link ExpressionContext#restricted()} is {@code true}.
     *
     * @param builder           restricted evaluation context builder
     * @param expressionContext active PickleFlow expression context
     */
    default void customizeRestricted(SimpleEvaluationContext.Builder builder, ExpressionContext expressionContext) {
    }
}
