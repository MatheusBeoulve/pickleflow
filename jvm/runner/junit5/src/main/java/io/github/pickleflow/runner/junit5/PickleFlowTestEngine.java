package io.github.pickleflow.runner.junit5;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.Launcher;
import io.github.pickleflow.platform.runtime.NodesFailedError;
import io.github.pickleflow.runner.PickleFlowRuntime;
import org.jspecify.annotations.Nullable;
import org.junit.platform.engine.ConfigurationParameters;
import org.junit.platform.engine.EngineDiscoveryRequest;
import org.junit.platform.engine.EngineExecutionListener;
import org.junit.platform.engine.ExecutionRequest;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestEngine;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.discovery.ModuleSelector;
import org.junit.platform.engine.discovery.PackageNameFilter;
import org.junit.platform.engine.support.descriptor.EngineDescriptor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static io.github.pickleflow.runner.junit5.DiscoverySelectors.buildSelectorPredicate;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.collectSpecificationClasses;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.executionSpecs;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.hasNodeSelector;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.isBroadSelectorRequest;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.matchesModule;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.matchesPackageNameFilters;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.mergePlans;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.passesClassFilters;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.serviceLoaderSpecifications;
import static io.github.pickleflow.runner.junit5.DiscoverySelectors.specificationSelectors;
import static io.github.pickleflow.runner.junit5.EngineDescriptors.toEngineDescriptor;
import static io.github.pickleflow.runner.junit5.EngineDescriptors.toJUnitResult;
import static io.github.pickleflow.runner.junit5.EngineDescriptors.toPrebuiltEngineDescriptor;

/**
 * JUnit Platform {@link TestEngine} discovering and executing PickleFlow {@link ExecutableSpecification}s.
 *
 * <p>Features, Rules, Outlines, and Examples map to JUnit {@link TestDescriptor.Type#CONTAINER} nodes, while
 * Scenarios (and broken feature leaves) map to {@link TestDescriptor.Type#TEST} nodes so retries inside a scenario
 * report a single start and finish lifecycle to JUnit Platform.</p>
 */
@ServiceProvider(TestEngine.class)
public final class PickleFlowTestEngine implements TestEngine {

    /** JUnit Platform engine id ({@value}). */
    public static final String ENGINE_ID = "pickleflow";

    /** The {@code :line@scenario#duplicate} suffix of a node id. */
    static final Pattern ID_SUFFIX = Pattern.compile(":\\d+(?:@\\d+)?(?:#\\d+)?$");

    /** Creates a new PickleFlow JUnit Platform test engine. */
    public PickleFlowTestEngine() {}

    @Override
    public String getId() {
        return ENGINE_ID;
    }

    @Override
    public TestDescriptor discover(EngineDiscoveryRequest request, UniqueId uniqueId) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(uniqueId, "uniqueId");

        ClassLoader loader = resolveClassLoader();
        List<ExecutableSpecification> selectedSpecs = collectSpecificationClasses(request);
        boolean selectAll = isBroadSelectorRequest(request, uniqueId);
        boolean nodeSelectors = hasNodeSelector(request, uniqueId);
        List<ModuleSelector> moduleSelectors = request.getSelectorsByType(ModuleSelector.class);
        Set<String> uniqueSpecSelectors = specificationSelectors(request, uniqueId);
        boolean discoverAll = selectAll || nodeSelectors || !moduleSelectors.isEmpty();

        if (!discoverAll && selectedSpecs.isEmpty()) {
            return new EngineDescriptor(uniqueId, "PickleFlow");
        }

        List<ExecutableSpecification> serviceSpecs = discoverAll
                ? serviceLoaderSpecifications(loader)
                : List.of();
        List<ClassNameFilter> classFilters = request.getFiltersByType(ClassNameFilter.class);
        List<PackageNameFilter> packageFilters = request.getFiltersByType(PackageNameFilter.class);
        Set<Class<?>> classSelectedTypes = new LinkedHashSet<>();
        for (ExecutableSpecification spec : selectedSpecs) {
            classSelectedTypes.add(spec.getClass());
        }

