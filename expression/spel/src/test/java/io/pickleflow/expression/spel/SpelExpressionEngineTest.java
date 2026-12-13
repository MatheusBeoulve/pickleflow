package io.pickleflow.expression.spel;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpelExpressionEngineTest {

    public static final class IdGenerator {
        public String nextKey(String prefix) {
            return prefix + "-42";
        }
    }

    @Test
    void evaluatesVariablesMapPropertiesBeansElvisAndSafeNavigation() {
        ExpressionEngine engine = ServiceLoader.load(ExpressionEngine.class).findFirst().orElseThrow();
        ExpressionContext context = contextOf(
                Map.of(
                        "scenario", Map.of("name", "checkout", "id", "checkout.feature:10"),
                        "isCI", true,
                        "retries", 3
                ),
                Map.of("idGenerator", new IdGenerator()),
                false
        );

        assertThat(engine.evaluate("#scenario.name", context, String.class)).contains("checkout");
        assertThat(engine.evaluate("#isCI ? 60 : 15", context, Integer.class)).contains(60);
        assertThat(engine.evaluate("#missing ?: 'fallback'", context, String.class)).contains("fallback");
        assertThat(engine.evaluate("#missing?.toUpperCase()", context, String.class)).isEmpty();
        assertThat(engine.evaluate("@idGenerator.nextKey(#scenario.name)", context, String.class))
                .contains("checkout-42");
        assertThat(engine.evaluate("#retries + 2", context, Integer.class)).contains(5);
        assertThat(engine.evaluate("#retries", context, String.class)).contains("3");
    }

    @Test
    void enforcesRestrictedModeAndErrorContracts() {
        SpelExpressionEngine engine = new SpelExpressionEngine();
        ExpressionContext restricted = contextOf(
                Map.of("scenario", Map.of("name", "safe"), "env", "ci"),
                Map.of("idGenerator", new IdGenerator()),
                true
        );

        assertThat(engine.evaluate("#scenario.name.toUpperCase()", restricted, String.class)).contains("SAFE");
        assertThatThrownBy(() -> engine.evaluate("T(java.lang.System).getProperty('user.home')",
                restricted, String.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("new java.lang.String('x')", restricted, String.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("@idGenerator.nextKey('a')", restricted, String.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("#env", restricted, Integer.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("1 + (", restricted, Integer.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("#env = 'prod'", restricted, String.class))
                .isInstanceOf(ExpressionException.class);
    }

    @Test
    void supportsPrimitiveTargetClassesAndPropagatesBeanLookupFailures() {
        SpelExpressionEngine engine = new SpelExpressionEngine();
        IllegalStateException boom = new IllegalStateException("bean-init-failed");
        ExpressionContext context = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return switch (name) {
                    case "count" -> Optional.of("7");
                    case "flag" -> Optional.of(true);
                    default -> Optional.empty();
                };
            }

            @Override
            public Optional<Object> bean(String name) {
                if ("broken".equals(name)) {
                    throw boom;
                }
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };

        assertThat(engine.evaluate("#count", context, int.class)).contains(7);
        assertThat(engine.evaluate("#flag", context, boolean.class)).contains(true);
        assertThatThrownBy(() -> engine.evaluate("@broken", context, Object.class))
                .isInstanceOf(ExpressionException.class)
                .hasRootCause(boom);
    }

    private static ExpressionContext contextOf(Map<String, Object> variables, Map<String, Object> beans,
                                               boolean restricted) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(variables.get(name));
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
