package io.pickleflow.runner.core;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.runtime.Launcher;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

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
