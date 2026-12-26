package io.github.pickleflow.runner.junit5;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.FeatureLocation;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.ObserverDefinition;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.platform.api.Value;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.runtime.Launcher;
import io.github.pickleflow.runner.ConfigurationProvider;
import io.github.pickleflow.runner.ObjectContainerProvider;
import io.github.pickleflow.runner.PickleFlowRuntime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.platform.engine.ConfigurationParameters;
import org.junit.platform.engine.DiscoveryFilter;
import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.EngineDiscoveryListener;
import org.junit.platform.engine.EngineDiscoveryRequest;
import org.junit.platform.engine.EngineExecutionListener;
import org.junit.platform.engine.ExecutionRequest;
import org.junit.platform.engine.Filter;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestTag;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.discovery.FilePosition;
import org.junit.platform.engine.discovery.PackageNameFilter;
import org.junit.platform.engine.reporting.ReportEntry;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.EngineDescriptor;
import org.junit.platform.engine.support.descriptor.FileSource;
import org.junit.platform.engine.support.descriptor.UriSource;
import org.junit.platform.testkit.engine.EngineTestKit;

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
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.THROWABLE;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectPackage;

class PickleFlowTestEngineTest {

    @Test
    void emptyClasspathProducesCleanSuccessfulEngineRun() {
        EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                .selectors(selectPackage("io.github.pickleflow.runner.junit5"))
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
        Policy retrying = new Policy("retry once", Map.of(Policy.RERUNS, new Value.Flag(true)), retryOnce);
        Leaf retried = new Leaf(
                new Descriptor("f.feature:8", Descriptor.Kind.SCENARIO, "Retried scenario", "scenario", null,
                        Location.UNKNOWN, List.of()),
                List.of(retrying), List.of(), List.of(),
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

        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();
        Launcher launcher = Launcher.builder(new DefaultEngine(), new TestContainer())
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
                0, OnChildFailure.CONTINUE, List.of(new Policy("skip all", Map.of(), skipAll)), List.of(), List.of(),
                List.of(childInSkippedContainer));

        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();
        Launcher launcher = Launcher.builder(new DefaultEngine(), new TestContainer())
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
        Leaf passing = scenario("f.feature:4", "Passing", List.of(), l -> {});
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "F", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(passing));

        PickleFlowTestEngine.DelegatingListener delegatingAround = new PickleFlowTestEngine.DelegatingListener();
        Launcher failingAroundLauncher = Launcher.builder(new DefaultEngine(), new TestContainer())
                .around(new Around("boom", Around.Kind.AROUND, execution -> {
                    throw new IllegalStateException("run-around-boom");
                }))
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
        Launcher failingCloseLauncher = Launcher.builder(new DefaultEngine(), failingCloseContainer)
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

        Leaf failingLeaf = new Leaf(
                new Descriptor("s-fail", Descriptor.Kind.SCENARIO, "Failing", "scenario",
                        URI.create("classpath:features/fail.feature"), new Location(2, 3), List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> {
                    throw new AssertionError("child-boom");
                });
        Container failingFeature = new Container(
                new Descriptor("f-fail", Descriptor.Kind.FEATURE, "Fail", "feature",
                        URI.create("classpath:features/fail.feature"), new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(failingLeaf));
        Launcher bothFailingLauncher = Launcher.builder(new DefaultEngine(), failingCloseContainer)
                .features(List.of(failingFeature))
                .listener(delegatingClose)
                .build();
        TestDescriptor bothRoot = PickleFlowTestEngine.discover(
                UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID), bothFailingLauncher, delegatingClose);
        RecordingListener bothRecorded = new RecordingListener();
        engine.execute(new ExecutionRequest(bothRoot, bothRecorded, new EmptyConfig()));
        assertThat(bothRecorded.results.get("PickleFlow").getStatus()).isEqualTo(TestExecutionResult.Status.FAILED);
    }

    @Test
    void selectsEnclosingScenarioWhenFilePositionTargetsStepLine(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(ConfigurationProvider.class.getName()),
                StaticConfigProvider.class.getName() + "\n");
        Files.writeString(services.resolve(ObjectContainerProvider.class.getName()),
                StaticContainerProvider.class.getName() + "\n");
        Files.writeString(services.resolve(ExecutableSpecification.class.getName()),
                TestSpec.class.getName() + "\n");

