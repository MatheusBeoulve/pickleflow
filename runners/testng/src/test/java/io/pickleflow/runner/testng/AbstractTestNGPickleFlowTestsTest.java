package io.pickleflow.runner.testng;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Action;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.runner.core.PickleFlowRuntime;
import io.pickleflow.runtime.Launcher;
import org.junit.jupiter.api.Test;
import org.testng.TestListenerAdapter;
import org.testng.TestNG;
import org.testng.xml.XmlClass;
import org.testng.xml.XmlSuite;
import org.testng.xml.XmlTest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class AbstractTestNGPickleFlowTestsTest {

    public static final class MixedOutcomesSuite extends AbstractTestNGPickleFlowTests {
        static final AtomicInteger FEATURE_AROUND_COUNT = new AtomicInteger();

        public MixedOutcomesSuite() {}

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            FEATURE_AROUND_COUNT.set(0);

            Middleware featureHook = execution -> {
                FEATURE_AROUND_COUNT.incrementAndGet();
                execution.proceed();
            };

            Leaf pass = scenario("f.feature:4", "Passing", 4, List.of(new Tag("smoke", Map.of(), 3, 1)), l -> {});
            Leaf fail = scenario("f.feature:8", "Failing", 8, List.of(new Tag("smoke", Map.of(), 7, 1)), l -> {
                throw new AssertionError("boom");
            });
            Leaf pending = scenario("f.feature:12", "Pending", 12, List.of(new Tag("smoke", Map.of(), 11, 1)), l -> {
                throw new PendingException("wip");
            });
            Leaf filteredOut = scenario("f.feature:16", "Filtered out", 16, List.of(new Tag("slow", Map.of(), 15, 1)),
                    l -> {});

            Container feature = new Container(
                    new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "Sample", "feature", null,
                            new Location(1, 1), List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), List.of(featureHook), List.of(),
                    List.of(pass, fail, pending, filteredOut));

            Configuration config = mapConfig(overrides);
            return PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .configuration(config)
                    .objects(new TestObjectContainer())
                    .features(List.of(feature))
                    .listener(listener)
                    .build();
        }
    }

    @Test
    void runsSingleCoordinatorAndMapsOutcomesAndXmlParameters() {
        XmlSuite suite = new XmlSuite();
        suite.setName("PickleFlowTestNG");
        XmlTest xmlTest = new XmlTest(suite);
        xmlTest.setName("Smoke");
        xmlTest.setParameters(Map.of(PickleFlowRuntime.QUERY_KEY, "@smoke"));
        xmlTest.setXmlClasses(List.of(new XmlClass(MixedOutcomesSuite.class)));

        TestListenerAdapter adapter = new TestListenerAdapter();
        TestNG testNG = new TestNG(false);
        testNG.setXmlSuites(List.of(suite));
        testNG.addListener(adapter);
        testNG.run();

        assertThat(adapter.getPassedTests()).hasSize(1);
        assertThat(adapter.getFailedTests()).hasSize(1);
        assertThat(adapter.getFailedTests().get(0).getThrowable()).hasMessage("boom");
        assertThat(adapter.getSkippedTests()).hasSize(1);
        assertThat(adapter.getSkippedTests().get(0).getThrowable()).hasMessage("wip");
        assertThat(MixedOutcomesSuite.FEATURE_AROUND_COUNT.get()).isEqualTo(1);
    }

    private static Leaf scenario(String id, String name, int line, List<Tag> tags, Action action) {
        return new Leaf(new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", null,
                new Location(line, 3), tags), List.of(), List.of(), List.of(), action);
    }

    private static Configuration mapConfig(Map<String, String> values) {
        Map<String, String> copy = Map.copyOf(values);
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                String raw = copy.get(key);
                if (raw == null) {
                    return Optional.empty();
                }
                if (clazz == String.class) {
                    return Optional.of(clazz.cast(raw));
                }
                if (clazz == Integer.class) {
                    return Optional.of(clazz.cast(Integer.valueOf(raw)));
                }
                if (clazz == Boolean.class) {
                    return Optional.of(clazz.cast(Boolean.valueOf(raw)));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
    }

    private static final class TestObjectContainer implements ObjectContainer {
        @Override
        public void addClass(Class<?> glueClass) {}

        @Override
        public <T> void addInstance(Class<T> type, T instance) {}

        @Override
        public Lifetime open(String scope) {
            return new TestLifetime();
        }
    }

    private static final class TestLifetime implements Lifetime {
        private final Map<Class<?>, Object> instances = new LinkedHashMap<>();
        private final List<TestLifetime> children = new ArrayList<>();

        @Override
        public <T> T getInstance(Class<T> type) {
            Object found = instances.get(type);
            if (found == null) {
                throw new NoSuchElementException(type.getName());
            }
            return type.cast(found);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            instances.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {}

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            Object found = instances.get(type);
            return found == null ? Optional.empty() : Optional.of(type.cast(found));
        }

        @Override
        public Lifetime open(String scope) {
            TestLifetime child = new TestLifetime();
            children.add(child);
            return child;
        }

        @Override
        public void close() {
            children.forEach(TestLifetime::close);
        }
    }
}
