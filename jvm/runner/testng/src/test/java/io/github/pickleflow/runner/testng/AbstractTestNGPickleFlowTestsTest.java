package io.github.pickleflow.runner.testng;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Value;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.runtime.Launcher;
import io.github.pickleflow.runner.PickleFlowRuntime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.testng.TestListenerAdapter;
import org.testng.TestNG;
import org.testng.xml.XmlClass;
import org.testng.xml.XmlSuite;
import org.testng.xml.XmlTest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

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
                    0, OnChildFailure.CONTINUE, List.of(), arounds(featureHook), List.of(),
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

    public static final class ContainerHookAndCloseFailureSuite extends AbstractTestNGPickleFlowTests {
        public ContainerHookAndCloseFailureSuite() {}

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            Leaf fail = scenario("h.feature:4", "Failing scenario", 4, List.of(), l -> {
                throw new AssertionError("scenario failure");
            });
            Middleware failingFeatureHook = execution -> {
                Throwable childError = null;
                try {
                    execution.proceed();
                } catch (Throwable t) {
                    childError = t;
                }
                IllegalStateException hookError = new IllegalStateException("feature hook failure");
                if (childError != null) {
                    hookError.addSuppressed(childError);
                }
                throw hookError;
            };
            Container feature = new Container(
                    new Descriptor("h.feature:1", Descriptor.Kind.FEATURE, "HookFail", "feature", null,
                            new Location(1, 1), List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), arounds(failingFeatureHook), List.of(), List.of(fail));

            return PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .configuration(mapConfig(overrides))
                    .objects(new TestObjectContainer())
                    .features(List.of(feature))
                    .listener(listener)
                    .build();
        }
    }

    @Test
    void surfacesContainerHookFailureEvenWhenScenarioAlsoFailed() {
        XmlSuite suite = new XmlSuite();
        suite.setName("HookFailureSuite");
        XmlTest xmlTest = new XmlTest(suite);
        xmlTest.setName("Hook");
        xmlTest.setXmlClasses(List.of(new XmlClass(ContainerHookAndCloseFailureSuite.class)));

        TestListenerAdapter adapter = new TestListenerAdapter();
        TestNG testNG = new TestNG(false);
        testNG.setXmlSuites(List.of(suite));
        testNG.addListener(adapter);
        testNG.run();

        assertThat(adapter.getFailedTests()).hasSize(1);
        assertThat(adapter.getFailedTests().get(0).getThrowable()).hasMessage("scenario failure");
        assertThat(adapter.getConfigurationFailures())
                .anySatisfy(result -> assertThat(result.getThrowable())
                        .hasRootCauseMessage("feature hook failure"));
    }

    public static final class TeardownAfterRetrySuite extends AbstractTestNGPickleFlowTests {
        public TeardownAfterRetrySuite() {}

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            AtomicReference<@Nullable Throwable> firstRun = new AtomicReference<>();
            // The feature's retry runs the scenario again: its failed first run is reported, then its passing one
            Leaf retried = scenario("r.feature:4", "Retried scenario", 4, List.of(), l -> {
                if (firstRun.get() == null) {
                    AssertionError failure = new AssertionError("transient");
                    firstRun.set(failure);
                    throw failure;
                }
            });
            Middleware retryOnce = execution -> {
                try {
                    execution.proceed();
                } catch (Throwable first) {
                    execution.proceed();
                }
            };
            Policy retrying = new Policy("retry once", Map.of(Policy.RERUNS, new Value.Flag(true)), retryOnce);
            Container feature = new Container(
                    new Descriptor("r.feature:1", Descriptor.Kind.FEATURE, "Retried", "feature", null,
                            new Location(1, 1), List.of()),
                    0, OnChildFailure.STOP, List.of(retrying), List.of(), List.of(), List.of(retried));

            return Launcher.builder(new DefaultEngine(), new TestObjectContainer())
                    .features(List.of(feature))
                    .listener(listener)
                    .observer(lifetime -> new ClosingListener(() -> {
                        throw new IllegalStateException("teardown failed", firstRun.get());
                    }))
                    .build();
        }
    }

    /** An observer whose closing runs {@code onClose}. */
    private record ClosingListener(Runnable onClose) implements EventListener, AutoCloseable {
        @Override
        public void on(Event event) {}

        @Override
        public void close() {
            onClose.run();
        }
    }

    @Test
    void surfacesATeardownFailureCausedByAReportedScenarioFailure() {
        TestListenerAdapter retried = runSuite(TeardownAfterRetrySuite.class);
        assertThat(retried.getFailedTests()).as("the scenario's failed first run").hasSize(1);
        assertThat(retried.getConfigurationFailures()).singleElement()
                .satisfies(result -> assertThat(result.getThrowable())
                        .isInstanceOf(IllegalStateException.class).hasMessage("teardown failed"));
    }

    private static TestListenerAdapter runSuite(Class<?> suiteClass) {
        XmlSuite suite = new XmlSuite();
        suite.setName(suiteClass.getSimpleName());
        XmlTest xmlTest = new XmlTest(suite);
        xmlTest.setName(suiteClass.getSimpleName());
        xmlTest.setXmlClasses(List.of(new XmlClass(suiteClass)));
        TestListenerAdapter adapter = new TestListenerAdapter();
        TestNG testNG = new TestNG(false);
        testNG.setXmlSuites(List.of(suite));
        testNG.addListener(adapter);
        testNG.run();
        return adapter;
    }

    public static final class EmptySuite extends AbstractTestNGPickleFlowTests {
        /** How often the run's lifetime closed, giving back what assembling the launcher took. */
        static final AtomicInteger RUN_CLOSES = new AtomicInteger();

        public EmptySuite() {}

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            ObjectContainer countingCloses = new TestObjectContainer() {
                @Override
                public Lifetime open(String scope) {
                    return new TestLifetime() {
                        @Override
                        public void close() {
                            super.close();
                            RUN_CLOSES.incrementAndGet();
                        }
                    };
                }
            };
            return PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .configuration(mapConfig(overrides))
                    .objects(countingCloses)
                    .listener(listener)
                    .build();
        }
    }

    public static final class CloseFailureSuite extends AbstractTestNGPickleFlowTests {
        public CloseFailureSuite() {}

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            Leaf fail = scenario("c.feature:4", "Scenario fails", 4, List.of(), l -> {
                throw new AssertionError("scenario boom");
            });
            Container feature = new Container(
                    new Descriptor("c.feature:1", Descriptor.Kind.FEATURE, "CloseFeat", "feature", null,
                            new Location(1, 1), List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(fail));
            ObjectContainer failingCloseContainer = new ObjectContainer() {
                @Override
                public void addClass(Class<?> glueClass) {}

                @Override
                public <T> void addInstance(Class<T> type, T instance) {}

                @Override
                public Lifetime open(String scope) {
                    return new TestLifetime() {
                        @Override
                        public void close() {
                            if ("run".equals(scope)) {
                                throw new IllegalStateException("run lifetime close boom");
                            }
                            super.close();
                        }
                    };
                }
            };
            return PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .configuration(mapConfig(overrides))
                    .objects(failingCloseContainer)
                    .features(List.of(feature))
                    .listener(listener)
                    .build();
        }
    }

    public static final class OverridesAndSelectionSuite extends AbstractTestNGPickleFlowTests {
        static volatile Map<String, String> observedOverrides = Map.of();

        public OverridesAndSelectionSuite() {}

        @Override
        protected Map<String, String> configurationOverrides() {
            return Map.of(PickleFlowRuntime.QUERY_KEY, "@fast");
        }

        @Override
        protected Predicate<Node> selection() {
            return node -> node.descriptor().name().equals("Included")
                    || node.descriptor().name().equals("BrokenFeat");
        }

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            observedOverrides = Map.copyOf(overrides);
            Leaf included = scenario("o.feature:4", "Included", 4,
                    List.of(new Tag("fast", Map.of(), 3, 1)), l -> {});
            Leaf excluded = scenario("o.feature:8", "Excluded", 8,
                    List.of(new Tag("fast", Map.of(), 7, 1)), l -> {});
            Leaf brokenFeature = new Leaf(
                    new Descriptor("broken.feature:1", Descriptor.Kind.FEATURE, "BrokenFeat", "feature", null,
                            new Location(1, 1), List.of(new Tag("fast", Map.of(), 1, 1))),
                    List.of(), List.of(), List.of(), l -> {
                        throw new AssertionError("broken feature");
                    });
            Container feature = new Container(
                    new Descriptor("o.feature:1", Descriptor.Kind.FEATURE, "Overrides", "feature", null,
                            new Location(1, 1), List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(included, excluded));
            return PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .configuration(mapConfig(overrides))
                    .objects(new TestObjectContainer())
                    .features(List.of(feature, brokenFeature))
                    .select(selection())
                    .listener(listener)
                    .build();
        }
    }

    @Test
    void handlesEmptySuiteSuppressedCloseFailureOverridesSelectionAndBrokenFeatures() {
        XmlSuite emptyXml = new XmlSuite();
        emptyXml.setName("Empty");
        XmlTest emptyTest = new XmlTest(emptyXml);
        emptyTest.setXmlClasses(List.of(new XmlClass(EmptySuite.class)));
        TestListenerAdapter emptyAdapter = new TestListenerAdapter();
        TestNG emptyNg = new TestNG(false);
        emptyNg.setXmlSuites(List.of(emptyXml));
        emptyNg.addListener(emptyAdapter);
        EmptySuite.RUN_CLOSES.set(0);
        emptyNg.run();
        assertThat(emptyAdapter.getPassedTests()).isEmpty();
        assertThat(emptyAdapter.getFailedTests()).isEmpty();
        assertThat(emptyAdapter.getConfigurationFailures()).isEmpty();
        // nothing ran, yet the launcher gave back what assembling it took, such as a booted application context
        assertThat(EmptySuite.RUN_CLOSES).hasValue(1);

        XmlSuite closeXml = new XmlSuite();
        closeXml.setName("CloseFail");
        XmlTest closeTest = new XmlTest(closeXml);
        closeTest.setXmlClasses(List.of(new XmlClass(CloseFailureSuite.class)));
        TestListenerAdapter closeAdapter = new TestListenerAdapter();
        TestNG closeNg = new TestNG(false);
        closeNg.setXmlSuites(List.of(closeXml));
        closeNg.addListener(closeAdapter);
        closeNg.run();
        assertThat(closeAdapter.getFailedTests()).hasSize(1);
        assertThat(closeAdapter.getFailedTests().get(0).getThrowable()).hasMessage("scenario boom");
        assertThat(closeAdapter.getConfigurationFailures())
                .anySatisfy(r -> assertThat(r.getThrowable().getSuppressed())
                        .anySatisfy(s -> assertThat(s).hasMessage("run lifetime close boom")));

        XmlSuite overrideXml = new XmlSuite();
        overrideXml.setName("Overrides");
        XmlTest overrideTest = new XmlTest(overrideXml);
        overrideTest.setParameters(Map.of(PickleFlowRuntime.QUERY_KEY, "@slow"));
        overrideTest.setXmlClasses(List.of(new XmlClass(OverridesAndSelectionSuite.class)));
        TestListenerAdapter overrideAdapter = new TestListenerAdapter();
        TestNG overrideNg = new TestNG(false);
        overrideNg.setXmlSuites(List.of(overrideXml));
        overrideNg.addListener(overrideAdapter);
        overrideNg.run();
        assertThat(OverridesAndSelectionSuite.observedOverrides)
                .containsEntry(PickleFlowRuntime.QUERY_KEY, "@fast");
        assertThat(overrideAdapter.getPassedTests()).hasSize(1);
        assertThat(overrideAdapter.getFailedTests()).hasSize(1);
        assertThat(overrideAdapter.getFailedTests().get(0).getThrowable()).hasMessage("broken feature");

        assertThat(new AbstractTestNGPickleFlowTests.PickleFlowScenario("id", "Checkout", "Buy", 12).toString())
                .isEqualTo("Checkout > Buy (line 12)");
        assertThat(new AbstractTestNGPickleFlowTests.PickleFlowScenario("id", "", "Buy", 0).toString())
                .isEqualTo("Buy");
    }

    public static final class RunErrorSuite extends AbstractTestNGPickleFlowTests {
        public RunErrorSuite() {}

        @Override
        protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
            Leaf pass = scenario("e.feature:4", "Never runs", 4, List.of(), l -> {});
            Container feature = new Container(
                    new Descriptor("e.feature:1", Descriptor.Kind.FEATURE, "ErrFeat", "feature", null,
                            new Location(1, 1), List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(pass));
            ObjectContainer throwingOpenContainer = new ObjectContainer() {
                @Override
                public void addClass(Class<?> glueClass) {}

                @Override
                public <T> void addInstance(Class<T> type, T instance) {}

                @Override
                public Lifetime open(String scope) {
                    throw new IllegalStateException("open failed");
                }
            };
            return PickleFlowRuntime.builder(loader)
                    .discover(false)
                    .configuration(mapConfig(overrides))
                    .objects(throwingOpenContainer)
                    .features(List.of(feature))
                    .listener(listener)
                    .build();
        }
    }

    @Test
    void surfacesCoordinatorRunErrorInTestsAndTeardown() {
        XmlSuite xml = new XmlSuite();
        xml.setName("RunError");
        XmlTest test = new XmlTest(xml);
        test.setXmlClasses(List.of(new XmlClass(RunErrorSuite.class)));
        TestListenerAdapter adapter = new TestListenerAdapter();
        TestNG ng = new TestNG(false);
        ng.setXmlSuites(List.of(xml));
        ng.addListener(adapter);
        ng.run();

        assertThat(adapter.getFailedTests()).hasSize(1);
        assertThat(adapter.getFailedTests().get(0).getThrowable()).hasMessage("open failed");
        assertThat(adapter.getConfigurationFailures())
                .anySatisfy(r -> assertThat(r.getThrowable()).hasMessage("open failed"));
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

    private static class TestObjectContainer implements ObjectContainer {
        @Override
        public void addClass(Class<?> glueClass) {}

        @Override
        public <T> void addInstance(Class<T> type, T instance) {}

        @Override
        public Lifetime open(String scope) {
            return new TestLifetime();
        }
    }

    private static class TestLifetime implements Lifetime {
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

    private static List<Around> arounds(Middleware... middleware) {
        return Arrays.stream(middleware).map(m -> new Around("around", Around.Kind.AROUND, m)).toList();
    }
}
