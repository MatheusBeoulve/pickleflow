package io.pickleflow.runner.core;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.AroundDefinition;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.ObserverDefinition;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.ParameterTypeDefinition;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.StepDefinition;
import io.pickleflow.platform.api.TagDefinition;
import io.pickleflow.runtime.Launcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PickleFlowRuntimeTest {

    @Test
    void assemblesLauncherWithConfigurationQueryFilterAndExpressionContext() {
        List<String> executed = new CopyOnWriteArrayList<>();
        Leaf smoke = scenario("f.feature:4", "Smoke checkout", List.of(new Tag("smoke", Map.of(), 3, 1)), executed);
        Leaf slow = scenario("f.feature:10", "Slow billing", List.of(new Tag("slow", Map.of(), 9, 1)), executed);
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "Checkout", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(smoke, slow));

        Configuration config = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                if (PickleFlowRuntime.QUERY_KEY.equals(key)) {
                    return Optional.of(clazz.cast("@smoke and not @slow"));
                }
                if ("gateway.env".equals(key)) {
                    return Optional.of(clazz.cast("staging"));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        ExpressionEngine echoEngine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                return Optional.of(clazz.cast("eval:" + expression));
            }
        };

        Launcher launcher = PickleFlowRuntime.builder(PickleFlowRuntimeTest.class.getClassLoader())
                .discover(false)
                .configuration(config)
                .objects(new MapContainer())
                .expressionEngine(echoEngine)
                .features(List.of(feature))
                .build();

        Result result = launcher.run();
        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(executed).containsExactly("Smoke checkout:staging:eval:1+1");
    }

    @Test
    void queryFilteringPreservesContainerSelectors() {
        List<String> executed = new CopyOnWriteArrayList<>();
        Leaf smoke = scenario("f1.feature:4", "Smoke checkout", List.of(new Tag("smoke", Map.of(), 3, 1)), executed);
        Leaf otherSmoke = scenario("f2.feature:4", "Other smoke", List.of(new Tag("smoke", Map.of(), 3, 1)), executed);
        Container feature1 = new Container(
                new Descriptor("f1.feature:1", Descriptor.Kind.FEATURE, "Checkout", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(smoke));
        Container feature2 = new Container(
                new Descriptor("f2.feature:1", Descriptor.Kind.FEATURE, "Billing", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(otherSmoke));

        Configuration config = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                if (PickleFlowRuntime.QUERY_KEY.equals(key)) {
                    return Optional.of(clazz.cast("@smoke"));
                }
                if ("gateway.env".equals(key)) {
                    return Optional.of(clazz.cast("staging"));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };

        ExpressionEngine echoEngine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                return Optional.of(clazz.cast("eval:" + expression));
            }
        };

        Launcher launcher = PickleFlowRuntime.builder(PickleFlowRuntimeTest.class.getClassLoader())
                .discover(false)
                .configuration(config)
                .objects(new MapContainer())
                .expressionEngine(echoEngine)
                .select(node -> "f1.feature:1".equals(node.descriptor().id()))
                .features(List.of(feature1, feature2))
                .build();

        Result result = launcher.run();
        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(executed).containsExactly("Smoke checkout:staging:eval:1+1");
    }

    @Test
    void discoverPlanFiltersBySelectorAndQueryWithoutProviders() {
        URI uri = URI.create("classpath:features/cart.feature");
        Scenario smoke = new Scenario("Smoke cart", "", List.of(new Tag("smoke", Map.of(), 3, 3)),
                List.of(), List.of(), uri, 4, 3, null);
        Scenario slow = new Scenario("Slow cart", "", List.of(new Tag("slow", Map.of(), 7, 3)),
                List.of(), List.of(), uri, 8, 3, null);
        Feature feature = new Feature("en", false, "Cart", "", List.of(), null,
                List.of(smoke, slow), List.of(), List.of(), uri, 1, 1);

        ExecutableSpecification spec = new ExecutableSpecification() {
            @Override
            public List<FeatureLocation> features() {
                return List.of(new FeatureLocation.Read("features/cart.feature", uri, List.of(feature)));
            }

            @Override
            public List<StepDefinition> steps() {
                return List.of();
            }

            @Override
            public List<ParameterTypeDefinition> parameterTypes() {
                return List.of();
            }

            @Override
            public List<AroundDefinition> arounds() {
                return List.of();
            }

            @Override
            public List<ObserverDefinition> observers() {
                return List.of();
            }

            @Override
            public List<TagDefinition> tags() {
                return List.of();
            }
        };

        Container plan = PickleFlowRuntime.discoverPlan(
                PickleFlowRuntimeTest.class.getClassLoader(),
                Map.of(PickleFlowRuntime.QUERY_KEY, "@smoke and not @slow"),
                node -> "features/cart.feature:1".equals(node.descriptor().id()),
                List.of(spec));

        assertThat(plan.children()).hasSize(1);
        Container plannedFeature = (Container) plan.children().get(0);
        assertThat(plannedFeature.children())
                .extracting(child -> child.descriptor().name())
                .containsExactly("Smoke cart");
    }

    @Test
    void restrictedContextStillReadsConfigurationAndSupportsTypedOverridesAndEngineSelection() {
        List<String> captured = new CopyOnWriteArrayList<>();
        Leaf step = new Leaf(
                new Descriptor("s1", Descriptor.Kind.SCENARIO, "Restricted", "scenario",
                        null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> captured.add(lifetime.getInstance(Resolver.class).text("#{check}")));
        Container feature = new Container(
                new Descriptor("f1", Descriptor.Kind.FEATURE, "Feature", "feature",
                        null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(step));

        ExpressionEngine inspector = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                String summary = context.restricted() + "|"
                        + context.variable("secret.token").isPresent() + "|"
                        + context.variable("scenario").map(v -> String.valueOf(((Map<?, ?>) v).get("name")))
                                .orElse("missing");
                return Optional.of(clazz.cast(summary));
            }
        };

        Result restrictedResult = PickleFlowRuntime.builder(PickleFlowRuntimeTest.class.getClassLoader())
                .discover(false)
                .overrides(Map.of(
                        PickleFlowRuntime.RESTRICTED_KEY, "true",
                        "secret.token", "top-secret"))
                .objects(new MapContainer())
                .expressionEngine(inspector)
                .features(List.of(feature))
                .build()
                .run();

        assertThat(restrictedResult.status()).isEqualTo(Status.PASSED);
        assertThat(captured).containsExactly("true|true|Restricted");

        List<String> typedSummaries = new CopyOnWriteArrayList<>();
        Leaf typedStep = new Leaf(
                new Descriptor("s2", Descriptor.Kind.SCENARIO, "Typed", "scenario",
                        null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> {
                    Configuration cfg = lifetime.getInstance(Configuration.class);
                    typedSummaries.add(cfg.get("timeout.ms", Long.class).orElseThrow() + "|"
                            + cfg.get("ratio", Double.class).orElseThrow() + "|"
                            + cfg.get("wait", Duration.class).orElseThrow());
                });
        Container typedFeature = new Container(
                new Descriptor("f2", Descriptor.Kind.FEATURE, "Feature", "feature",
                        null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(typedStep));
        Result longResult = PickleFlowRuntime.builder(PickleFlowRuntimeTest.class.getClassLoader())
                .discover(false)
                .overrides(Map.of(
                        "timeout.ms", "9876543210",
                        "ratio", "0.25",
                        "wait", "PT5S"))
                .objects(new MapContainer())
                .features(List.of(typedFeature))
                .build()
                .run();
        assertThat(longResult.status()).isEqualTo(Status.PASSED);
        assertThat(typedSummaries).containsExactly("9876543210|0.25|PT5S");

        assertThatThrownBy(() -> PickleFlowRuntime.builder(PickleFlowRuntimeTest.class.getClassLoader())
                .discover(false)
                .overrides(Map.of(PickleFlowRuntime.EXPRESSION_ENGINE_KEY, "missing-engine"))
                .objects(new MapContainer())
                .build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing-engine");
    }

    @Test
    void supportsCustomValueSyntaxAndClosesDiscoveredAutoCloseableConfigurationOnBuildFailure(
            @TempDir Path tempDir) throws Exception {
        List<String> resolved = new CopyOnWriteArrayList<>();
        ValueSyntax customSyntax = new ValueSyntax(
                new ValueSyntax.Delimiters("<<", ">>"), "|",
                new ValueSyntax.Delimiters("<%", "%>"));
        Leaf step = new Leaf(
                new Descriptor("s1", Descriptor.Kind.SCENARIO, "Syntax", "scenario",
                        null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> resolved.add(lifetime.getInstance(Resolver.class)
                        .text("<<env|local>>:<%1+1%>:${untouched}")));
        Container feature = new Container(
                new Descriptor("f1", Descriptor.Kind.FEATURE, "Feature", "feature",
                        null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(step));
        ExpressionEngine echo = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                return Optional.of(clazz.cast("eval(" + expression + ")"));
            }
        };

        Result result = PickleFlowRuntime.builder(PickleFlowRuntimeTest.class.getClassLoader())
                .discover(false)
                .overrides(Map.of("env", "qa"))
                .objects(new MapContainer())
                .expressionEngine(echo)
                .valueSyntax(customSyntax)
                .features(List.of(feature))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(resolved).containsExactly("qa:eval(1+1):${untouched}");

        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(ConfigurationProvider.class.getName()),
                ClosableConfigProvider.class.getName() + "\n");
        ClosableConfigProvider.CLOSED.set(false);
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, PickleFlowRuntimeTest.class.getClassLoader())) {
            assertThatThrownBy(() -> PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .overrides(Map.of(PickleFlowRuntime.EXPRESSION_ENGINE_KEY, "missing-engine"))
                    .objects(new MapContainer())
                    .build())
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(ClosableConfigProvider.CLOSED.get()).isTrue();
    }

    /** Test ConfigurationProvider returning an AutoCloseable Configuration. */
    public static final class ClosableConfigProvider implements ConfigurationProvider {
        static final AtomicBoolean CLOSED = new AtomicBoolean();

        @Override
        public int priority() {
            return 1000;
        }

        @Override
        public Configuration create(ClassLoader loader, Map<String, String> overrides) {
            return new ClosableConfiguration(Map.copyOf(overrides));
        }

        private static final class ClosableConfiguration implements Configuration, AutoCloseable {
            private final Map<String, String> values;

            private ClosableConfiguration(Map<String, String> values) {
                this.values = values;
            }

            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                String raw = values.get(key);
                if (raw != null && clazz == String.class) {
                    return Optional.of(clazz.cast(raw));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }

            @Override
            public void close() {
                CLOSED.set(true);
            }
        }
    }

    @Test
    void discoversAndOrdersObserverProvidersWithLifetimeAccess(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(ObserverProvider.class.getName()),
                SecondObserverProvider.class.getName() + "\n" + FirstObserverProvider.class.getName() + "\n");

        List<String> events = new CopyOnWriteArrayList<>();
        Configuration config = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                if ("observer.tag".equals(key)) {
                    return Optional.of(clazz.cast("runtime-tag"));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        MapContainer container = new MapContainer();
        container.addInstance(List.class, events);
        Leaf scenario = new Leaf(
                new Descriptor("s1", Descriptor.Kind.SCENARIO, "One", "scenario", null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(), lifetime -> { });
        Container feature = new Container(
                new Descriptor("f1", Descriptor.Kind.FEATURE, "Feature", "feature", null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));

        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, PickleFlowRuntimeTest.class.getClassLoader())) {
            Launcher launcher = PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .configuration(config)
                    .objects(container)
                    .features(List.of(feature))
                    .build();

            Result result = launcher.run();
            assertThat(result.status()).isEqualTo(Status.PASSED);
        }

        assertThat(events).containsExactly(
                "first:runtime-tag:runtime-tag",
                "second:runtime-tag:runtime-tag",
                "close:second",
                "close:first");
    }

    @Test
    void coversAssembleEmptyConfigurationConversionsNegativeParallelismAndEngineDiscovery(@TempDir Path tempDir)
            throws Exception {
        // Negative parallelism fails
        assertThatThrownBy(() -> PickleFlowRuntime.builder(PickleFlowRuntimeTest.class.getClassLoader())
                .discover(false)
                .overrides(Map.of(PickleFlowRuntime.PARALLELISM_KEY, "-1"))
                .objects(new MapContainer())
                .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(PickleFlowRuntime.PARALLELISM_KEY);

        // assemble() + emptyConfiguration conversion checks (Integer, Boolean, failures, unsupported type, getList)
        List<String> seen = new CopyOnWriteArrayList<>();
        Leaf step = new Leaf(
                new Descriptor("s1", Descriptor.Kind.SCENARIO, "One", "scenario", null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> {
                    Configuration cfg = lifetime.getInstance(Configuration.class);
                    seen.add(cfg.get("n", Integer.class).orElseThrow() + "|"
                            + cfg.get("flag", Boolean.class).orElseThrow() + "|"
                            + cfg.getList("any", String.class));
                    assertThatThrownBy(() -> cfg.get("badInt", Integer.class)).isInstanceOf(ClassCastException.class);
                    assertThatThrownBy(() -> cfg.get("badInt", Long.class)).isInstanceOf(ClassCastException.class);
                    assertThatThrownBy(() -> cfg.get("badInt", Double.class)).isInstanceOf(ClassCastException.class);
                    assertThatThrownBy(() -> cfg.get("badInt", Duration.class)).isInstanceOf(ClassCastException.class);
                    assertThatThrownBy(() -> cfg.get("n", Object.class)).isInstanceOf(ClassCastException.class);
                });
        Container feature = new Container(
                new Descriptor("f1", Descriptor.Kind.FEATURE, "F", "feature", null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(step));

        // assemble with ServiceLoader Engine & ObjectContainerProvider
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(ObjectContainerProvider.class.getName()),
                StubContainerProvider.class.getName() + "\n");
        Files.writeString(services.resolve(ExpressionEngine.class.getName()),
                StubExpressionEngine.class.getName() + "\n");
        Files.writeString(tempDir.resolve("pickleflow.properties"),
                PickleFlowRuntime.QUERY_KEY + "=@smoke\n");
        Files.writeString(tempDir.resolve("junit-platform.properties"),
                PickleFlowRuntime.QUERY_KEY + "=@junit\n");

        List<Event> events = new CopyOnWriteArrayList<>();
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, PickleFlowRuntimeTest.class.getClassLoader())) {
            Result result = PickleFlowRuntime.assemble(
                    loader,
                    Map.of("n", "7", "flag", "true", "badInt", "nope",
                            PickleFlowRuntime.PARALLELISM_KEY, "1",
                            PickleFlowRuntime.EXPRESSION_ENGINE_KEY, "Stub"),
                    node -> true,
                    List.of(events::add))
                    .run();
            assertThat(result.status()).isEqualTo(Status.PASSED);
            assertThat(events).isNotEmpty();

            // ServiceLoader ExpressionEngine matching by FQCN, simple name, and default
            Map<String, String> typedOverrides = Map.of("n", "7", "flag", "true", "badInt", "nope");
            assertThat(PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .overrides(Map.of("n", "7", "flag", "true", "badInt", "nope",
                            PickleFlowRuntime.EXPRESSION_ENGINE_KEY, StubExpressionEngine.class.getName()))
                    .features(List.of(feature))
                    .build()
                    .run()
                    .status()).isEqualTo(Status.PASSED);
            assertThat(PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .overrides(Map.of("n", "7", "flag", "true", "badInt", "nope",
                            PickleFlowRuntime.EXPRESSION_ENGINE_KEY, "StubExpressionEngine"))
                    .features(List.of(feature))
                    .build()
                    .run()
                    .status()).isEqualTo(Status.PASSED);
            assertThat(PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .overrides(typedOverrides)
                    .features(List.of(feature))
                    .build()
                    .run()
                    .status()).isEqualTo(Status.PASSED);

            // discoverPlan reading pickleflow.properties, junit-platform.properties, system property, and blank override
            Container emptyDiscovered = PickleFlowRuntime.discoverPlan(loader, Map.of(), node -> true);
            assertThat(emptyDiscovered.children()).isEmpty();
            Container blankQuery = PickleFlowRuntime.discoverPlan(
                    loader, Map.of(PickleFlowRuntime.QUERY_KEY, "   "), node -> true);
            assertThat(blankQuery.children()).isEmpty();

            // discoverPlan with specs and system property query
            URI uri = URI.create("classpath:features/q.feature");
            Scenario s = new Scenario("S1", "", List.of(new Tag("sys", Map.of(), 2, 1)),
                    List.of(), List.of(), uri, 3, 1, null);
            Feature f = new Feature("en", false, "Q", "", List.of(), null,
                    List.of(s), List.of(), List.of(), uri, 1, 1);
            ExecutableSpecification spec = singleFeatureSpec("features/q.feature", uri, f);
            System.setProperty(PickleFlowRuntime.QUERY_KEY, "@sys");
            try {
                Container sysFiltered = PickleFlowRuntime.discoverPlan(
                        loader, Map.of(), node -> true, List.of(spec));
                assertThat(sysFiltered.children()).hasSize(1);
            } finally {
                System.clearProperty(PickleFlowRuntime.QUERY_KEY);
            }
            Container propFiltered = PickleFlowRuntime.discoverPlan(
                    loader, Map.of(), node -> true, List.of(spec));
            assertThat(propFiltered.children()).isEmpty();

            // Check junit-platform.properties fallback in isolated dir without pickleflow.properties
            Path junitOnlyDir = tempDir.resolve("junit-only");
            Files.createDirectories(junitOnlyDir);
            Files.writeString(junitOnlyDir.resolve("junit-platform.properties"),
                    PickleFlowRuntime.QUERY_KEY + "=@missing\n");
            try (URLClassLoader junitLoader = new URLClassLoader(
                    new URL[]{junitOnlyDir.toUri().toURL()}, PickleFlowRuntimeTest.class.getClassLoader())) {
                Container junitFiltered = PickleFlowRuntime.discoverPlan(
                        junitLoader, Map.of(), node -> true, List.of(spec));
                assertThat(junitFiltered.children()).isEmpty();
            }
        }
        assertThat(seen).containsExactly("7|true|[]", "7|true|[]", "7|true|[]");
    }

    @Test
    void suppressesCloseExceptionWhenBuildFailsWithClosableConfiguration(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(ConfigurationProvider.class.getName()),
                FailingCloseConfigProvider.class.getName() + "\n");

        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, PickleFlowRuntimeTest.class.getClassLoader())) {
            assertThatThrownBy(() -> PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .overrides(Map.of(PickleFlowRuntime.EXPRESSION_ENGINE_KEY, "nonexistent"))
                    .objects(new MapContainer())
                    .build())
                    .isInstanceOf(IllegalStateException.class)
                    .satisfies(e -> assertThat(e.getSuppressed())
                            .hasSize(1)
                            .allSatisfy(s -> assertThat(s).hasMessage("close-failed")));
        }
    }

    private static ExecutableSpecification singleFeatureSpec(String location, URI uri, Feature feature) {
        return new ExecutableSpecification() {
            @Override
            public List<FeatureLocation> features() {
                return List.of(new FeatureLocation.Read(location, uri, List.of(feature)));
            }

            @Override
            public List<StepDefinition> steps() {
                return List.of();
            }

            @Override
            public List<ParameterTypeDefinition> parameterTypes() {
                return List.of();
            }

            @Override
            public List<AroundDefinition> arounds() {
                return List.of();
            }

            @Override
            public List<ObserverDefinition> observers() {
                return List.of();
            }

            @Override
            public List<TagDefinition> tags() {
                return List.of();
            }
        };
    }

    /** Test ObjectContainerProvider for assemble() tests. */
    public static final class StubContainerProvider implements ObjectContainerProvider {
        @Override
        public ObjectContainer create(Configuration configuration, ClassLoader loader) {
            return new MapContainer();
        }
    }

    /** Test ExpressionEngine discovered via ServiceLoader. */
    public static final class StubExpressionEngine implements ExpressionEngine {
        @Override
        public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
            return Optional.of(clazz.cast(expression));
        }
    }

    /** ConfigurationProvider whose close() throws to test exception suppression on build failure. */
    public static final class FailingCloseConfigProvider implements ConfigurationProvider {
        @Override
        public int priority() {
            return 2000;
        }

        @Override
        public Configuration create(ClassLoader loader, Map<String, String> overrides) {
            return new FailingCloseConfiguration(Map.copyOf(overrides));
        }

        private static final class FailingCloseConfiguration implements Configuration, AutoCloseable {
            private final Map<String, String> values;

            private FailingCloseConfiguration(Map<String, String> values) {
                this.values = values;
            }

            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                String raw = values.get(key);
                if (raw != null && clazz == String.class) {
                    return Optional.of(clazz.cast(raw));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }

            @Override
            public void close() {
                throw new IllegalStateException("close-failed");
            }
        }
    }

    /** First ordered test observer provider. */
    public static final class FirstObserverProvider implements ObserverProvider {
        @Override
        public int order() {
            return -10;
        }

        @Override
        public List<Function<Lifetime, EventListener>> observers(Configuration configuration, ClassLoader loader) {
            String tag = configuration.get("observer.tag", String.class).orElse("missing");
            return List.of(
                    lifetime -> null,
                    lifetime -> new RecordingObserver("first:" + tag, "first", lifetime));
        }
    }

    /** Second ordered test observer provider. */
    public static final class SecondObserverProvider implements ObserverProvider {
        @Override
        public int order() {
            return 10;
        }

        @Override
        public List<Function<Lifetime, EventListener>> observers(Configuration configuration, ClassLoader loader) {
            String tag = configuration.get("observer.tag", String.class).orElse("missing");
            return List.of(lifetime -> new RecordingObserver("second:" + tag, "second", lifetime));
        }
    }

    private static final class RecordingObserver implements EventListener, AutoCloseable {
        private final String prefix;
        private final String id;
        private final List<String> log;
        private final Resolver resolver;

        @SuppressWarnings("unchecked")
        private RecordingObserver(String prefix, String id, Lifetime lifetime) {
            this.prefix = prefix;
            this.id = id;
            this.log = lifetime.getInstance(List.class);
            this.resolver = lifetime.getInstance(Resolver.class);
        }

        @Override
        public void on(Event event) {
            if (event instanceof Completed completed && completed.node().descriptor().kind() == Descriptor.Kind.RUN) {
                log.add(prefix + ":" + resolver.text("${observer.tag}"));
            }
        }

        @Override
        public void close() {
            log.add("close:" + id);
        }
    }

    private static Leaf scenario(String id, String name, List<Tag> tags, List<String> executed) {
        return new Leaf(
                new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", null, Location.UNKNOWN, tags),
                List.of(), List.of(), List.of(),
                lifetime -> {
                    Resolver resolver = lifetime.getInstance(Resolver.class);
                    executed.add(name + ":" + resolver.text("${gateway.env}") + ":" + resolver.text("#{1+1}"));
                });
    }

    private static final class MapContainer implements ObjectContainer {

        private final Map<Class<?>, Object> instances = new LinkedHashMap<>();

        @Override
        public void addClass(Class<?> glueClass) {}

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            instances.put(type, instance);
        }

        @Override
        public Lifetime open(String scope) {
            return new MapLifetime(new LinkedHashMap<>(instances));
        }
    }

    private static final class MapLifetime implements Lifetime {

        private final Map<Class<?>, Object> objects;
        private final List<MapLifetime> children = new ArrayList<>();

        private MapLifetime(Map<Class<?>, Object> objects) {
            this.objects = objects;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            Object found = objects.get(type);
            if (found == null) {
                throw new NoSuchElementException(type.getName());
            }
            return type.cast(found);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            objects.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {}

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            try {
                return Optional.of(getInstance(type));
            } catch (NoSuchElementException e) {
                return Optional.empty();
            }
        }

        @Override
        public Lifetime open(String scope) {
            MapLifetime child = new MapLifetime(new LinkedHashMap<>(objects));
            children.add(child);
            return child;
        }

        @Override
        public void close() {
            children.forEach(MapLifetime::close);
        }
    }
}
