package io.pickleflow.runner.junit;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Action;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.runtime.DefaultEngine;
import io.pickleflow.runtime.Launcher;
import io.pickleflow.runtime.ResolverFactory;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.ConfigurationParameters;
import org.junit.platform.engine.EngineExecutionListener;
import org.junit.platform.engine.ExecutionRequest;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.reporting.ReportEntry;
import org.junit.platform.testkit.engine.EngineTestKit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectPackage;

class PickleFlowTestEngineTest {

    @Test
    void emptyClasspathProducesCleanSuccessfulEngineRun() {
        EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                .selectors(selectPackage("io.pickleflow.runner.junit"))
                .execute()
                .containerEvents()
                .assertStatistics(stats -> stats.started(1).succeeded(1).failed(0));
    }

    @Test
    void executesFeaturesRulesRetriesPendingAndFailuresWithSingleStartFinishPerScenario() {
        AtomicInteger retryCounter = new AtomicInteger();
        Middleware retryOnce = execution -> {
            try {
                execution.proceed();
            } catch (Throwable first) {
                if (retryCounter.incrementAndGet() == 1) {
                    execution.proceed();
                    return;
                }
                throw first;
            }
        };

        Leaf passed = scenario("f.feature:4", "Passing scenario", List.of(new Tag("smoke", Map.of(), 3, 1)),
                l -> {});
        Leaf retried = new Leaf(
                new Descriptor("f.feature:8", Descriptor.Kind.SCENARIO, "Retried scenario", "scenario", null,
                        Location.UNKNOWN, List.of()),
                List.of(retryOnce), List.of(), List.of(),
                lifetime -> {
                    if (retryCounter.get() == 0) {
                        throw new AssertionError("transient");
                    }
                });
        Leaf failed = scenario("f.feature:12", "Failing scenario", List.of(),
                l -> {
                    throw new AssertionError("boom");
                });
        Leaf pending = scenario("f.feature:16", "Pending scenario", List.of(),
                l -> {
                    throw new PendingException("wip");
                });

        Container rule = new Container(
                new Descriptor("f.feature:11", Descriptor.Kind.RULE, "Edge cases", "rule", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(failed, pending));
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "Checkout", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(passed, retried, rule));

        ResolverFactory resolvers = new ResolverFactory() {
            @Override
            public Resolver resolver(List<Node> path) {
                return new Resolver() {
                    @Override
                    public String text(String raw) {
                        return raw;
                    }

                    @Override
                    public Object value(String raw) {
                        return raw;
                    }
                };
            }
        };
        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();
        Launcher launcher = Launcher.builder(new DefaultEngine(resolvers), new TestContainer(), resolvers)
                .features(List.of(feature))
                .listener(delegating)
                .build();

        PickleFlowTestEngine engine = new PickleFlowTestEngine();
        UniqueId rootId = UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID);
        TestDescriptor root = PickleFlowTestEngine.discover(rootId, launcher, delegating);

        RecordingListener recorded = new RecordingListener();
        engine.execute(new ExecutionRequest(root, recorded, new EmptyConfig()));

        assertThat(recorded.started.get("Passing scenario")).isEqualTo(1);
        assertThat(recorded.started.get("Retried scenario")).isEqualTo(1);
        assertThat(recorded.started.get("Failing scenario")).isEqualTo(1);
        assertThat(recorded.started.get("Pending scenario")).isEqualTo(1);