        Map<Class<?>, ExecutableSpecification> wholeSpecs = new LinkedHashMap<>();
        Map<Class<?>, ExecutableSpecification> nodeSpecs = new LinkedHashMap<>();
        for (ExecutableSpecification spec : selectedSpecs) {
            if (passesClassFilters(spec, classFilters)) {
                wholeSpecs.putIfAbsent(spec.getClass(), spec);
            }
        }
        for (ExecutableSpecification spec : serviceSpecs) {
            if (wholeSpecs.containsKey(spec.getClass()) || !passesClassFilters(spec, classFilters)) {
                continue;
            }
            if (selectAll || uniqueSpecSelectors.contains(spec.getClass().getName())
                    || matchesModule(spec, moduleSelectors)) {
                wholeSpecs.putIfAbsent(spec.getClass(), spec);
            } else if (nodeSelectors) {
                nodeSpecs.putIfAbsent(spec.getClass(), spec);
            }
        }

        Map<String, String> overrides = extractParameters(request.getConfigurationParameters());
        Predicate<Node> selectorPredicate = buildSelectorPredicate(request, uniqueId);
        Predicate<Node> packageNamePredicate = node -> matchesPackageNameFilters(node, packageFilters);
        List<DiscoverySelectors.SpecPlan> planGroups = new ArrayList<>();
        List<Container> plans = new ArrayList<>();
        for (ExecutableSpecification spec : wholeSpecs.values()) {
            Container plan = PickleFlowRuntime.discoverPlan(loader, overrides, packageNamePredicate, List.of(spec));
            boolean classLevel = classSelectedTypes.contains(spec.getClass())
                    || uniqueSpecSelectors.contains(spec.getClass().getName());
            planGroups.add(new DiscoverySelectors.SpecPlan(spec, plan, classLevel));
            plans.add(plan);
        }
        for (ExecutableSpecification spec : nodeSpecs.values()) {
            Container plan = PickleFlowRuntime.discoverPlan(loader, overrides,
                    packageNamePredicate.and(selectorPredicate), List.of(spec));
            planGroups.add(new DiscoverySelectors.SpecPlan(spec, plan, false));
            plans.add(plan);
        }
        if (plans.isEmpty()) {
            return new EngineDescriptor(uniqueId, "PickleFlow");
        }
        Container plan = mergePlans(plans);
        if (plan.children().isEmpty()) {
            return new EngineDescriptor(uniqueId, "PickleFlow");
        }
        List<ExecutableSpecification> explicitSpecs = selectedSpecs.isEmpty()
                ? null : executionSpecs(wholeSpecs, nodeSpecs);
        return toEngineDescriptor(uniqueId, plan, loader, overrides, explicitSpecs, planGroups);
    }

    static TestDescriptor discover(UniqueId uniqueId, Launcher launcher, DelegatingListener delegatingListener) {
        return toPrebuiltEngineDescriptor(uniqueId, launcher, delegatingListener);
    }

    @Override
    public void execute(ExecutionRequest request) {
        Objects.requireNonNull(request, "request");
        EngineExecutionListener listener = request.getEngineExecutionListener();
        TestDescriptor root = request.getRootTestDescriptor();
        if (!(root instanceof PickleFlowEngineDescriptor engineDescriptor)) {
            listener.executionStarted(root);
            listener.executionFinished(root, TestExecutionResult.successful());
            return;
        }

        Set<String> activeTestNodeIds = new LinkedHashSet<>();
        Map<String, TestDescriptor> activeByNodeId = new LinkedHashMap<>();
        IdentityHashMap<TestDescriptor, String> nodeIdByDescriptor = new IdentityHashMap<>();
        collectActiveDescriptors(engineDescriptor, activeTestNodeIds, activeByNodeId, nodeIdByDescriptor);
        if (activeTestNodeIds.isEmpty()) {
            listener.executionStarted(root);
            TestExecutionResult result = TestExecutionResult.successful();
            Launcher prebuilt = engineDescriptor.prebuiltLauncher();
            if (prebuilt != null) {
                // filtered down to nothing, the launcher handed over at discovery gives back what assembling it took
                try {
                    prebuilt.release();
                } catch (RuntimeException | Error e) {
                    result = TestExecutionResult.failed(e);
                }
            }
            listener.executionFinished(root, result);
            return;
        }

        Set<String> startedIds = ConcurrentHashMap.newKeySet();
        AtomicReference<@Nullable Throwable> runFailure = new AtomicReference<>();
        AtomicBoolean anyChildFailed = new AtomicBoolean();
        Set<Throwable> childFailures = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

        EventListener eventListener = event -> {
            String nodeId = event.node().descriptor().id();
            if (event instanceof Completed completed
                    && event.node().descriptor().kind() == Descriptor.Kind.RUN) {
                if (completed.result().status() == Status.FAILED) {
                    runFailure.set(completed.result().failure());
                }
                return;
            }
            TestDescriptor descriptor = activeByNodeId.get(nodeId);
            if (descriptor == null) {
                return;
            }
            if (event instanceof Started) {
                if (startedIds.add(nodeId)) {
                    listener.executionStarted(descriptor);
                }
            } else if (event instanceof Completed completed) {
                Result result = completed.result();
                if (result.status() == Status.SKIPPED && !startedIds.contains(nodeId)) {
                    TestDescriptor parent = descriptor.getParent().orElse(null);
                    String parentNodeId = parent != null ? nodeIdByDescriptor.get(parent) : null;
                    if (parentNodeId == null || startedIds.contains(parentNodeId)) {
                        listener.executionSkipped(descriptor, "Skipped");
                    }
                    return;
                }
                if (startedIds.add(nodeId)) {
                    listener.executionStarted(descriptor);
                }
                if (result.status() == Status.FAILED) {
                    anyChildFailed.set(true);
                    Throwable failure = result.failure();
                    if (failure != null) {
                        childFailures.add(failure);
                    }
                }
                listener.executionFinished(descriptor, toJUnitResult(result));
            }
        };

        Launcher launcher = resolveLauncher(engineDescriptor, activeTestNodeIds, eventListener);
        List<PickleFlowSpecificationDescriptor> specDescriptors = specificationDescriptors(engineDescriptor);
        listener.executionStarted(engineDescriptor);
        for (PickleFlowSpecificationDescriptor specDescriptor : specDescriptors) {
            listener.executionStarted(specDescriptor);
        }
        try {
            Result finalResult = launcher.run();
            Throwable engineFailure = resolveEngineFailure(
                    finalResult, runFailure.get(), anyChildFailed.get(), childFailures);
            TestExecutionResult specOrEngineResult = engineFailure == null
                    ? TestExecutionResult.successful()
                    : TestExecutionResult.failed(engineFailure);
            for (PickleFlowSpecificationDescriptor specDescriptor : specDescriptors) {
                listener.executionFinished(specDescriptor, specOrEngineResult);
            }
            listener.executionFinished(engineDescriptor, specDescriptors.isEmpty()
                    ? specOrEngineResult : TestExecutionResult.successful());
        } catch (RuntimeException | Error e) {
            for (PickleFlowSpecificationDescriptor specDescriptor : specDescriptors) {
                listener.executionFinished(specDescriptor, TestExecutionResult.failed(e));
            }
            listener.executionFinished(engineDescriptor, specDescriptors.isEmpty()
                    ? TestExecutionResult.failed(e) : TestExecutionResult.successful());
        } finally {
            DelegatingListener delegating = engineDescriptor.delegatingListener();
            if (delegating != null) {
                delegating.setDelegate(null);
            }
        }
    }

    static Launcher resolveLauncher(PickleFlowEngineDescriptor engineDescriptor,
                                            Set<String> activeTestNodeIds,
                                            EventListener eventListener) {
        Launcher prebuilt = engineDescriptor.prebuiltLauncher();
        if (prebuilt != null) {
            DelegatingListener delegating = engineDescriptor.delegatingListener();
            if (delegating != null) {
                delegating.setDelegate(eventListener);
            }
            return prebuilt;
        }
        ClassLoader loader = Objects.requireNonNull(engineDescriptor.loader(), "loader");
        Map<String, String> overrides = Objects.requireNonNull(engineDescriptor.overrides(), "overrides");
        PickleFlowRuntime.Builder builder = PickleFlowRuntime.builder(loader)
                .overrides(overrides)
                .applyQuery(false)
                .select(node -> activeTestNodeIds.contains(node.descriptor().id()))
                .listener(eventListener);
        List<ExecutableSpecification> selectedSpecs = engineDescriptor.selectedSpecs();
        if (selectedSpecs != null) {
            builder.discover(false).specifications(selectedSpecs);
        }
        return builder.build();
    }

    private static @Nullable Throwable resolveEngineFailure(Result finalResult,
                                                            @Nullable Throwable runFailure,
                                                            boolean anyChildFailed,
                                                            Set<Throwable> childFailures) {
        if (runFailure != null) {
            return runFailure;
        }
        if (finalResult.status() != Status.FAILED) {
            return null;
        }
        Throwable failure = finalResult.failure();
        if (!anyChildFailed || failure == null) {
            return failure != null ? failure : new AssertionError("PickleFlow run failed");
        }
        // Only the run's summary of its nodes' failures, when they are all reported on their nodes, goes unreported
        if (failure instanceof NodesFailedError && failure.getSuppressed().length == 0
                && childFailures.contains(failure.getCause())) {
            return null;
        }
        return failure;
    }

    private static void collectActiveDescriptors(TestDescriptor descriptor,
                                                 Set<String> activeTestNodeIds,
                                                 Map<String, TestDescriptor> activeByNodeId,
                                                 IdentityHashMap<TestDescriptor, String> nodeIdByDescriptor) {
        for (TestDescriptor child : descriptor.getChildren()) {
            if (child instanceof PickleFlowNodeDescriptor nodeDescriptor) {
                String nodeId = nodeDescriptor.nodeId();
                activeByNodeId.put(nodeId, nodeDescriptor);
                nodeIdByDescriptor.put(nodeDescriptor, nodeId);
                if (nodeDescriptor.getType() == TestDescriptor.Type.TEST) {
                    activeTestNodeIds.add(nodeId);
                }
            }
            collectActiveDescriptors(child, activeTestNodeIds, activeByNodeId, nodeIdByDescriptor);
        }
    }

    static List<PickleFlowSpecificationDescriptor> specificationDescriptors(TestDescriptor root) {
        List<PickleFlowSpecificationDescriptor> specs = new ArrayList<>();
        for (TestDescriptor child : root.getChildren()) {
            if (child instanceof PickleFlowSpecificationDescriptor specDescriptor) {
                specs.add(specDescriptor);
            }
        }
        return specs;
    }

    private static Map<String, String> extractParameters(ConfigurationParameters params) {
        Map<String, String> overrides = new LinkedHashMap<>();
        for (String key : params.keySet()) {
            params.get(key).ifPresent(value -> overrides.put(key, value));
        }
        return overrides;
    }

    private static ClassLoader resolveClassLoader() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        return context != null ? context : PickleFlowTestEngine.class.getClassLoader();
    }

    /** Listener delegating events to the active JUnit execution listener once {@link #execute} starts. */
    static final class DelegatingListener implements EventListener {

        private final AtomicReference<@Nullable EventListener> delegate = new AtomicReference<>();

        void setDelegate(@Nullable EventListener delegate) {
            this.delegate.set(delegate);
        }

        @Override
        public void on(Event event) {
            EventListener current = delegate.get();
            if (current != null) {
                current.on(event);
            }
        }
    }

}
