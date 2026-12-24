package io.github.pickleflow.runner.junit5;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.glue.rules.FeaturePaths;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.Launcher;
import io.github.pickleflow.platform.runtime.NodesFailedError;
import io.github.pickleflow.runner.PickleFlowRuntime;
import org.jspecify.annotations.Nullable;
import org.junit.platform.engine.ConfigurationParameters;
import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.EngineDiscoveryRequest;
import org.junit.platform.engine.EngineExecutionListener;
import org.junit.platform.engine.ExecutionRequest;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestEngine;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.TestTag;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.discovery.ClassSelector;
import org.junit.platform.engine.discovery.ClasspathResourceSelector;
import org.junit.platform.engine.discovery.ClasspathRootSelector;
import org.junit.platform.engine.discovery.DirectorySelector;
import org.junit.platform.engine.discovery.FileSelector;
import org.junit.platform.engine.discovery.ModuleSelector;
import org.junit.platform.engine.discovery.PackageNameFilter;
import org.junit.platform.engine.discovery.PackageSelector;
import org.junit.platform.engine.discovery.UniqueIdSelector;
import org.junit.platform.engine.discovery.UriSelector;
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.EngineDescriptor;
import org.junit.platform.engine.support.descriptor.FilePosition;
import org.junit.platform.engine.support.descriptor.FileSource;
import org.junit.platform.engine.support.descriptor.UriSource;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Pattern;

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
    private static final Pattern ID_SUFFIX = Pattern.compile(":\\d+(?:@\\d+)?(?:#\\d+)?$");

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
        List<SpecPlan> planGroups = new ArrayList<>();
        List<Container> plans = new ArrayList<>();
        for (ExecutableSpecification spec : wholeSpecs.values()) {
            Container plan = PickleFlowRuntime.discoverPlan(loader, overrides, packageNamePredicate, List.of(spec));
            boolean classLevel = classSelectedTypes.contains(spec.getClass())
                    || uniqueSpecSelectors.contains(spec.getClass().getName());
            planGroups.add(new SpecPlan(spec, plan, classLevel));
            plans.add(plan);
        }
        for (ExecutableSpecification spec : nodeSpecs.values()) {
            Container plan = PickleFlowRuntime.discoverPlan(loader, overrides,
                    packageNamePredicate.and(selectorPredicate), List.of(spec));
            planGroups.add(new SpecPlan(spec, plan, false));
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

    /** Names of specification classes a {@code specification} unique-id selector targets on its own. */
    private static Set<String> specificationSelectors(EngineDiscoveryRequest request, UniqueId engineId) {
        Set<String> names = new LinkedHashSet<>();
        for (UniqueIdSelector selector : request.getSelectorsByType(UniqueIdSelector.class)) {
            UniqueId uniqueId = selector.getUniqueId();
            if (!uniqueId.getEngineId().map(ENGINE_ID::equals).orElse(false) || uniqueId.equals(engineId)) {
                continue;
            }
            List<UniqueId.Segment> segments = uniqueId.getSegments();
            if (!segments.isEmpty() && "specification".equals(segments.get(segments.size() - 1).getType())) {
                names.add(segments.get(segments.size() - 1).getValue());
            }
        }
        return names;
    }

    /** The features of one specification that survived filtering, and whether its selected container is shown. */
    private record SpecPlan(ExecutableSpecification specification, Container plan, boolean classLevel) {}

    private static List<ExecutableSpecification> executionSpecs(
            Map<Class<?>, ExecutableSpecification> wholeSpecs,
            Map<Class<?>, ExecutableSpecification> nodeSpecs) {
        Map<Class<?>, ExecutableSpecification> all = new LinkedHashMap<>(wholeSpecs);
        all.putAll(nodeSpecs);
        return List.copyOf(all.values());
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

    private static Launcher resolveLauncher(PickleFlowEngineDescriptor engineDescriptor,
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

    private static List<PickleFlowSpecificationDescriptor> specificationDescriptors(TestDescriptor root) {
        List<PickleFlowSpecificationDescriptor> specs = new ArrayList<>();
        for (TestDescriptor child : root.getChildren()) {
            if (child instanceof PickleFlowSpecificationDescriptor specDescriptor) {
                specs.add(specDescriptor);
            }
        }
        return specs;
    }

    private static TestDescriptor toEngineDescriptor(UniqueId uniqueId, Container plan, ClassLoader loader,
                                                     Map<String, String> overrides,
                                                     @Nullable List<ExecutableSpecification> selectedSpecs,
                                                     List<SpecPlan> groups) {
        if (plan.children().isEmpty()) {
            return new EngineDescriptor(uniqueId, "PickleFlow");
        }
        PickleFlowEngineDescriptor engine = new PickleFlowEngineDescriptor(
                uniqueId, plan.descriptor().name(), loader, overrides, selectedSpecs, null, null);
        for (SpecPlan group : groups) {
            if (group.plan().children().isEmpty()) {
                continue;
            }
            TestDescriptor parent = engine;
            if (group.classLevel()) {
                Class<?> specClass = group.specification().getClass();
                PickleFlowSpecificationDescriptor specDescriptor = new PickleFlowSpecificationDescriptor(
                        uniqueId.append("specification", specClass.getName()), specClass);
                engine.addChild(specDescriptor);
                parent = specDescriptor;
            }
            for (Node child : group.plan().children()) {
                attachNode(parent, child);
            }
        }
        return engine;
    }

    private static TestDescriptor toPrebuiltEngineDescriptor(UniqueId uniqueId, Launcher launcher,
                                                             DelegatingListener delegatingListener) {
        Container plan = launcher.plan();
        if (plan.children().isEmpty()) {
            // nothing will run it, so it gives back what assembling it took, such as a booted application context
            launcher.release();
            return new EngineDescriptor(uniqueId, "PickleFlow");
        }
        PickleFlowEngineDescriptor engine = new PickleFlowEngineDescriptor(
                uniqueId, plan.descriptor().name(), null, null, null, launcher, delegatingListener);
        for (Node child : plan.children()) {
            attachNode(engine, child);
        }
        return engine;
    }

    private static void attachNode(TestDescriptor parent, Node node) {
        Descriptor descriptor = node.descriptor();
        String segmentType = segmentType(descriptor.kind());
        UniqueId childId = parent.getUniqueId().append(segmentType, descriptor.id());
        boolean isTest = descriptor.kind() == Descriptor.Kind.SCENARIO || node instanceof Leaf;
        String displayName = descriptor.name().isBlank() ? descriptor.id() : descriptor.name();

        PickleFlowNodeDescriptor nodeDescriptor = new PickleFlowNodeDescriptor(
                childId, displayName, isTest ? TestDescriptor.Type.TEST : TestDescriptor.Type.CONTAINER,
                toTestSource(descriptor), toTestTags(descriptor.tags()), descriptor.id());
        parent.addChild(nodeDescriptor);

        if (!isTest && node instanceof Container container) {
            for (Node child : container.children()) {
                attachNode(nodeDescriptor, child);
            }
        }
    }

    private static String segmentType(Descriptor.Kind kind) {
        return switch (kind) {
            case RUN -> "run";
            case FEATURE -> "feature";
            case RULE -> "rule";
            case OUTLINE -> "outline";
            case EXAMPLES -> "examples";
            case SCENARIO -> "scenario";
            case STEP -> "step";
        };
    }

    private static @Nullable TestSource toTestSource(Descriptor descriptor) {
        URI uri = descriptor.uri();
        if (uri == null) {
            return null;
        }
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            try {
                Path path = Path.of(uri);
                Location location = descriptor.location();
                if (location.line() > 0) {
                    return FileSource.from(path.toFile(),
                            FilePosition.from(location.line(), Math.max(1, location.column())));
                }
                return FileSource.from(path.toFile());
            } catch (RuntimeException ignored) {
                return UriSource.from(uri);
            }
        }
        return UriSource.from(uri);
    }

    private static Set<TestTag> toTestTags(List<Tag> tags) {
        Set<TestTag> result = new LinkedHashSet<>();
        for (Tag tag : tags) {
            String tagName = tag.nameWithoutPrefix();
            if (TestTag.isValid(tagName)) {
                result.add(TestTag.create(tagName));
            }
        }
        return Set.copyOf(result);
    }

    private static TestExecutionResult toJUnitResult(Result result) {
        return switch (result.status()) {
            case PASSED -> TestExecutionResult.successful();
            case FAILED -> TestExecutionResult.failed(result.failure());
            case PENDING, SKIPPED -> TestExecutionResult.aborted(result.failure());
        };
    }

    private static Map<String, String> extractParameters(ConfigurationParameters params) {
        Map<String, String> overrides = new LinkedHashMap<>();
        for (String key : params.keySet()) {
            params.get(key).ifPresent(value -> overrides.put(key, value));
        }
        return overrides;
    }

    private static boolean isBroadSelectorRequest(EngineDiscoveryRequest request, UniqueId engineId) {
        if (request.getSelectorsByType(DiscoverySelector.class).isEmpty()) {
            return true;
        }
        if (!request.getSelectorsByType(ClasspathRootSelector.class).isEmpty()) {
            return true;
        }
        return request.getSelectorsByType(UniqueIdSelector.class).stream()
                .anyMatch(selector -> selector.getUniqueId().equals(engineId));
    }

    private static boolean hasNodeSelector(EngineDiscoveryRequest request, UniqueId engineId) {
        if (!request.getSelectorsByType(FileSelector.class).isEmpty()
                || !request.getSelectorsByType(UriSelector.class).isEmpty()
                || !request.getSelectorsByType(ClasspathResourceSelector.class).isEmpty()
                || !request.getSelectorsByType(PackageSelector.class).isEmpty()
                || !request.getSelectorsByType(DirectorySelector.class).isEmpty()) {
            return true;
        }
        return request.getSelectorsByType(UniqueIdSelector.class).stream()
                .map(UniqueIdSelector::getUniqueId)
                .anyMatch(id -> !id.equals(engineId) && id.getEngineId().map(ENGINE_ID::equals).orElse(false));
    }

    private static List<ExecutableSpecification> serviceLoaderSpecifications(ClassLoader loader) {
        List<ExecutableSpecification> specs = new ArrayList<>();
        for (ExecutableSpecification spec : ServiceLoader.load(ExecutableSpecification.class, loader)) {
            specs.add(spec);
        }
        return specs;
    }

    private static boolean passesClassFilters(ExecutableSpecification spec, List<ClassNameFilter> filters) {
        String className = spec.getClass().getName();
        for (ClassNameFilter filter : filters) {
            if (!filter.apply(className).included()) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesModule(ExecutableSpecification spec, List<ModuleSelector> selectors) {
        if (selectors.isEmpty()) {
            return false;
        }
        Module module = spec.getClass().getModule();
        if (!module.isNamed()) {
            return false;
        }
        for (ModuleSelector selector : selectors) {
            if (module.getName().equals(selector.getModuleName())) {
                return true;
            }
        }
        return false;
    }

    private static List<ExecutableSpecification> collectSpecificationClasses(EngineDiscoveryRequest request) {
        List<ExecutableSpecification> specs = new ArrayList<>();
        for (ClassSelector selector : request.getSelectorsByType(ClassSelector.class)) {
            Class<?> candidate;
            try {
                candidate = selector.getJavaClass();
            } catch (RuntimeException ignored) {
                continue;
            }
            if (ExecutableSpecification.class.isAssignableFrom(candidate)
                    && !candidate.isInterface()
                    && !Modifier.isAbstract(candidate.getModifiers())) {
                try {
                    var ctor = candidate.getDeclaredConstructor();
                    ctor.setAccessible(true);
                    specs.add((ExecutableSpecification) ctor.newInstance());
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(
                            "Cannot instantiate ExecutableSpecification " + candidate.getName(), e);
                }
            }
        }
        return specs;
    }

    private static Predicate<Node> buildSelectorPredicate(EngineDiscoveryRequest request, UniqueId engineId) {
        List<FileSelector> fileSelectors = request.getSelectorsByType(FileSelector.class);
        List<UriSelector> uriSelectors = request.getSelectorsByType(UriSelector.class);
        List<ClasspathResourceSelector> resourceSelectors = request.getSelectorsByType(ClasspathResourceSelector.class);
        List<PackageSelector> packageSelectors = request.getSelectorsByType(PackageSelector.class);
        List<DirectorySelector> directorySelectors = request.getSelectorsByType(DirectorySelector.class);
        List<UniqueIdSelector> uniqueIdSelectors = request.getSelectorsByType(UniqueIdSelector.class).stream()
                .filter(selector -> !selector.getUniqueId().equals(engineId)
                        && selector.getUniqueId().getEngineId().map(ENGINE_ID::equals).orElse(false))
                .toList();

        if (fileSelectors.isEmpty() && uriSelectors.isEmpty()
                && resourceSelectors.isEmpty() && packageSelectors.isEmpty()
                && directorySelectors.isEmpty() && uniqueIdSelectors.isEmpty()) {
            return node -> true;
        }

        return node -> matchesFile(node, fileSelectors)
                || matchesUri(node, uriSelectors)
                || matchesResource(node, resourceSelectors)
                || matchesPackage(node, packageSelectors)
                || matchesDirectory(node, directorySelectors)
                || matchesUniqueId(node, uniqueIdSelectors);
    }

    private static boolean matchesFile(Node node, List<FileSelector> selectors) {
        URI uri = node.descriptor().uri();
        if (uri == null || !"file".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        Path nodePath = Path.of(uri).normalize().toAbsolutePath();
        for (FileSelector selector : selectors) {
            Path selectorPath = selector.getPath().normalize().toAbsolutePath();
            boolean fileMatches = nodePath.equals(selectorPath);
            if (!fileMatches && Files.exists(nodePath) && Files.exists(selectorPath)) {
                try {
                    fileMatches = Files.isSameFile(nodePath, selectorPath);
                } catch (IOException ignored) {
                    // Treat inaccessible paths as non-matching.
                }
            }
            if (fileMatches && matchesPosition(node, selector.getPosition().orElse(null))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesUri(Node node, List<UriSelector> selectors) {
        URI uri = node.descriptor().uri();
        if (uri == null) {
            return false;
        }
        for (UriSelector selector : selectors) {
            if (uri.equals(selector.getUri())) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesResource(Node node, List<ClasspathResourceSelector> selectors) {
        String nodeId = node.descriptor().id();
        URI uri = node.descriptor().uri();
        for (ClasspathResourceSelector selector : selectors) {
            String resource = selector.getClasspathResourceName();
            boolean resourceMatches = nodeId.equals(resource) || nodeId.startsWith(resource + ":")
                    || (uri != null && uri.toString().endsWith("/" + resource));
            if (resourceMatches && matchesPosition(node, selector.getPosition().orElse(null))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPosition(Node node,
                                           org.junit.platform.engine.discovery.@Nullable FilePosition position) {
        if (position == null) {
            return true;
        }
        int targetLine = position.getLine();
        Descriptor.Kind kind = node.descriptor().kind();
        if (kind != Descriptor.Kind.STEP && node.descriptor().location().line() == targetLine) {
            return true;
        }
        if (kind == Descriptor.Kind.SCENARIO && node instanceof Container container) {
            return containsStepAtLine(container, targetLine);
        }
        return false;
    }

    private static boolean containsStepAtLine(Container container, int line) {
        for (Node child : container.children()) {
            if (child.descriptor().kind() == Descriptor.Kind.STEP
                    && child.descriptor().location().line() == line) {
                return true;
            }
            if (child instanceof Container nested && containsStepAtLine(nested, line)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPackage(Node node, List<PackageSelector> selectors) {
        if (selectors.isEmpty()) {
            return false;
        }
        String featurePackage = FeaturePaths.packageOf(featurePath(node));
        for (PackageSelector selector : selectors) {
            String wanted = selector.getPackageName();
            if (wanted.isEmpty() || featurePackage.equals(wanted) || featurePackage.startsWith(wanted + ".")) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesDirectory(Node node, List<DirectorySelector> selectors) {
        URI uri = node.descriptor().uri();
        if (uri == null || !"file".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        Path nodePath = Path.of(uri).normalize().toAbsolutePath();
        for (DirectorySelector selector : selectors) {
            Path directory = selector.getPath().normalize().toAbsolutePath();
            if (nodePath.startsWith(directory) || isRealPathUnder(nodePath, directory)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRealPathUnder(Path file, Path directory) {
        try {
            return Files.exists(file) && Files.exists(directory)
                    && file.toRealPath().startsWith(directory.toRealPath());
        } catch (IOException ignored) {
            return false;
        }
    }

    private static boolean matchesPackageNameFilters(Node node, List<PackageNameFilter> filters) {
        if (filters.isEmpty()) {
            return true;
        }
        String featurePackage = FeaturePaths.packageOf(featurePath(node));
        for (PackageNameFilter filter : filters) {
            if (!filter.apply(featurePackage).included()) {
                return false;
            }
        }
        return true;
    }

    /** The feature file path a node id begins with, without its line, scenario and duplicate suffix. */
    private static String featurePath(Node node) {
        return ID_SUFFIX.matcher(node.descriptor().id()).replaceFirst("");
    }

    private static Container mergePlans(List<Container> plans) {
        Container first = plans.get(0);
        if (plans.size() == 1) {
            return first;
        }
        List<Node> children = new ArrayList<>();
        for (Container plan : plans) {
            children.addAll(plan.children());
        }
        return new Container(first.descriptor(), first.parallelism(), first.onChildFailure(), first.policies(),
                first.arounds(), first.constraints(), children);
    }

    private static boolean matchesUniqueId(Node node, List<UniqueIdSelector> selectors) {
        String nodeId = node.descriptor().id();
        for (UniqueIdSelector selector : selectors) {
            UniqueId uniqueId = selector.getUniqueId();
            if (!uniqueId.getEngineId().map(ENGINE_ID::equals).orElse(false)) {
                continue;
            }
            List<UniqueId.Segment> segments = uniqueId.getSegments();
            if (!segments.isEmpty() && segments.get(segments.size() - 1).getValue().equals(nodeId)) {
                return true;
            }
        }
        return false;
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

    /** Root {@link EngineDescriptor} holding discovery metadata or a prebuilt test {@link Launcher}. */
    private static final class PickleFlowEngineDescriptor extends EngineDescriptor {

        private final @Nullable ClassLoader loader;
        private final @Nullable Map<String, String> overrides;
        private final @Nullable List<ExecutableSpecification> selectedSpecs;
        private final @Nullable Launcher prebuiltLauncher;
        private final @Nullable DelegatingListener delegatingListener;

        private PickleFlowEngineDescriptor(UniqueId uniqueId,
                                           String displayName,
                                           @Nullable ClassLoader loader,
                                           @Nullable Map<String, String> overrides,
                                           @Nullable List<ExecutableSpecification> selectedSpecs,
                                           @Nullable Launcher prebuiltLauncher,
                                           @Nullable DelegatingListener delegatingListener) {
            super(uniqueId, displayName);
            this.loader = loader;
            this.overrides = overrides != null ? Map.copyOf(overrides) : null;
            this.selectedSpecs = selectedSpecs != null ? List.copyOf(selectedSpecs) : null;
            this.prebuiltLauncher = prebuiltLauncher;
            this.delegatingListener = delegatingListener;
        }

        @Nullable ClassLoader loader() {
            return loader;
        }

        @Nullable Map<String, String> overrides() {
            return overrides;
        }

        @Nullable List<ExecutableSpecification> selectedSpecs() {
            return selectedSpecs;
        }

        @Nullable Launcher prebuiltLauncher() {
            return prebuiltLauncher;
        }

        @Nullable DelegatingListener delegatingListener() {
            return delegatingListener;
        }
    }

    /** Class-backed JUnit container descriptor grouping features for an explicitly selected specification class. */
    private static final class PickleFlowSpecificationDescriptor extends AbstractTestDescriptor {

        private PickleFlowSpecificationDescriptor(UniqueId uniqueId, Class<?> specificationClass) {
            super(uniqueId, specificationClass.getSimpleName(), ClassSource.from(specificationClass));
        }

        @Override
        public Type getType() {
            return Type.CONTAINER;
        }
    }

    /** JUnit {@link TestDescriptor} for a PickleFlow Feature, Rule, Outline, Examples, or Scenario node. */
    private static final class PickleFlowNodeDescriptor extends AbstractTestDescriptor {

        private final Type type;
        private final Set<TestTag> tags;
        private final String nodeId;

        private PickleFlowNodeDescriptor(UniqueId uniqueId, String displayName, Type type,
                                         @Nullable TestSource source, Set<TestTag> tags, String nodeId) {
            super(uniqueId, displayName, source);
            this.type = type;
            this.tags = tags;
            this.nodeId = nodeId;
        }

        @Override
        public Type getType() {
            return type;
        }

        @Override
        public Set<TestTag> getTags() {
            return tags;
        }

        String nodeId() {
            return nodeId;
        }
    }
}
