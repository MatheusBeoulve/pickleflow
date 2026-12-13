package io.pickleflow.expression.cel;

import dev.cel.common.CelFunctionDecl;
import dev.cel.common.CelOverloadDecl;
import dev.cel.common.types.SimpleType;
import dev.cel.compiler.CelCompilerBuilder;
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
import java.util.List;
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
                            builder.addFunctionDeclarations(
                                    CelFunctionDecl.newFunctionDeclaration("greet",
                                            CelOverloadDecl.newGlobalOverload("greet_string",
                                                    "Greets a name", SimpleType.STRING, SimpleType.STRING)));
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

    /** First ordered customizer. */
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

    /** Second ordered customizer overriding tag_fn. */
    public static final class SecondCustomizer implements CelCustomizer {
        @Override
        public int order() {
            return 10;
        }

        @Override
        public void customizeCompiler(CelCompilerBuilder builder) {
            builder.addFunctionDeclarations(
                    CelFunctionDecl.newFunctionDeclaration("tagFn",
                            CelOverloadDecl.newGlobalOverload("tag_fn",
                                    "Tags a string", SimpleType.STRING, SimpleType.STRING)));
        }

        @Override
        public void customizeRuntime(CelRuntimeBuilder builder) {
            builder.addFunctionBindings(CelFunctionBinding.from("tagFn", String.class, s -> "second:" + s));
        }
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
