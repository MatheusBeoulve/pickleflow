package io.pickleflow.runner.core;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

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
    void exposesTypedConfigViewVariableInExpressionContext() {
        List<String> captured = new CopyOnWriteArrayList<>();
        Leaf step = new Leaf(
                new Descriptor("s1", Descriptor.Kind.SCENARIO, "Config", "scenario", null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> captured.add(lifetime.getInstance(Resolver.class).text("#{config}")));
        Container feature = new Container(
                new Descriptor("f1", Descriptor.Kind.FEATURE, "Feature", "feature", null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(step));

        Configuration config = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                if ("retries".equals(key) && clazz == Integer.class) {
                    return Optional.of(clazz.cast(5));
                }
                if ("timeout".equals(key) && clazz == Long.class) {
                    return Optional.of(clazz.cast(30L));
                }
                if ("dryRun".equals(key) && clazz == Boolean.class) {
                    return Optional.of(clazz.cast(true));
                }
                if ("env".equals(key) && clazz == String.class) {
                    return Optional.of(clazz.cast("prod"));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                if ("tags".equals(key) && elementType == String.class) {
                    return List.of(elementType.cast("smoke"), elementType.cast("fast"));
                }
                return List.of();
            }
        };
        ExpressionEngine configInspector = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz) {
                PickleFlowRuntime.ConfigView view = (PickleFlowRuntime.ConfigView) context.variable("config")
                        .orElseThrow();
                String summary = view.string("env") + "|" + view.string("missing", "local") + "|"
                        + view.integer("retries") + "|" + view.integer("missingInt", 3) + "|"
                        + view.longValue("timeout") + "|" + view.longValue("missingLong", 10L) + "|"
                        + view.bool("dryRun") + "|" + view.bool("missingBool", false) + "|"
                        + view.list("tags");
                return Optional.of(clazz.cast(summary));
            }
        };

        Result result = PickleFlowRuntime.builder(PickleFlowRuntimeTest.class.getClassLoader())
                .discover(false)
                .configuration(config)
                .objects(new MapContainer())
                .expressionEngine(configInspector)
                .features(List.of(feature))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(captured).containsExactly("prod|local|5|3|30|10|true|false|[smoke, fast]");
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