        assertThat(recorded.results.get("Passing scenario").getStatus()).isEqualTo(TestExecutionResult.Status.SUCCESSFUL);
        assertThat(recorded.results.get("Retried scenario").getStatus()).isEqualTo(TestExecutionResult.Status.SUCCESSFUL);
        assertThat(recorded.results.get("Failing scenario").getStatus()).isEqualTo(TestExecutionResult.Status.FAILED);
        assertThat(recorded.results.get("Pending scenario").getStatus()).isEqualTo(TestExecutionResult.Status.ABORTED);
        assertThat(recorded.results.get("PickleFlow").getStatus()).isEqualTo(TestExecutionResult.Status.SUCCESSFUL);
    }

    @Test
    void ignoresNonSpecificationClassAndMethodSelectors() {
        EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                .selectors(selectClass(PickleFlowTestEngineTest.class))
                .execute()
                .testEvents()
                .assertStatistics(stats -> stats.started(0).succeeded(0).failed(0));

        EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                .selectors(DiscoverySelectors.selectMethod(
                        PickleFlowTestEngineTest.class, "ignoresNonSpecificationClassAndMethodSelectors"))
                .execute()
                .testEvents()
                .assertStatistics(stats -> stats.started(0).succeeded(0).failed(0));
    }

    @Test
    void respectsPostDiscoveryPruningAndSkipsUnstartedContainersCleanly() {
        Leaf kept = scenario("f.feature:4", "Kept scenario", List.of(), l -> {});
        Leaf pruned = scenario("f.feature:8", "Pruned scenario", List.of(), l -> {});
        Leaf childInSkippedContainer = scenario("f.feature:14", "Inside skipped feature", List.of(), l -> {});

        Container activeFeature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "Active feature", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(kept, pruned));
        Middleware skipAll = execution -> {
            // Do not proceed: simulates a policy skipping an unstarted container.
        };
        Container skippedFeature = new Container(
                new Descriptor("f2.feature:1", Descriptor.Kind.FEATURE, "Skipped feature", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(skipAll), List.of(), List.of(),
                List.of(childInSkippedContainer));

        ResolverFactory resolvers = noopResolvers();
        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();
        Launcher launcher = Launcher.builder(new DefaultEngine(resolvers), new TestContainer(), resolvers)
                .features(List.of(activeFeature, skippedFeature))
                .listener(delegating)
                .build();

        PickleFlowTestEngine engine = new PickleFlowTestEngine();
        TestDescriptor root = PickleFlowTestEngine.discover(
                UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID), launcher, delegating);

        root.getDescendants().stream()
                .filter(d -> "Pruned scenario".equals(d.getDisplayName()))
                .findFirst()
                .orElseThrow()
                .removeFromHierarchy();

        RecordingListener recorded = new RecordingListener();
        engine.execute(new ExecutionRequest(root, recorded, new EmptyConfig()));

        assertThat(recorded.started).containsKey("Kept scenario");
        assertThat(recorded.started).doesNotContainKey("Pruned scenario");
        assertThat(recorded.results).doesNotContainKey("Pruned scenario");
        assertThat(recorded.skipped).containsExactly("Skipped feature");
        assertThat(recorded.skipped).doesNotContain("Inside skipped feature");
    }

    @Test
    void reportsRunAroundAndLifetimeCloseFailuresOnEngineDescriptor() {
        ResolverFactory resolvers = noopResolvers();
        Leaf passing = scenario("f.feature:4", "Passing", List.of(), l -> {});
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "F", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(passing));

        PickleFlowTestEngine.DelegatingListener delegatingAround = new PickleFlowTestEngine.DelegatingListener();
        Launcher failingAroundLauncher = Launcher.builder(new DefaultEngine(resolvers), new TestContainer(), resolvers)
                .around(execution -> {
                    throw new IllegalStateException("run-around-boom");
                })
                .features(List.of(feature))
                .listener(delegatingAround)
                .build();

        PickleFlowTestEngine engine = new PickleFlowTestEngine();
        TestDescriptor aroundRoot = PickleFlowTestEngine.discover(
                UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID), failingAroundLauncher, delegatingAround);
        RecordingListener aroundRecorded = new RecordingListener();
        engine.execute(new ExecutionRequest(aroundRoot, aroundRecorded, new EmptyConfig()));

        assertThat(aroundRecorded.results.get("PickleFlow").getStatus()).isEqualTo(TestExecutionResult.Status.FAILED);
        assertThat(aroundRecorded.results.get("PickleFlow").getThrowable())
                .hasValueSatisfying(t -> assertThat(t).hasMessage("run-around-boom"));

        PickleFlowTestEngine.DelegatingListener delegatingClose = new PickleFlowTestEngine.DelegatingListener();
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
                        throw new IllegalStateException("close-boom");
                    }
                };
            }
        };
        Launcher failingCloseLauncher = Launcher.builder(new DefaultEngine(resolvers), failingCloseContainer, resolvers)
                .features(List.of(feature))
                .listener(delegatingClose)
                .build();

        TestDescriptor closeRoot = PickleFlowTestEngine.discover(
                UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID), failingCloseLauncher, delegatingClose);
        RecordingListener closeRecorded = new RecordingListener();
        engine.execute(new ExecutionRequest(closeRoot, closeRecorded, new EmptyConfig()));

        assertThat(closeRecorded.results.get("PickleFlow").getStatus()).isEqualTo(TestExecutionResult.Status.FAILED);
        assertThat(closeRecorded.results.get("PickleFlow").getThrowable())
                .hasValueSatisfying(t -> assertThat(t).hasMessage("close-boom"));
    }

    private static ResolverFactory noopResolvers() {
        return new ResolverFactory() {
            @Override
            public Resolver resolver(List<Node> path) {
                return new Resolver() {
                    @Override
                    public String text(String raw) {
                        return raw;
                    }

                    @Override
                    public Object value(String raw) {
                        return raw;
                    }
                };
            }
        };
    }

    private static Leaf scenario(String id, String name, List<Tag> tags, Action action) {
        return new Leaf(
                new Descriptor(id, Descriptor.Kind.SCENARIO, name, "scenario", null, Location.UNKNOWN, tags),
                List.of(), List.of(), List.of(), action);
    }

    private static final class RecordingListener implements EngineExecutionListener {
        private final Map<String, Integer> started = new LinkedHashMap<>();
        private final Map<String, TestExecutionResult> results = new LinkedHashMap<>();
        private final List<String> skipped = new ArrayList<>();

        @Override
        public synchronized void executionStarted(TestDescriptor testDescriptor) {
            started.merge(testDescriptor.getDisplayName(), 1, Integer::sum);
        }

        @Override
        public synchronized void executionFinished(TestDescriptor testDescriptor,
                                                   TestExecutionResult testExecutionResult) {
            results.put(testDescriptor.getDisplayName(), testExecutionResult);
        }

        @Override
        public synchronized void executionSkipped(TestDescriptor testDescriptor, String reason) {
            skipped.add(testDescriptor.getDisplayName());
        }

        @Override
        public void dynamicTestRegistered(TestDescriptor testDescriptor) {}

        @Override
        public void reportingEntryPublished(TestDescriptor testDescriptor, ReportEntry entry) {}
    }

    private static final class EmptyConfig implements ConfigurationParameters {
        @Override
        public Optional<String> get(String key) {
            return Optional.empty();
        }

        @Override
        public Optional<Boolean> getBoolean(String key) {
            return Optional.empty();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int size() {
            return 0;
        }

        @Override
        public Set<String> keySet() {
            return Set.of();
        }
    }

    private static final class TestContainer implements ObjectContainer {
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
        private final Map<Class<?>, Object> objects = new LinkedHashMap<>();
        private final List<TestLifetime> children = new ArrayList<>();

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
