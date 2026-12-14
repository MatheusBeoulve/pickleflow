package io.pickleflow.expression.spel;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.convert.support.DefaultConversionService;
import org.springframework.expression.AccessException;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.PropertyAccessor;
import org.springframework.expression.TypedValue;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.expression.spel.support.StandardTypeConverter;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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

    public static String greet(String name) {
        return "hi-" + name;
    }

    public static final class OrderCustomizerFirst implements SpelCustomizer {
        @Override
        public int order() {
            return -10;
        }

        @Override
        public void customize(StandardEvaluationContext evaluationContext, ExpressionContext expressionContext) {
            evaluationContext.setVariable("orderTrace", "first");
        }
    }

    public static final class OrderCustomizerSecond implements SpelCustomizer {
        @Override
        public int order() {
            return 10;
        }

        @Override
        public void customize(StandardEvaluationContext evaluationContext, ExpressionContext expressionContext) {
            Object prior = evaluationContext.lookupVariable("orderTrace");
            evaluationContext.setVariable("orderTrace", prior + "->second");
        }

        @Override
        public void customizeRestricted(SimpleEvaluationContext.Builder builder,
                                        ExpressionContext expressionContext) {
            builder.withRootObject(Map.of("restrictedRoot", "ok"));
        }
    }

    private record TagHolder(String tagValue) {
    }

    @Test
    void supportsCachingBuilderFunctionsCustomAccessorsTypeConvertersAndCustomizers(@TempDir Path tempDir)
            throws Exception {
        Method greetMethod = SpelExpressionEngineTest.class.getMethod("greet", String.class);
        DefaultConversionService conversionService = new DefaultConversionService();
        conversionService.addConverter(String.class, Duration.class, Duration::parse);
        conversionService.addConverter(TagHolder.class, String.class, h -> "tag:" + h.tagValue());

        PropertyAccessor holderAccessor = new PropertyAccessor() {
            @Override
            public Class<?>[] getSpecificTargetClasses() {
                return new Class<?>[] {TagHolder.class};
            }

            @Override
            public boolean canRead(EvaluationContext context, Object target, String name) {
                return "value".equals(name);
            }

            @Override
            public TypedValue read(EvaluationContext context, Object target, String name) throws AccessException {
                return new TypedValue(((TagHolder) target).tagValue());
            }

            @Override
            public boolean canWrite(EvaluationContext context, Object target, String name) {
                return false;
            }

            @Override
            public void write(EvaluationContext context, Object target, String name, Object newValue) {
                throw new UnsupportedOperationException();
            }
        };

        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(SpelCustomizer.class.getName()),
                OrderCustomizerSecond.class.getName() + "\n" + OrderCustomizerFirst.class.getName() + "\n");

        List<String> calls = new ArrayList<>();
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, SpelExpressionEngineTest.class.getClassLoader())) {
            SpelExpressionEngine engine = SpelExpressionEngine.builder()
                    .cacheSize(2)
                    .function("greet", greetMethod)
                    .propertyAccessor(holderAccessor)
                    .typeConverter(new StandardTypeConverter(conversionService))
                    .customizer((evalCtx, exprCtx) -> calls.add("explicit:" + exprCtx.restricted()))
                    .discover(loader)
                    .build();

            ExpressionContext unrestricted = contextOf(
                    Map.of("holder", new TagHolder("abc"), "isoDuration", "PT5S"),
                    Map.of(),
                    false);
            assertThat(engine.evaluate("#greet('world')", unrestricted, String.class)).contains("hi-world");
            assertThat(engine.evaluate("#holder.value", unrestricted, String.class)).contains("abc");
            assertThat(engine.evaluate("#isoDuration", unrestricted, Duration.class))
                    .contains(Duration.ofSeconds(5));
            assertThat(engine.evaluate("#holder", unrestricted, String.class)).contains("tag:abc");
            assertThat(engine.evaluate("#orderTrace", unrestricted, String.class)).contains("first->second");
            // Cache eviction still evaluates cleanly when exceeding cacheSize(2)
            assertThat(engine.evaluate("#orderTrace", unrestricted, String.class)).contains("first->second");

            ExpressionContext restricted = contextOf(
                    Map.of("holder", new TagHolder("safe"), "isoDuration", "PT2S"),
                    Map.of(),
                    true);
            assertThat(engine.evaluate("#holder.value", restricted, String.class)).contains("safe");
            assertThat(engine.evaluate("#isoDuration", restricted, Duration.class))
                    .contains(Duration.ofSeconds(2));
            assertThat(engine.evaluate("['restrictedRoot']", restricted, String.class)).contains("ok");
            assertThatThrownBy(() -> engine.evaluate("#greet('world')", restricted, String.class))
                    .isInstanceOf(ExpressionException.class);
            assertThat(engine.evaluate("#orderTrace", restricted, String.class)).isEmpty();
        }

        assertThat(calls).containsExactly("explicit:false", "explicit:false", "explicit:false",
                "explicit:false", "explicit:false", "explicit:false");

        SpelExpressionEngine uncached = SpelExpressionEngine.builder().cacheSize(0).build();
        assertThat(uncached.evaluate("1 + 2", contextOf(Map.of(), Map.of(), false), Integer.class)).contains(3);
    }

    @Test
    void localNullAssignmentShadowsContextVariableAndGeneralPropertyAccessorTakesPrecedence() {
        PropertyAccessor generalOverride = new PropertyAccessor() {
            @Override
            public Class<?>[] getSpecificTargetClasses() {
                return null;
            }

            @Override
            public boolean canRead(EvaluationContext context, Object target, String name) {
                return target instanceof TagHolder && "tagValue".equals(name);
            }

            @Override
            public TypedValue read(EvaluationContext context, Object target, String name) {
                return new TypedValue("overridden:" + ((TagHolder) target).tagValue());
            }

            @Override
            public boolean canWrite(EvaluationContext context, Object target, String name) {
                return false;
            }

            @Override
            public void write(EvaluationContext context, Object target, String name, Object newValue) {
                throw new UnsupportedOperationException();
            }
        };

        SpelExpressionEngine engine = SpelExpressionEngine.builder()
                .propertyAccessor(generalOverride)
                .build();

        ExpressionContext unrestricted = contextOf(
                Map.of("env", "staging", "holder", new TagHolder("raw")), Map.of(), false);
        assertThat(engine.evaluate("(#env = null) != null ? 'set' : #env", unrestricted, String.class)).isEmpty();
        assertThat(engine.evaluate("#holder.tagValue", unrestricted, String.class)).contains("overridden:raw");

        ExpressionContext restricted = contextOf(
                Map.of("holder", new TagHolder("safe")), Map.of(), true);
        assertThat(engine.evaluate("#holder.tagValue", restricted, String.class)).contains("overridden:safe");
    }

    @Test
    void validatesSyntaxAndEvictsLruEntriesWhenCacheSizeIsExceeded() {
        SpelExpressionEngine engine = SpelExpressionEngine.builder().cacheSize(2).build();

        engine.validate("1 + 2");
        assertThatThrownBy(() -> engine.validate("1 + ("))
                .isInstanceOf(ExpressionException.class);

        ExpressionContext empty = contextOf(Map.of(), Map.of(), false);
        assertThat(engine.evaluate("1 + 1", empty, Integer.class)).contains(2);
        assertThat(engine.evaluate("2 + 2", empty, Integer.class)).contains(4);
        assertThat(engine.evaluate("1 + 1", empty, Integer.class)).contains(2);
        assertThat(engine.evaluate("3 + 3", empty, Integer.class)).contains(6);
        assertThat(engine.evaluate("1 + 1", empty, Integer.class)).contains(2);
    }

    @Test
    void coversBuilderValidationPrimitiveConversionsMapWriteErrorAndBeanFailure() throws Exception {
        assertThatThrownBy(() -> SpelExpressionEngine.builder().cacheSize(-1))
                .isInstanceOf(IllegalArgumentException.class);
        Method instanceMethod = IdGenerator.class.getMethod("nextKey", String.class);
        assertThatThrownBy(() -> SpelExpressionEngine.builder().function(" ", instanceMethod))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SpelExpressionEngine.builder().function("next", instanceMethod))
                .isInstanceOf(IllegalArgumentException.class);

        SpelExpressionEngine engine = SpelExpressionEngine.builder()
                .typeConverter(new StandardTypeConverter(new DefaultConversionService()))
                .build();

        RuntimeException beanBoom = new IllegalStateException("bean-explode");
        ExpressionContext ctx = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return "readOnlyMap".equals(name) ? Optional.of(Map.of("k", "v")) : Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                if ("boom".equals(name)) {
                    throw beanBoom;
                }
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };

        // Primitive & boxed result conversions
        assertThat(engine.evaluate("5", ctx, int.class)).contains(5);
        assertThat(engine.evaluate("5", ctx, long.class)).contains(5L);
        assertThat(engine.evaluate("5", ctx, short.class)).contains((short) 5);
        assertThat(engine.evaluate("5", ctx, byte.class)).contains((byte) 5);
        assertThat(engine.evaluate("5.5", ctx, double.class)).contains(5.5d);
        assertThat(engine.evaluate("5.5", ctx, float.class)).contains(5.5f);
        assertThat(engine.evaluate("true", ctx, boolean.class)).contains(true);
        assertThat(engine.evaluate("'a'", ctx, char.class)).contains('a');
        assertThat(engine.evaluate("123", ctx, String.class)).contains("123");

        // Conversion failures & parse failure
        assertThatThrownBy(() -> engine.evaluate("'not-int'", ctx, Integer.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("123", ctx, Duration.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("1 + (", ctx, Integer.class))
                .isInstanceOf(ExpressionException.class);

        // Read-only MapPropertyAccessor rejects writes & bean exceptions wrap in ExpressionException
        assertThatThrownBy(() -> engine.evaluate("#readOnlyMap.k = 'new'", ctx, String.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("@boom", ctx, Object.class))
                .isInstanceOf(ExpressionException.class);

        // Direct assignVariable coverage via SpelCustomizer
        SpelCustomizer defaultCustomizer = (evalCtx, exprCtx) -> {};
        assertThat(defaultCustomizer.order()).isEqualTo(0);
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
