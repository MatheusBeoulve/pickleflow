package io.pickleflow.expression.api;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionEngineTest {

    @Test
    void contextExposesVariablesBeansAndRestrictionFlag() {
        Map<String, Object> vars = Map.of("env", "ci", "retries", 3);
        Map<String, Object> beans = Map.of("clock", "systemClock");
        ExpressionContext context = contextOf(vars, beans, false);

        assertThat(context.variable("env")).contains("ci");
        assertThat(context.variable("missing")).isEmpty();
        assertThat(context.bean("clock")).contains("systemClock");
        assertThat(context.bean("other")).isEmpty();
        assertThat(context.restricted()).isFalse();
    }

    @Test
    void evaluateReturnsTypedOptionalAndPropagatesFailures() {
        ExpressionEngine engine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                if (context.restricted() && expression.contains("T(System)")) {
                    throw new ExpressionException("Restricted expression: " + expression);
                }
                Object value = switch (expression) {
                    case "#retries" -> context.variable("retries").orElse(null);
                    case "#env" -> context.variable("env").orElse(null);
                    case "#null" -> null;
                    default -> throw new ExpressionException("Unknown expression: " + expression);
                };
                return Optional.ofNullable(value).map(clazz::cast);
            }
        };

        Map<String, Object> vars = Map.of("env", "ci", "retries", 3);
        ExpressionContext open = contextOf(vars, Map.of(), false);
        ExpressionContext restricted = contextOf(vars, Map.of(), true);

        assertThat(engine.evaluate("#retries", open, Integer.class)).contains(3);
        assertThat(engine.evaluate("#null", open, String.class)).isEmpty();
        assertThatThrownBy(() -> engine.evaluate("#env", open, Integer.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("#missing", open, String.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("T(System)", restricted, Object.class))
                .isInstanceOf(ExpressionException.class)
                .hasMessageContaining("Restricted");
    }

    private static ExpressionContext contextOf(Map<String, Object> vars, Map<String, Object> beans,
                                               boolean restricted) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(vars.get(name));
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.ofNullable(beans.get(name));
            }

            @Override
            public boolean restricted() {
                return restricted;
            }
        };
    }
}