        URI cpUri = URI.create("classpath:features/step-target.feature");
        Scenario scenario = new Scenario("Step target", "", List.of(),
                List.of(new StepNode(StepKeyword.GIVEN, "Given", "a step", null, null, 6, 3)),
                List.of(), cpUri, 4, 1, null);
        Feature feature = new Feature("en", false, "Steps", "", List.of(), null,
                List.of(scenario), List.of(), List.of(), cpUri, 1, 1);
        TestSpec.setLocations(List.of(new FeatureLocation.Read("features/step-target.feature", cpUri, List.of(feature))));

        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, PickleFlowTestEngineTest.class.getClassLoader())) {
            Thread.currentThread().setContextClassLoader(loader);
            PickleFlowTestEngine engine = new PickleFlowTestEngine();
            UniqueId engineId = UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID);

            TestDescriptor stepLineRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectClasspathResource(
                            "features/step-target.feature", FilePosition.from(6, 1))),
                    engineId);
            assertThat(stepLineRoot.getDescendants())
                    .filteredOn(TestDescriptor::isTest)
                    .hasSize(1)
                    .allMatch(d -> "Step target".equals(d.getDisplayName()));

            Path stepFile = tempDir.resolve("file-step.feature");
            Files.writeString(stepFile, "Feature: FileSteps\n");
            URI fileUri = stepFile.toUri();
            Scenario fileScenario = new Scenario("File step target", "", List.of(),
                    List.of(new StepNode(StepKeyword.WHEN, "When", "triggered", null, null, 7, 5)),
                    List.of(), fileUri, 4, 1, null);
            Feature fileFeature = new Feature("en", false, "FileSteps", "", List.of(), null,
                    List.of(fileScenario), List.of(), List.of(), fileUri, 1, 1);
            TestSpec.setLocations(List.of(new FeatureLocation.Read("features/file-step.feature", fileUri,
                    List.of(fileFeature))));

            TestDescriptor fileStepRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectFile(stepFile.toFile(), FilePosition.from(7, 1))),
                    engineId);
            assertThat(fileStepRoot.getDescendants())
                    .filteredOn(TestDescriptor::isTest)
                    .hasSize(1)
                    .allMatch(d -> "File step target".equals(d.getDisplayName()));

            TestDescriptor fileNoMatchRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectFile(stepFile.toFile(), FilePosition.from(42, 1))),
                    engineId);
            assertThat(fileNoMatchRoot.getDescendants()).isEmpty();
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            TestSpec.setLocations(List.of());
        }
    }

    @Test
    void discoversAndExecutesExplicitSpecViaJUnitSelectorsSourcesAndQueryParameters(@TempDir Path tempDir)
            throws Exception {
        Path featureFile = tempDir.resolve("checkout.feature");
        Files.writeString(featureFile, "Feature: Checkout\n");
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(ConfigurationProvider.class.getName()),
                StaticConfigProvider.class.getName() + "\n");
        Files.writeString(services.resolve(ObjectContainerProvider.class.getName()),
                StaticContainerProvider.class.getName() + "\n");
        Files.writeString(services.resolve(ExecutableSpecification.class.getName()),
                TestSpec.class.getName() + "\n");

        URI fileUri = featureFile.toUri();
        URI cpUri = URI.create("classpath:features/billing.feature");
        Examples examples = new Examples("Rows", "", List.of(), List.of("item"),
                List.of(List.of("widget")), List.of(new Location(7, 3)), fileUri, 5, 0);
        Scenario outline = new Scenario("", "", List.of(new Tag("smoke", Map.of(), 4, 3)),
                List.of(), List.of(examples), fileUri, 5, 1, null);
        Feature checkoutFeature = new Feature("en", false, "Checkout", "",
                List.of(new Tag("smoke", Map.of(), 1, 1), new Tag("bad,tag", Map.of(), 1, 1)),
                null, List.of(outline), List.of(), List.of(), fileUri, 1, 1);

        Scenario billingScenario = new Scenario("Slow billing", "",
                List.of(new Tag("slow", Map.of(), 3, 1)), List.of(), List.of(), cpUri, 4, 1, null);
        Feature billingFeature = new Feature("en", false, "Billing", "", List.of(),
                null, List.of(billingScenario), List.of(), List.of(), cpUri, 1, 1);

        TestSpec.setLocations(List.of(
                new FeatureLocation.Read("features/checkout.feature", fileUri, List.of(checkoutFeature)),
                new FeatureLocation.Read("features/billing.feature", cpUri, List.of(billingFeature))));

        StaticContainerProvider.RAN.clear();
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, PickleFlowTestEngineTest.class.getClassLoader())) {
            Thread.currentThread().setContextClassLoader(loader);

            EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                    .selectors(selectClass(TestSpec.class))
                    .configurationParameter(PickleFlowRuntime.QUERY_KEY, "@smoke")
                    .execute()
                    .testEvents()
                    .assertStatistics(stats -> stats.started(1).succeeded(1).failed(0));

            EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                    .selectors(selectClass(TestSpec.class))
                    .filters((Filter<?>) ClassNameFilter.excludeClassNamePatterns(".*TestSpec"))
                    .execute()
                    .testEvents()
                    .assertStatistics(stats -> stats.started(0));
            EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                    .selectors(selectClass(TestSpec.class))
                    .filters((Filter<?>) ClassNameFilter.includeClassNamePatterns(".*TestSpec"))
                    .configurationParameter(PickleFlowRuntime.QUERY_KEY, "@smoke")
                    .execute()
                    .testEvents()
                    .assertStatistics(stats -> stats.started(1).succeeded(1).failed(0));
            EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                    .selectors(selectClass(TestSpec.class))
                    .filters((Filter<?>) PackageNameFilter.excludePackageNames("features"))
                    .execute()
                    .testEvents()
                    .assertStatistics(stats -> stats.started(0));
            EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                    .selectors(selectClass(TestSpec.class))
                    .filters((Filter<?>) PackageNameFilter.includePackageNames("features"))
                    .configurationParameter(PickleFlowRuntime.QUERY_KEY, "@smoke")
                    .execute()
                    .testEvents()
                    .assertStatistics(stats -> stats.started(1).succeeded(1).failed(0));

            PickleFlowTestEngine engine = new PickleFlowTestEngine();
            UniqueId engineId = UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID);

            TestDescriptor classRoot = engine.discover(
                    discoveryRequest(selectClass(TestSpec.class)), engineId);
            assertThat(classRoot.getChildren())
                    .singleElement()
                    .satisfies(specChild -> {
                        assertThat(specChild.getType()).isEqualTo(TestDescriptor.Type.CONTAINER);
                        assertThat(specChild.getDisplayName()).isEqualTo("TestSpec");
                        assertThat(specChild.getSource()).contains(ClassSource.from(TestSpec.class));
                    });
            RecordingListener explicitSpecRecorded = new RecordingListener();
            engine.execute(new ExecutionRequest(classRoot, explicitSpecRecorded, new EmptyConfig()));
            assertThat(explicitSpecRecorded.started.get("TestSpec")).isEqualTo(1);
            assertThat(explicitSpecRecorded.results.get("TestSpec").getStatus())
                    .isEqualTo(TestExecutionResult.Status.SUCCESSFUL);

            TestDescriptor fileRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectFile(featureFile.toFile())),
                    engineId);
            assertThat(fileRoot.getDescendants())
                    .anyMatch(d -> "Checkout".equals(d.getDisplayName()))
                    .noneMatch(d -> "Slow billing".equals(d.getDisplayName()));

            TestDescriptor rowDescriptor = fileRoot.getDescendants().stream()
                    .filter(d -> d.getType() == TestDescriptor.Type.TEST)
                    .findFirst()
                    .orElseThrow();
            assertThat(rowDescriptor.getSource()).containsInstanceOf(FileSource.class);
            assertThat(rowDescriptor.getTags()).extracting(TestTag::getName)
                    .containsExactly("smoke");
            assertThat(fileRoot.getDescendants())
                    .anyMatch(d -> d.getUniqueId().toString().contains("[outline:"));

            TestDescriptor uriRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectUri(cpUri)),
                    engineId);
            assertThat(uriRoot.getDescendants())
                    .anyMatch(d -> "Slow billing".equals(d.getDisplayName())
                            && d.getSource().orElse(null) instanceof UriSource);

            TestDescriptor cpResRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectClasspathResource("features/billing.feature")),
                    engineId);
            assertThat(cpResRoot.getDescendants())
                    .anyMatch(d -> "Slow billing".equals(d.getDisplayName()));

            TestDescriptor fileLineRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectFile(featureFile.toFile(), FilePosition.from(7, 1))),
                    engineId);
            assertThat(fileLineRoot.getDescendants())
                    .filteredOn(TestDescriptor::isTest)
                    .hasSize(1);
            TestDescriptor noLineMatchRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectFile(featureFile.toFile(), FilePosition.from(99, 1))),
                    engineId);
            assertThat(noLineMatchRoot.getDescendants()).isEmpty();

            TestDescriptor cpResLineRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectClasspathResource(
                            "features/billing.feature", FilePosition.from(4, 1))),
                    engineId);
            assertThat(cpResLineRoot.getDescendants())
                    .filteredOn(TestDescriptor::isTest)
                    .hasSize(1)
                    .allMatch(d -> "Slow billing".equals(d.getDisplayName()));
            TestDescriptor cpResNoLineMatchRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectClasspathResource(
                            "features/billing.feature", FilePosition.from(99, 1))),
                    engineId);
            assertThat(cpResNoLineMatchRoot.getDescendants()).isEmpty();

            TestDescriptor uidRoot = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectUniqueId(rowDescriptor.getUniqueId())),
                    engineId);
            assertThat(uidRoot.getDescendants())
                    .filteredOn(TestDescriptor::isTest)
                    .hasSize(1);

            TestDescriptor packageRoot = engine.discover(
                    discoveryRequest(selectPackage("features")), engineId);
            assertThat(packageRoot.getDescendants())
                    .anyMatch(d -> "Checkout".equals(d.getDisplayName()))
                    .anyMatch(d -> "Slow billing".equals(d.getDisplayName()));
            assertThat(engine.discover(discoveryRequest(selectPackage("not.a.real.package")), engineId)
                    .getDescendants()).isEmpty();
            assertThat(engine.discover(discoveryRequest(DiscoverySelectors.selectModule("not.a.real.module")),
                    engineId).getDescendants()).isEmpty();

            // ServiceLoader discovery with DirectorySelector & query parameter
            EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                    .selectors(DiscoverySelectors.selectDirectory(tempDir.toFile()))
                    .configurationParameter(PickleFlowRuntime.QUERY_KEY, "@smoke")
                    .execute()
                    .testEvents()
                    .assertStatistics(stats -> stats.started(1).succeeded(1).failed(0));
            Files.createDirectories(tempDir.resolve("empty"));
            EngineTestKit.engine(PickleFlowTestEngine.ENGINE_ID)
                    .selectors(DiscoverySelectors.selectDirectory(tempDir.resolve("empty").toFile()))
                    .execute()
                    .testEvents()
                    .assertStatistics(stats -> stats.started(0));

            // Class and file selectors are a union: the class selector keeps all TestSpec features while the file
            // selector adds a feature of another specification.
            Path elsewhereFile = tempDir.resolve("elsewhere.feature");
            Files.writeString(elsewhereFile, "Feature: Elsewhere\n");
            Scenario elsewhereScenario = new Scenario("Elsewhere scenario", "",
                    List.of(), List.of(), List.of(), elsewhereFile.toUri(), 3, 1, null);
            Feature elsewhereFeature = new Feature("en", false, "Elsewhere", "", List.of(), null,
                    List.of(elsewhereScenario), List.of(), List.of(), elsewhereFile.toUri(), 1, 1);
            OtherSpec.setLocations(List.of(new FeatureLocation.Read(
                    "features/elsewhere.feature", elsewhereFile.toUri(), List.of(elsewhereFeature))));
            Files.writeString(services.resolve(ExecutableSpecification.class.getName()),
                    TestSpec.class.getName() + "\n" + OtherSpec.class.getName() + "\n");
            TestDescriptor mixedRoot = engine.discover(discoveryRequest(
                    selectClass(TestSpec.class), DiscoverySelectors.selectFile(elsewhereFile.toFile())), engineId);
            assertThat(mixedRoot.getDescendants())
                    .anyMatch(d -> "Slow billing".equals(d.getDisplayName()))
                    .anyMatch(d -> "Elsewhere scenario".equals(d.getDisplayName()));
            RecordingListener mixedRecorded = new RecordingListener();
            engine.execute(new ExecutionRequest(mixedRoot, mixedRecorded, new EmptyConfig()));
            assertThat(mixedRecorded.results.get("Elsewhere scenario").getStatus())
                    .isEqualTo(TestExecutionResult.Status.SUCCESSFUL);
            assertThat(mixedRecorded.results.get("Slow billing").getStatus())
                    .isEqualTo(TestExecutionResult.Status.SUCCESSFUL);

            TestDescriptor multiRoot = engine.discover(discoveryRequest(
                    selectClass(TestSpec.class), selectClass(OtherSpec.class)), engineId);
            assertThat(multiRoot.getChildren())
                    .extracting(TestDescriptor::getDisplayName)
                    .containsExactly("TestSpec", "OtherSpec");
            TestDescriptor otherContainer = multiRoot.getChildren().stream()
                    .filter(d -> "OtherSpec".equals(d.getDisplayName()))
                    .findFirst()
                    .orElseThrow();
            assertThat(otherContainer.getDescendants())
                    .anyMatch(d -> "Elsewhere scenario".equals(d.getDisplayName()))
                    .noneMatch(d -> "Slow billing".equals(d.getDisplayName()));

            TestDescriptor selectedSpec = engine.discover(
                    discoveryRequest(DiscoverySelectors.selectUniqueId(otherContainer.getUniqueId())), engineId);
            assertThat(selectedSpec.getChildren())
                    .singleElement()
                    .satisfies(child -> {
                        assertThat(child.getDisplayName()).isEqualTo("OtherSpec");
                        assertThat(child.getDescendants())
                                .anyMatch(d -> "Elsewhere scenario".equals(d.getDisplayName()));
                    });
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            TestSpec.setLocations(List.of());
            OtherSpec.setLocations(List.of());
        }
    }

    private static EngineDiscoveryRequest discoveryRequest(DiscoverySelector... selectors) {
        List<DiscoverySelector> selectorList = List.of(selectors);
        return new EngineDiscoveryRequest() {
            @Override
            public <T extends DiscoverySelector> List<T> getSelectorsByType(Class<T> selectorType) {
                return selectorList.stream()
                        .filter(selectorType::isInstance)
                        .map(selectorType::cast)
                        .toList();
            }

            @Override
            public <T extends DiscoveryFilter<?>> List<T> getFiltersByType(Class<T> filterType) {
                return List.of();
            }

            @Override
            public ConfigurationParameters getConfigurationParameters() {
                return new EmptyConfig();
            }

            @Override
            public EngineDiscoveryListener getDiscoveryListener() {
                return EngineDiscoveryListener.NOOP;
            }
        };
    }

    @Test
    void handlesNonPickleFlowAndEmptyEngineDescriptorsAndBrokenFeatureLeaf() {
        PickleFlowTestEngine engine = new PickleFlowTestEngine();
        UniqueId rootId = UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID);

        EngineDescriptor nonPickleFlowRoot = new EngineDescriptor(rootId, "Plain");
        RecordingListener plainRecorded = new RecordingListener();
        engine.execute(new ExecutionRequest(nonPickleFlowRoot, plainRecorded, new EmptyConfig()));
        assertThat(plainRecorded.results.get("Plain").getStatus()).isEqualTo(TestExecutionResult.Status.SUCCESSFUL);

        // Empty prebuilt launcher produces plain EngineDescriptor
        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();
        Launcher emptyLauncher = Launcher.builder(new DefaultEngine(), new TestContainer())
                .build();
        TestDescriptor emptyRoot = PickleFlowTestEngine.discover(rootId, emptyLauncher, delegating);
        assertThat(emptyRoot.getChildren()).isEmpty();

        // Broken feature leaf fails both the leaf test and does not duplicate failure on engine descriptor
        Leaf brokenFeature = new Leaf(
                new Descriptor("broken.feature:1", Descriptor.Kind.FEATURE, "Broken feature", "feature",
                        null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(),
                lifetime -> {
                    throw new IllegalStateException("parse failed");
                });
        Launcher brokenLauncher = Launcher.builder(new DefaultEngine(), new TestContainer())
                .features(List.of(brokenFeature))
                .listener(delegating)
                .build();
        TestDescriptor brokenRoot = PickleFlowTestEngine.discover(rootId, brokenLauncher, delegating);
        RecordingListener brokenRecorded = new RecordingListener();
        engine.execute(new ExecutionRequest(brokenRoot, brokenRecorded, new EmptyConfig()));
        assertThat(brokenRecorded.results.get("Broken feature").getStatus())
                .isEqualTo(TestExecutionResult.Status.FAILED);
        assertThat(brokenRecorded.results.get("PickleFlow").getStatus())
                .isEqualTo(TestExecutionResult.Status.SUCCESSFUL);
    }

    @Test
    void aPrebuiltLauncherThatWillNotRunGivesBackWhatAssemblingItTook() {
        PickleFlowTestEngine engine = new PickleFlowTestEngine();
        UniqueId rootId = UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID);
        AtomicInteger runCloses = new AtomicInteger();
        ObjectContainer counting = new ObjectContainer() {
            @Override
            public void addClass(Class<?> glueClass) {}

            @Override
            public <T> void addInstance(Class<T> type, T instance) {}

            @Override
            public Lifetime open(String scope) {
                return new TestLifetime() {
                    @Override
                    public void close() {
                        super.close();
                        runCloses.incrementAndGet();
                    }
                };
            }
        };

        // nothing planned: discovery drops the launcher, so it releases it
        PickleFlowTestEngine.discover(rootId, Launcher.builder(new DefaultEngine(), counting).build(),
                new PickleFlowTestEngine.DelegatingListener());
        assertThat(runCloses).hasValue(1);

        // planned, then filtered out after discovery: execution has nothing to run, so it releases it
        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();
        Leaf feature = new Leaf(
                new Descriptor("checkout.feature:1", Descriptor.Kind.FEATURE, "Checkout", "feature",
                        null, Location.UNKNOWN, List.of()),
                List.of(), List.of(), List.of(), lifetime -> { });
        Launcher launcher = Launcher.builder(new DefaultEngine(), counting)
                .features(List.of(feature))
                .listener(delegating)
                .build();
        TestDescriptor root = PickleFlowTestEngine.discover(rootId, launcher, delegating);
        List.copyOf(root.getChildren()).forEach(TestDescriptor::removeFromHierarchy);
        RecordingListener recorded = new RecordingListener();
        engine.execute(new ExecutionRequest(root, recorded, new EmptyConfig()));

        assertThat(runCloses).hasValue(2);
        assertThat(recorded.results.values()).extracting(TestExecutionResult::getStatus)
                .containsOnly(TestExecutionResult.Status.SUCCESSFUL);
    }

    /** Explicit ExecutableSpecification used by selector discovery tests. */
    public static final class TestSpec implements ExecutableSpecification {
        private static volatile List<FeatureLocation> locations = List.of();

        static void setLocations(List<FeatureLocation> next) {
            locations = next;
        }

        @Override
        public List<FeatureLocation> features() {
            return locations;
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
    }

    /** A second ExecutableSpecification, for a mixed class/file selector union. */
    public static final class OtherSpec implements ExecutableSpecification {
        private static volatile List<FeatureLocation> locations = List.of();

        static void setLocations(List<FeatureLocation> next) {
            locations = next;
        }

        @Override
        public List<FeatureLocation> features() {
            return locations;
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
    }

    /** Test ConfigurationProvider registered in temporary URLClassLoader. */
    public static final class StaticConfigProvider implements ConfigurationProvider {
        @Override
        public int priority() {
            return 1000;
        }

        @Override
        public Configuration create(ClassLoader loader, Map<String, String> overrides) {
            return new Configuration() {
                @Override
                public <T> Optional<T> get(String key, Class<T> clazz) {
                    String raw = overrides.get(key);
                    if (raw == null) {
                        return Optional.empty();
                    }
                    if (clazz == Integer.class) {
                        return Optional.of(clazz.cast(Integer.valueOf(raw)));
                    }
                    if (clazz == Boolean.class) {
                        return Optional.of(clazz.cast(Boolean.valueOf(raw)));
                    }
                    return clazz == String.class ? Optional.of(clazz.cast(raw)) : Optional.empty();
                }

                @Override
                public <T> List<T> getList(String key, Class<T> elementType) {
                    return List.of();
                }
            };
        }
    }

    /** Test ObjectContainerProvider registered in temporary URLClassLoader. */
    public static final class StaticContainerProvider implements ObjectContainerProvider {
        static final List<String> RAN = new CopyOnWriteArrayList<>();

        @Override
        public int priority() {
            return 1000;
        }

        @Override
        public ObjectContainer create(Configuration configuration, ClassLoader loader) {
            return new TestContainer();
        }
    }

    @Test
    void reportsATeardownFailureCausedByAnEarlierReportedFailure() {
        AtomicReference<@Nullable Throwable> firstAttempt = new AtomicReference<>();
        Middleware retryOnce = execution -> {
            try {
                execution.proceed();
            } catch (Throwable first) {
                execution.proceed();
            }
        };
        // The feature's retry runs the scenario again: its failed first run is reported, then its passing one
        Leaf retried = scenario("f.feature:4", "Retried scenario", List.of(), lifetime -> {
            if (firstAttempt.get() == null) {
                AssertionError failure = new AssertionError("transient");
                firstAttempt.set(failure);
                throw failure;
            }
        });
        Policy retrying = new Policy("retry once", Map.of(Policy.RERUNS, new Value.Flag(true)), retryOnce);
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "Checkout", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.STOP, List.of(retrying), List.of(), List.of(), List.of(retried));

        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();
        Launcher launcher = Launcher.builder(new DefaultEngine(), new TestContainer())
                .features(List.of(feature))
                .listener(delegating)
                .observer(lifetime -> new ClosingListener(() -> {
                    throw new IllegalStateException("teardown failed", firstAttempt.get());
                }))
                .build();
        TestDescriptor root = PickleFlowTestEngine.discover(
                UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID), launcher, delegating);

        RecordingListener recorded = new RecordingListener();
        new PickleFlowTestEngine().execute(new ExecutionRequest(root, recorded, new EmptyConfig()));

        assertThat(recorded.results.get("Retried scenario").getStatus())
                .isEqualTo(TestExecutionResult.Status.SUCCESSFUL);
        TestExecutionResult engineResult = recorded.results.get("PickleFlow");
        assertThat(engineResult.getStatus()).isEqualTo(TestExecutionResult.Status.FAILED);
        assertThat(engineResult.getThrowable()).get(THROWABLE)
                .isInstanceOf(IllegalStateException.class).hasMessage("teardown failed");
    }

    @Test
    void doesNotReportTheRunSummaryOfFailuresItsNodesReported() {
        Leaf failed = scenario("f.feature:4", "Failing scenario", List.of(), l -> {
            throw new AssertionError("boom");
        });
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "Checkout", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(failed));
        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();
        Launcher launcher = Launcher.builder(new DefaultEngine(), new TestContainer())
                .features(List.of(feature))
                .listener(delegating)
                .build();
        TestDescriptor root = PickleFlowTestEngine.discover(
                UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID), launcher, delegating);

        RecordingListener recorded = new RecordingListener();
        new PickleFlowTestEngine().execute(new ExecutionRequest(root, recorded, new EmptyConfig()));

        assertThat(recorded.results.get("Failing scenario").getStatus()).isEqualTo(TestExecutionResult.Status.FAILED);
        assertThat(recorded.results.get("PickleFlow").getStatus()).isEqualTo(TestExecutionResult.Status.SUCCESSFUL);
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
    void usesTheWrittenNamesAsDisplayNames() {
        Leaf passed = scenario("f.feature:4", "Pays by card", List.of(), l -> {});
        Container feature = new Container(
                new Descriptor("f.feature:1", Descriptor.Kind.FEATURE, "Checkout", "feature", null,
                        Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(passed));
        Launcher launcher = Launcher.builder(new DefaultEngine(), new TestContainer())
                .features(List.of(feature))
                .build();
        PickleFlowTestEngine.DelegatingListener delegating = new PickleFlowTestEngine.DelegatingListener();

        TestDescriptor root = PickleFlowTestEngine.discover(
                UniqueId.forEngine(PickleFlowTestEngine.ENGINE_ID), launcher, delegating);

        assertThat(root.getDescendants())
                .extracting(TestDescriptor::getDisplayName)
                .contains("Checkout", "Pays by card");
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
