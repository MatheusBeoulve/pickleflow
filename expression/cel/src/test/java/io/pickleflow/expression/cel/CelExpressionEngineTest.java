package io.pickleflow.expression.cel;

import dev.cel.common.types.SimpleType;
import dev.cel.compiler.CelCompilerBuilder;
import dev.cel.parser.CelStandardMacro;
import dev.cel.runtime.CelFunctionBinding;
import dev.cel.runtime.CelRuntimeBuilder;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CelExpressionEngineTest {

    @Test
    void serviceLoaderDiscoversEngineAndEvaluatesMapsListsExtensionsAndPrimitives() {
        ExpressionEngine engine = ServiceLoader.load(ExpressionEngine.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(CelExpressionEngine.class::isInstance)
                .findFirst()
                .orElseThrow();

        ExpressionContext context = contextOf(
                Map.of(
                        "scenario", Map.of(
                                "name", "checkout",
                                "id", "checkout.feature:10",
                                "tags", Map.of("Timeout", Map.of("value", 30))),
                        "isCI", true,
                        "retries", 3,
                        "items", List.of(1, 2, 3, 4)
                ),
                Map.of("envBean", Map.of("region", "us-east-1")),
                false
        );

        assertThat(engine.evaluate("scenario.name", context, String.class)).contains("checkout");
        assertThat(engine.evaluate("scenario.tags.Timeout.value", context, Integer.class)).contains(30);
        assertThat(engine.evaluate("scenario.name.upperAscii()", context, String.class)).contains("CHECKOUT");
        assertThat(engine.evaluate("isCI ? 60 : 15", context, Integer.class)).contains(60);
        assertThat(engine.evaluate("retries + 2", context, int.class)).contains(5);
        assertThat(engine.evaluate("retries + 2", context, Long.class)).contains(5L);
        assertThat(engine.evaluate("retries + 2", context, String.class)).contains("5");
        assertThat(engine.evaluate("items.exists(x, x > 2)", context, boolean.class)).contains(true);
        assertThat(engine.evaluate("envBean.region", context, String.class)).contains("us-east-1");
        assertThat(engine.evaluate("null", context, Object.class)).isEmpty();
    }

    @Test
    void enforcesRestrictedModeAndErrorContracts() {
        CelExpressionEngine engine = new CelExpressionEngine();
        ExpressionContext restricted = contextOf(
                Map.of("scenario", Map.of("name", "safe"), "env", "ci"),
                Map.of("secretBean", Map.of("token", "xyz")),
                true
        );

        assertThat(engine.evaluate("scenario.name.upperAscii()", restricted, String.class)).contains("SAFE");
        assertThatThrownBy(() -> engine.evaluate("secretBean.token", restricted, String.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("missingVar", restricted, String.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("1 + (", restricted, Integer.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("env", restricted, Integer.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("1000", restricted, Byte.class))
                .isInstanceOf(ClassCastException.class);
    }

    @Test
    void supportsCachingBuilderFunctionsAndDiscoveredCustomizers(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(CelCustomizer.class.getName()),
                SecondCustomizer.class.getName() + "\n" + FirstCustomizer.class.getName() + "\n");

        List<String> orderLog = new ArrayList<>();
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, CelExpressionEngineTest.class.getClassLoader())) {
            CelExpressionEngine engine = CelExpressionEngine.builder()
                    .cacheSize(2)
                    .function(CelFunctionBinding.from("greet", String.class, name -> "hi-" + name))
                    .customizer(new CelCustomizer() {
                        @Override
                        public int order() {
                            return 100;
                        }

                        @Override
                        public void customizeCompiler(CelCompilerBuilder builder) {
                            builder.setStandardMacros(CelStandardMacro.STANDARD_MACROS);
                        }

                        @Override
                        public void customizeRuntime(CelRuntimeBuilder builder) {
                            orderLog.add("explicit-unrestricted");
                        }

                        @Override
                        public void customizeRestrictedRuntime(CelRuntimeBuilder builder) {
                            orderLog.add("explicit-restricted");
                        }
                    })
                    .discover(loader)
                    .build();

            ExpressionContext unrestricted = contextOf(Map.of("x", 1), Map.of("orderLog", orderLog), false);
            assertThat(engine.evaluate("greet('world')", unrestricted, String.class)).contains("hi-world");
            assertThat(engine.evaluate("tagFn('ok')", unrestricted, String.class)).contains("first:ok");
            assertThat(engine.evaluate("x + 1", unrestricted, Integer.class)).contains(2);
            assertThat(engine.evaluate("tagFn('again')", unrestricted, String.class)).contains("first:again");

            ExpressionContext restricted = contextOf(Map.of("x", 1), Map.of(), true);
            assertThatThrownBy(() -> engine.evaluate("greet('world')", restricted, String.class))
                    .isInstanceOf(ExpressionException.class);
            assertThatThrownBy(() -> engine.evaluate("tagFn('no')", restricted, String.class))
                    .isInstanceOf(ExpressionException.class);
            assertThat(engine.evaluate("x + 2", restricted, Integer.class)).contains(3);
        }

        assertThat(orderLog).containsExactly("explicit-restricted", "explicit-unrestricted");

        CelExpressionEngine uncached = CelExpressionEngine.builder().cacheSize(0).build();
        assertThat(uncached.evaluate("1 + 2", contextOf(Map.of(), Map.of(), false), Integer.class)).contains(3);
    }

    /** First ordered customizer whose binding wins over higher-order customizers. */
    public static final class FirstCustomizer implements CelCustomizer {
        @Override
        public int order() {
            return -10;
        }

        @Override
        public void customizeRuntime(CelRuntimeBuilder builder) {
            builder.addFunctionBindings(CelFunctionBinding.from("tagFn", String.class, s -> "first:" + s));
        }
    }

    /** Second ordered customizer; lower-order {@link FirstCustomizer} takes precedence. */
    public static final class SecondCustomizer implements CelCustomizer {
        @Override
        public int order() {
            return 10;
        }

        @Override
        public void customizeRuntime(CelRuntimeBuilder builder) {
            builder.addFunctionBindings(CelFunctionBinding.from("tagFn", String.class, s -> "second:" + s));
        }
    }

    @Test
    void supportsPropFunctionMapNormalizationCyclicDetectionErrorWrappingAndFloatBounds() {
        CelExpressionEngine engine = new CelExpressionEngine();
        Map<Integer, String> intKeyMap = Map.of(1, "one");
        Map<String, Object> nullableMap = new HashMap<>();
        nullableMap.put("present", null);
        Map<Object, Object> cyclic = new LinkedHashMap<>();
        cyclic.put("self", cyclic);

        IllegalStateException boom = new IllegalStateException("bean-failed");
        ExpressionContext context = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return switch (name) {
                    case "shop.currency" -> Optional.of("BRL");
                    case "intMap" -> Optional.of(intKeyMap);
                    case "nullableMap" -> Optional.of(nullableMap);
                    case "cyclic" -> Optional.of(cyclic);
                    case "brokenVar" -> throw boom;
                    default -> Optional.empty();
                };
            }

            @Override
            public Optional<Object> bean(String name) {
                if ("brokenBean".equals(name)) {
                    throw boom;
                }
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };

        assertThat(engine.evaluate("prop('shop.currency')", context, String.class)).contains("BRL");
        assertThat(engine.evaluate("prop('missing.key', 'USD')", context, String.class)).contains("USD");
        assertThat(engine.evaluate("intMap[1]", context, String.class)).contains("one");
        assertThat(engine.evaluate("'present' in nullableMap", context, Boolean.class)).contains(true);
        assertThat(engine.evaluate("nullableMap.present", context, Object.class)).isEmpty();
        assertThatThrownBy(() -> engine.evaluate("cyclic", context, Object.class))
                .isInstanceOf(ExpressionException.class)
                .hasMessageContaining("Cyclic");
        assertThatThrownBy(() -> engine.evaluate("brokenVar", context, Object.class))
                .isInstanceOf(ExpressionException.class)
                .hasRootCause(boom);
        assertThatThrownBy(() -> engine.evaluate("brokenBean", context, Object.class))
                .isInstanceOf(ExpressionException.class)
                .hasRootCause(boom);
        assertThatThrownBy(() -> engine.evaluate("1e308", context, Float.class))
                .isInstanceOf(ClassCastException.class);
    }

    @Test
    void validatesSyntaxSupportsTypedPropDefaultsAndEnforcesRestrictedIterationLimits() {
        CelExpressionEngine engine = new CelExpressionEngine();
        engine.validate("1 + 2");
        assertThatThrownBy(() -> engine.validate("1 + ("))
                .isInstanceOf(ExpressionException.class);

        ExpressionContext typedProps = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return switch (name) {
                    case "retries.str" -> Optional.of("7");
                    case "retries.num" -> Optional.of(9);
                    case "flag.str" -> Optional.of("true");
                    case "flag.bool" -> Optional.of(true);
                    case "ratio.str" -> Optional.of("2.5");
                    case "ratio.num" -> Optional.of(3.5d);
                    case "items" -> Optional.of(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12));
                    default -> Optional.empty();
                };
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };

        assertThat(engine.evaluate("prop('retries.str', 3)", typedProps, Long.class)).contains(7L);
        assertThat(engine.evaluate("prop('retries.num', 3)", typedProps, Long.class)).contains(9L);
        assertThat(engine.evaluate("prop('retries.missing', 3)", typedProps, Long.class)).contains(3L);
        assertThat(engine.evaluate("prop('flag.str', false)", typedProps, Boolean.class)).contains(true);
        assertThat(engine.evaluate("prop('flag.bool', false)", typedProps, Boolean.class)).contains(true);
        assertThat(engine.evaluate("prop('flag.missing', false)", typedProps, Boolean.class)).contains(false);
        assertThat(engine.evaluate("prop('ratio.str', 1.25)", typedProps, Double.class)).contains(2.5d);
        assertThat(engine.evaluate("prop('ratio.num', 1.25)", typedProps, Double.class)).contains(3.5d);
        assertThat(engine.evaluate("prop('ratio.missing', 1.25)", typedProps, Double.class)).contains(1.25d);

        String heavyComprehension = "items.all(x, items.all(y, items.all(z, z > 0)))";
        assertThat(engine.evaluate(heavyComprehension, typedProps, Boolean.class)).contains(true);

        ExpressionContext restricted = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return typedProps.variable(name);
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return true;
            }
        };
        assertThatThrownBy(() -> engine.evaluate(heavyComprehension, restricted, Boolean.class))
                .isInstanceOf(ExpressionException.class);
    }

    @Test
    void serviceLoaderDiscoversCelExpressionEngine() {
        ExpressionEngine discovered = ServiceLoader.load(ExpressionEngine.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(CelExpressionEngine.class::isInstance)
                .findFirst()
                .orElseThrow();

        Optional<String> evaluated = discovered.evaluate(
                "scenario.name + ':' + prop('shop.currency', 'USD')",
                contextOf(Map.of("scenario", Map.of("name", "CEL Scenario"), "shop.currency", "EUR"), Map.of(), false),
                String.class);

        assertThat(evaluated).contains("CEL Scenario:EUR");
    }

    @Test
    void coversResultConversionsPropFailuresNormalizationsCacheAndCustomizerHooks() {
        assertThatThrownBy(() -> CelExpressionEngine.builder().cacheSize(-1))
                .isInstanceOf(IllegalArgumentException.class);

        CelCustomizer customizer = new CelCustomizer() {
            @Override
            public void customizeCompiler(CelCompilerBuilder builder) {
                builder.addVar("customVar", SimpleType.STRING);
            }

            @Override
            public void customizeRestrictedCompiler(CelCompilerBuilder builder) {
                builder.setStandardMacros(CelStandardMacro.STANDARD_MACROS);
            }

            @Override
            public void customizeRuntime(CelRuntimeBuilder builder) {
                builder.addFunctionBindings(CelFunctionBinding.from(
                        "tagPrefix", String.class, s -> "tag:" + s));
            }

            @Override
            public void customizeRestrictedRuntime(CelRuntimeBuilder builder) {
                builder.addFunctionBindings(CelFunctionBinding.from(
                        "safeEcho", String.class, s -> "safe:" + s));
            }
        };
        assertThat(customizer.order()).isEqualTo(0);

        CelExpressionEngine engine = CelExpressionEngine.builder()
                .cacheSize(0)
                .function(CelFunctionBinding.from("directFn", String.class, s -> s.toUpperCase(Locale.ROOT)))
                .customizer(customizer)
                .build();

        List<Object> listWithNull = new ArrayList<>();
        listWithNull.add((short) 4);
        listWithNull.add((byte) 2);
        listWithNull.add(1.5f);
        listWithNull.add(null);

        List<Object> cyclicList = new ArrayList<>();
        cyclicList.add(cyclicList);

        ExpressionContext ctx = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return switch (name) {
                    case "customVar" -> Optional.of("ok");
                    case "shortVal" -> Optional.of((short) 7);
                    case "byteVal" -> Optional.of((byte) 3);
                    case "floatVal" -> Optional.of(2.5f);
                    case "emptyMap" -> Optional.of(Map.of());
                    case "emptyList" -> Optional.of(List.of());
                    case "listWithNull" -> Optional.of(listWithNull);
                    case "cyclicList" -> Optional.of(cyclicList);
                    case "badNum" -> Optional.of("not-a-number");
                    case "badBool" -> Optional.of("maybe");
                    case "wrongType" -> Optional.of(List.of(1));
                    case "falseStr" -> Optional.of("FALSE");
                    default -> Optional.empty();
                };
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };

        assertThat(engine.evaluate("customVar", ctx, String.class)).contains("ok");
        assertThat(engine.evaluate("directFn('hi')", ctx, String.class)).contains("HI");
        assertThat(engine.evaluate("tagPrefix('a')", ctx, String.class)).contains("tag:a");
        assertThat(engine.evaluate("prop('missing.only')", ctx, Object.class)).isEmpty();
        assertThat(engine.evaluate("prop('falseStr', true)", ctx, Boolean.class)).contains(false);
        assertThat(engine.evaluate("emptyMap.size() + emptyList.size()", ctx, Integer.class)).contains(0);
        assertThat(engine.evaluate("listWithNull[0] + listWithNull[1]", ctx, int.class)).contains(6);
        assertThat(engine.evaluate("listWithNull[2]", ctx, float.class)).contains(1.5f);
        assertThat(engine.evaluate("listWithNull[3]", ctx, Object.class)).isEmpty();
        assertThat(engine.evaluate("shortVal", ctx, short.class)).contains((short) 7);
        assertThat(engine.evaluate("byteVal", ctx, byte.class)).contains((byte) 3);
        assertThat(engine.evaluate("shortVal", ctx, double.class)).contains(7.0d);
        assertThat(engine.evaluate("shortVal", ctx, float.class)).contains(7.0f);
        assertThat(engine.evaluate("floatVal", ctx, Double.class)).contains(2.5d);
        assertThat(engine.evaluate("shortVal", ctx, String.class)).contains("7");
        assertThat(engine.evaluate("true", ctx, boolean.class)).contains(true);
        assertThat(engine.evaluate("1 == 1", ctx, Boolean.class)).contains(true);

        // Overflow & invalid cast conversions
        assertThatThrownBy(() -> engine.evaluate("9223372036854775807", ctx, int.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("40000", ctx, Short.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("-40000", ctx, Short.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("200", ctx, Byte.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("-200", ctx, Byte.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> engine.evaluate("1", ctx, char.class))
                .isInstanceOf(ClassCastException.class);

        // Cyclic list and invalid prop conversions
        assertThatThrownBy(() -> engine.evaluate("cyclicList", ctx, Object.class))
                .isInstanceOf(ExpressionException.class)
                .hasMessageContaining("Cyclic");
        assertThatThrownBy(() -> engine.evaluate("prop('badNum', 1)", ctx, Long.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("prop('wrongType', 1)", ctx, Long.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("prop('badBool', false)", ctx, Boolean.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("prop('wrongType', false)", ctx, Boolean.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("prop('badNum', 1.0)", ctx, Double.class))
                .isInstanceOf(ExpressionException.class);
        assertThatThrownBy(() -> engine.evaluate("prop('wrongType', 1.0)", ctx, Double.class))
                .isInstanceOf(ExpressionException.class);

        // Restricted customizer hook
        ExpressionContext restrictedCtx = new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return true;
            }
        };
        assertThat(engine.evaluate("safeEcho('ok')", restrictedCtx, String.class)).contains("safe:ok");
    }

    private static ExpressionContext contextOf(Map<String, Object> variables,
                                               Map<String, Object> beans,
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
