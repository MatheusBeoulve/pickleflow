package io.pickleflow.junit.jupiter;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.DefaultEventBus;
import io.pickleflow.platform.DefaultSuite;
import io.pickleflow.platform.ExecutionOutcomes;
import io.pickleflow.platform.NodeMetadata;
import io.pickleflow.platform.ObjectFactories;
import io.pickleflow.platform.PickleFlowRunner;
import io.pickleflow.platform.PlatformConfigurationContext;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.platform.api.TestNode;
import io.pickleflow.processor.api.GlueProvider;
import org.jspecify.annotations.Nullable;
import org.junit.platform.commons.support.HierarchyTraversalMode;
import org.junit.platform.commons.support.ReflectionSupport;
import org.junit.platform.engine.EngineDiscoveryRequest;
import org.junit.platform.engine.EngineExecutionListener;
import org.junit.platform.engine.ExecutionRequest;
import org.junit.platform.engine.Filter;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestEngine;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.TestTag;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.discovery.ClassSelector;
import org.junit.platform.engine.discovery.ClasspathRootSelector;
import org.junit.platform.engine.discovery.MethodSelector;
import org.junit.platform.engine.discovery.PackageNameFilter;
import org.junit.platform.engine.discovery.PackageSelector;
import org.junit.platform.engine.discovery.UniqueIdSelector;
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.EngineDescriptor;
import org.junit.platform.engine.support.descriptor.FilePosition;
import org.junit.platform.engine.support.descriptor.FileSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.engine.support.descriptor.UriSource;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Native JUnit Platform {@link TestEngine} discovering {@link ExecutableSpecification}-annotated factory methods that
 * return {@code Stream<? extends TestNode>} (such as {@link DefaultSuite} trees or leaf {@link TestNode}s).
 */
@ServiceProvider(TestEngine.class)
public final class PickleFlowTestEngine implements TestEngine {

    /** Engine identifier registered with JUnit Platform. */
    public static final String ENGINE_ID = "pickleflow";

    /**
     * Public no-arg constructor required by {@link ServiceLoader}.
     */
    public PickleFlowTestEngine() {}

    @Override
    public String getId() {
        return ENGINE_ID;
    }

    @Override
    public TestDescriptor discover(EngineDiscoveryRequest discoveryRequest, UniqueId uniqueId) {
        Objects.requireNonNull(discoveryRequest, "discoveryRequest");
        Objects.requireNonNull(uniqueId, "uniqueId");

        EngineDescriptor engineDescriptor = new EngineDescriptor(uniqueId, "PickleFlow");
        Configuration junitConfig = new JUnitConfiguration(discoveryRequest.getConfigurationParameters());
        Filter<String> classNameFilter = Filter.composeFilters(
                discoveryRequest.getFiltersByType(ClassNameFilter.class));
        Filter<String> packageNameFilter = Filter.composeFilters(
                discoveryRequest.getFiltersByType(PackageNameFilter.class));

        Map<Class<?>, Set<Method>> broadMethods = new LinkedHashMap<>();
        Map<Class<?>, Set<Method>> uniqueIdMethods = new LinkedHashMap<>();
        Set<UniqueId> targetUniqueIds = new LinkedHashSet<>();

        for (MethodSelector selector : discoveryRequest.getSelectorsByType(MethodSelector.class)) {
            Class<?> javaClass = selector.getJavaClass();
            Method javaMethod = selector.getJavaMethod();
            if (isSpecMethod(javaMethod) && matchesFilters(javaClass, classNameFilter, packageNameFilter)) {
                broadMethods.computeIfAbsent(javaClass, ignored -> new LinkedHashSet<>()).add(javaMethod);
            }
        }

        for (ClassSelector selector : discoveryRequest.getSelectorsByType(ClassSelector.class)) {
            Class<?> javaClass = selector.getJavaClass();
            if (matchesFilters(javaClass, classNameFilter, packageNameFilter)) {
                collectClassMethods(javaClass, broadMethods);
            }
        }

        for (PackageSelector selector : discoveryRequest.getSelectorsByType(PackageSelector.class)) {
            List<Class<?>> classes = ReflectionSupport.findAllClassesInPackage(
                    selector.getPackageName(),
                    candidate -> isDiscoverableClass(candidate)
                            && matchesFilters(candidate, classNameFilter, packageNameFilter)
                            && hasSpecMethods(candidate),
                    name -> classNameFilter.apply(name).included());
            for (Class<?> candidate : classes) {
                collectClassMethods(candidate, broadMethods);
            }
        }

        for (ClasspathRootSelector selector : discoveryRequest.getSelectorsByType(ClasspathRootSelector.class)) {
            List<Class<?>> classes = ReflectionSupport.findAllClassesInClasspathRoot(
                    selector.getClasspathRoot(),
                    candidate -> isDiscoverableClass(candidate)
                            && matchesFilters(candidate, classNameFilter, packageNameFilter)
                            && hasSpecMethods(candidate),
                    name -> classNameFilter.apply(name).included());
            for (Class<?> candidate : classes) {
                collectClassMethods(candidate, broadMethods);
            }
        }

        for (UniqueIdSelector selector : discoveryRequest.getSelectorsByType(UniqueIdSelector.class)) {
            UniqueId targetId = selector.getUniqueId();
            if (!targetId.getEngineId().map(ENGINE_ID::equals).orElse(false)) {
                continue;
            }
            targetUniqueIds.add(targetId);
            collectUniqueIdTarget(targetId, classNameFilter, packageNameFilter, uniqueIdMethods);
        }

        Map<Class<?>, Set<Method>> allDiscovered = new LinkedHashMap<>();
        for (var entry : broadMethods.entrySet()) {
            allDiscovered.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashSet<>()).addAll(entry.getValue());
        }
        for (var entry : uniqueIdMethods.entrySet()) {
            allDiscovered.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashSet<>()).addAll(entry.getValue());
        }

        PlatformConfigurationContext.withOverride(junitConfig, () -> {
            for (var entry : allDiscovered.entrySet()) {
                discoverClassMethods(
                        engineDescriptor,
                        entry.getKey(),
                        entry.getValue(),
                        junitConfig,
                        broadMethods,
                        targetUniqueIds);
            }
            return null;
        });
        return engineDescriptor;
    }

    @Override
    public void execute(ExecutionRequest request) {
        Objects.requireNonNull(request, "request");
        EngineExecutionListener listener = request.getEngineExecutionListener();
        TestDescriptor root = request.getRootTestDescriptor();
        listener.executionStarted(root);

        Throwable rootFailure = null;
        try {
            for (TestDescriptor child : root.getChildren()) {
                if (child instanceof ClassContainerDescriptor classDesc) {
                    executeClassDescriptor(classDesc, listener);
                }
            }
        } catch (Throwable err) {
            rootFailure = err;
        }
        listener.executionFinished(root, rootFailure == null
                ? TestExecutionResult.successful()
                : toTestExecutionResult(rootFailure));
    }

    private static void collectUniqueIdTarget(
            UniqueId targetId,
            Filter<String> classNameFilter,
            Filter<String> packageNameFilter,
            Map<Class<?>, Set<Method>> uniqueIdMethods) {
        @Nullable String className = null;
        @Nullable String methodName = null;
        for (UniqueId.Segment segment : targetId.getSegments()) {
            if ("class".equals(segment.getType())) {
                className = segment.getValue();
            } else if ("method".equals(segment.getType())) {
                String raw = segment.getValue();
                methodName = raw.endsWith("()") ? raw.substring(0, raw.length() - 2) : raw;
            }
        }
        if (className == null) {
            return;
        }
        final @Nullable String targetMethod = methodName;
        ReflectionSupport.tryToLoadClass(className).ifSuccess(specClass -> {
            if (!isDiscoverableClass(specClass) || !matchesFilters(specClass, classNameFilter, packageNameFilter)) {
                return;
            }
            if (targetMethod == null) {
                collectClassMethods(specClass, uniqueIdMethods);
                return;
            }
            List<Method> methods = ReflectionSupport.findMethods(
                    specClass,
                    m -> isSpecMethod(m) && m.getName().equals(targetMethod),
                    HierarchyTraversalMode.TOP_DOWN);
            if (!methods.isEmpty()) {
                uniqueIdMethods.computeIfAbsent(specClass, ignored -> new LinkedHashSet<>()).addAll(methods);
            }
        });
    }

    private static void collectClassMethods(Class<?> javaClass, Map<Class<?>, Set<Method>> discovered) {
        if (!isDiscoverableClass(javaClass)) {
            return;
        }
        List<Method> methods = ReflectionSupport.findMethods(
                javaClass, PickleFlowTestEngine::isSpecMethod, HierarchyTraversalMode.TOP_DOWN);
        if (!methods.isEmpty()) {
            discovered.computeIfAbsent(javaClass, ignored -> new LinkedHashSet<>()).addAll(methods);
        }
    }

    private static void discoverClassMethods(
            EngineDescriptor root,
            Class<?> specClass,
            Set<Method> methods,
            Configuration junitConfig,
            Map<Class<?>, Set<Method>> broadMethods,
            Set<UniqueId> targetUniqueIds) {
        UniqueId classId = root.getUniqueId().append("class", specClass.getName());
        ClassContainerDescriptor classDescriptor = new ClassContainerDescriptor(classId, specClass);
        @Nullable Object instance = null;
        Set<Method> broadClassMethods = broadMethods.getOrDefault(specClass, Set.of());

        for (Method method : methods) {
            if (method.getParameterCount() != 0 || !Stream.class.isAssignableFrom(method.getReturnType())) {
                throw new IllegalStateException(
                        "@ExecutableSpecification method " + specClass.getName() + "#" + method.getName()
                                + " must take no parameters and return Stream<? extends TestNode>");
            }
            if (!Modifier.isStatic(method.getModifiers()) && instance == null) {
                instance = ReflectionSupport.newInstance(specClass);
            }
            @Nullable Object target = Modifier.isStatic(method.getModifiers()) ? null : instance;
            @Nullable Object returned = ReflectionSupport.invokeMethod(method, target);
            if (returned == null) {
                throw new IllegalStateException(
                        "@ExecutableSpecification method " + specClass.getName() + "#" + method.getName()
                                + " returned null");
            }

            UniqueId methodId = classDescriptor.getUniqueId().append("method", method.getName() + "()");
            MethodContainerDescriptor methodDescriptor = new MethodContainerDescriptor(
                    methodId, specClass, method, junitConfig);
            TestSource methodFallbackSource = MethodSource.from(specClass, method);
            int[] idx = {0};
            try (Stream<?> stream = (Stream<?>) returned) {
                stream.forEach(item -> {
                    int index = idx[0]++;
                    if (!(item instanceof TestNode node)) {
                        throw new IllegalStateException(
                                "@ExecutableSpecification method " + specClass.getName() + "#" + method.getName()
                                        + " emitted non-TestNode item: " + item);
                    }
                    if (node instanceof DefaultSuite defaultSuite) {
                        String segment = segmentTypeFor(defaultSuite);
                        UniqueId childId = methodDescriptor.getUniqueId().append(segment, defaultSuite.name() + "#" + index);
                        TestSource source = resolveTestSource(defaultSuite.metadata(), methodFallbackSource);
                        SuiteNodeDescriptor suiteDesc = new SuiteNodeDescriptor(childId, defaultSuite, source);
                        buildChildDescriptors(suiteDesc, defaultSuite);
                        methodDescriptor.addChild(suiteDesc);
                    } else {
                        UniqueId leafId = methodDescriptor.getUniqueId().append("test", node.name() + "#" + index);
                        methodDescriptor.addChild(new TestLeafDescriptor(
                                leafId, node.name(), node, methodFallbackSource));
                    }
                });
            }
            boolean keep = broadClassMethods.contains(method)
                    || targetUniqueIds.isEmpty()
                    || pruneByUniqueIds(methodDescriptor, targetUniqueIds);
            if (keep && !methodDescriptor.getChildren().isEmpty()) {
                classDescriptor.addChild(methodDescriptor);
            }
        }

        if (!classDescriptor.getChildren().isEmpty()) {
            root.addChild(classDescriptor);
        }
    }

    private static boolean pruneByUniqueIds(TestDescriptor node, Set<UniqueId> targets) {
        UniqueId nodeId = node.getUniqueId();
        if (isDescendantOrSelfOfAny(nodeId, targets)) {
            return true;
        }
        if (!isStrictAncestorOfAny(nodeId, targets)) {
            return false;
        }
        for (TestDescriptor child : new ArrayList<>(node.getChildren())) {
            if (!pruneByUniqueIds(child, targets)) {
                node.removeChild(child);
            }
        }
        return !node.getChildren().isEmpty();
    }

    private static boolean isDescendantOrSelfOfAny(UniqueId candidate, Set<UniqueId> targets) {
        for (UniqueId target : targets) {
            if (isPrefixOrEqual(target, candidate)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isStrictAncestorOfAny(UniqueId candidate, Set<UniqueId> targets) {
        for (UniqueId target : targets) {
            if (candidate.getSegments().size() < target.getSegments().size() && isPrefixOrEqual(candidate, target)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isPrefixOrEqual(UniqueId prefix, UniqueId full) {
        List<UniqueId.Segment> pSegs = prefix.getSegments();
        List<UniqueId.Segment> fSegs = full.getSegments();
        return pSegs.size() <= fSegs.size() && fSegs.subList(0, pSegs.size()).equals(pSegs);
    }

    private static void buildChildDescriptors(SuiteNodeDescriptor parentDesc, DefaultSuite parentSuite) {
        if (parentSuite.isLeafScenario()) {
            return;
        }
        int childIndex = 0;
        for (DefaultSuite.Entry entry : parentSuite.entries()) {
            int idx = childIndex++;
            if (entry.invocation() instanceof DefaultSuite childSuite) {
                String segment = segmentTypeFor(childSuite);
                UniqueId childId = parentDesc.getUniqueId().append(segment, entry.name() + "#" + idx);
                TestSource source = resolveTestSource(childSuite.metadata(), null);
                SuiteNodeDescriptor childDesc = new SuiteNodeDescriptor(childId, childSuite, source);
                buildChildDescriptors(childDesc, childSuite);
                parentDesc.addChild(childDesc);
            } else if (entry.invocation() instanceof TestNode childNode) {
                UniqueId leafId = parentDesc.getUniqueId().append("test", childNode.name() + "#" + idx);
                parentDesc.addChild(new TestLeafDescriptor(leafId, childNode.name(), childNode, null));
            } else {
                UniqueId leafId = parentDesc.getUniqueId().append("test", entry.name() + "#" + idx);
                parentDesc.addChild(new TestLeafDescriptor(leafId, entry.name(), entry.invocation(), null));
            }
        }
    }

    private static String segmentTypeFor(DefaultSuite suite) {
        NodeMetadata meta = suite.metadata();
        if (meta.kind() != NodeMetadata.Kind.CUSTOM) {
            return meta.kind().name().toLowerCase(Locale.ROOT);
        }
        return suite.isLeafScenario() ? "scenario" : "suite";
    }

    private static @Nullable TestSource resolveTestSource(
            NodeMetadata metadata,
            @Nullable TestSource fallback) {
        @Nullable URI uri = metadata.sourceUri();
        if (uri == null) {
            return fallback;
        }
        if ("file".equalsIgnoreCase(uri.getScheme())) {
            try {
                Path path = Path.of(uri);
                FilePosition pos = metadata.line() > 0 ? FilePosition.from(metadata.line()) : null;
                return FileSource.from(path.toFile(), pos);
            } catch (RuntimeException ignored) {
                return UriSource.from(uri);
            }
        }
        return UriSource.from(uri);
    }

    private static void executeClassDescriptor(
            ClassContainerDescriptor classDesc,
            EngineExecutionListener listener) {
        listener.executionStarted(classDesc);
        Throwable failure = null;
        try {
            for (TestDescriptor child : classDesc.getChildren()) {
                if (child instanceof MethodContainerDescriptor methodDesc) {
                    executeMethodDescriptor(methodDesc, listener);
                }
            }
        } catch (Throwable err) {
            failure = err;
        }
        listener.executionFinished(classDesc, failure == null
                ? TestExecutionResult.successful()
                : toTestExecutionResult(failure));
    }

    private static void executeMethodDescriptor(
            MethodContainerDescriptor methodDesc,
            EngineExecutionListener listener) {
        listener.executionStarted(methodDesc);
        Throwable failure = null;
        ClassLoader cl = resolveClassLoader(methodDesc.specClass().getClassLoader());
        DefaultEventBus events = new DefaultEventBus();
        try (ObjectFactory rootObjects = ObjectFactories.createRoot(cl)) {
            for (GlueProvider provider : ServiceLoader.load(GlueProvider.class, cl)) {
                provider.definition().registerEvents(events, rootObjects);
            }
            Context rootContext = PickleFlowRunner.defaultContext(
                    methodDesc.specClass().getSimpleName() + "." + methodDesc.method().getName(),
                    methodDesc.junitConfig(),
                    rootObjects,
                    events);
            for (TestDescriptor child : methodDesc.getChildren()) {
                if (child instanceof NodeDescriptor node) {
                    executeNodeDescriptor(node, rootContext, listener);
                }
            }
        } catch (Throwable err) {
            failure = err;
        }
        listener.executionFinished(methodDesc, failure == null
                ? TestExecutionResult.successful()
                : toTestExecutionResult(failure));
    }

    private static void executeNodeDescriptor(
            NodeDescriptor node,
            Context parentContext,
            EngineExecutionListener listener) {
        switch (node) {
            case SuiteNodeDescriptor suiteDesc -> executeSuiteDescriptor(suiteDesc, parentContext, listener);
            case TestLeafDescriptor leafDesc -> executeLeafDescriptor(leafDesc, parentContext, listener);
        }
    }

    private static void executeLeafDescriptor(
            TestLeafDescriptor leafDesc,
            Context parentContext,
            EngineExecutionListener listener) {
        listener.executionStarted(leafDesc);
        try (ObjectFactory leafScope = parentContext.objects().openScope()) {
            Context leafCtx = DefaultSuite.namedContext(parentContext, leafDesc.getDisplayName(), leafScope);
            leafDesc.invocation().proceed(leafCtx);
            listener.executionFinished(leafDesc, TestExecutionResult.successful());
        } catch (Throwable err) {
            listener.executionFinished(leafDesc, toTestExecutionResult(err));
        }
    }

    private static void executeSuiteDescriptor(
            SuiteNodeDescriptor descriptor,
            Context parentContext,
            EngineExecutionListener listener) {
        DefaultSuite suite = descriptor.suite();
        if (descriptor.getType() == TestDescriptor.Type.TEST) {
            executeScenarioLeafSuite(descriptor, suite, parentContext, listener);
            return;
        }

        boolean[] started = {false};
        Throwable containerFailure = null;
        try (ObjectFactory containerScope = parentContext.objects().openScope()) {
            Context containerCtx = DefaultSuite.namedContext(parentContext, suite.name(), containerScope);
            DefaultSuite.chain(suite.suiteMiddlewares(), ctx -> {
                started[0] = true;
                listener.executionStarted(descriptor);
                if (suite.executionGroups().isEmpty()) {
                    runChildDescriptors(descriptor, suite, ctx, listener);
                } else {
                    runExecutionGroups(descriptor, suite, ctx, listener);
                }
            }).proceed(containerCtx);
        } catch (Throwable err) {
            containerFailure = err;
        }
        if (!started[0]) {
            if (containerFailure == null) {
                listener.executionSkipped(descriptor, "Skipped by suite middleware");
            } else {
                listener.executionStarted(descriptor);
                listener.executionFinished(descriptor, toTestExecutionResult(containerFailure));
            }
        } else {
            listener.executionFinished(descriptor, containerFailure == null
                    ? TestExecutionResult.successful()
                    : toTestExecutionResult(containerFailure));
        }
    }

    private static void executeScenarioLeafSuite(
            SuiteNodeDescriptor descriptor,
            DefaultSuite suite,
            Context parentContext,
            EngineExecutionListener listener) {
        boolean[] started = {false};
        Throwable failure = null;
        try (ObjectFactory scenarioScope = parentContext.objects().openScope()) {
            Context scenarioCtx = DefaultSuite.namedContext(parentContext, suite.name(), scenarioScope);
            DefaultSuite.chain(suite.suiteMiddlewares(), ctx -> {
                started[0] = true;
                listener.executionStarted(descriptor);
                copyForSteps(suite).proceed(ctx);
            }).proceed(scenarioCtx);
        } catch (Throwable err) {
            failure = err;
        }
        if (!started[0]) {
            if (failure == null) {
                listener.executionSkipped(descriptor, "Skipped by scenario middleware");
            } else {
                listener.executionStarted(descriptor);
                listener.executionFinished(descriptor, toTestExecutionResult(failure));
            }
        } else {
            listener.executionFinished(descriptor, failure == null
                    ? TestExecutionResult.successful()
                    : toTestExecutionResult(failure));
        }
    }

    private static void runExecutionGroups(
            SuiteNodeDescriptor featureDescriptor,
            DefaultSuite featureSuite,
            Context containerCtx,
            EngineExecutionListener listener) throws Throwable {
        LogicalContainerTracker tracker = LogicalContainerTracker.create(featureDescriptor);
        tracker.finishEmptyContainers(listener);
        if (tracker.activeLeaves().isEmpty()) {
            return;
        }

        List<GroupRunTask> groupTasks = new ArrayList<>();
        for (DefaultSuite group : featureSuite.executionGroups()) {
            List<LeafPath> groupLeaves = new ArrayList<>();
            for (DefaultSuite.Entry entry : group.entries()) {
                if (entry.invocation() instanceof DefaultSuite leafSuite) {
                    LeafPath path = tracker.activeLeaves().get(leafSuite);
                    if (path != null) {
                        groupLeaves.add(path);
                    }
                }
            }
            if (!groupLeaves.isEmpty()) {
                groupTasks.add(new GroupRunTask(group, List.copyOf(groupLeaves)));
            }
        }
        if (groupTasks.isEmpty()) {
            return;
        }

        int workerCount = Math.min(featureSuite.maxConcurrency(), groupTasks.size());
        if (workerCount == 1) {
            if (featureSuite.workerMiddlewares().isEmpty()) {
                for (GroupRunTask task : groupTasks) {
                    executeGroupTask(featureSuite, task, containerCtx, tracker, listener);
                }
            } else {
                try (ObjectFactory workerScope = containerCtx.objects().openScope()) {
                    Context workerCtx = DefaultSuite.namedContext(containerCtx, featureSuite.name() + "#1", workerScope);
                    DefaultSuite.chain(featureSuite.workerMiddlewares(), ctx -> {
                        for (GroupRunTask task : groupTasks) {
                            executeGroupTask(featureSuite, task, ctx, tracker, listener);
                        }
                    }).proceed(workerCtx);
                }
            }
            return;
        }

        ConcurrentLinkedQueue<GroupRunTask> queue = new ConcurrentLinkedQueue<>(groupTasks);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(workerCount);
            for (int i = 1; i <= workerCount; i++) {
                String workerName = featureSuite.name() + "#" + i;
                futures.add(executor.submit(() -> {
                    try (ObjectFactory workerScope = containerCtx.objects().openScope()) {
                        Context workerCtx = DefaultSuite.namedContext(containerCtx, workerName, workerScope);
                        DefaultSuite.chain(featureSuite.workerMiddlewares(), ctx -> {
                            GroupRunTask task;
                            while ((task = queue.poll()) != null) {
                                executeGroupTask(featureSuite, task, ctx, tracker, listener);
                            }
                        }).proceed(workerCtx);
                    } catch (RuntimeException | Error ex) {
                        throw ex;
                    } catch (Throwable ex) {
                        throw new RuntimeException(ex);
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause();
                    throw cause != null ? cause : ex;
                }
            }
        }
    }

    private static void executeGroupTask(
            DefaultSuite featureSuite,
            GroupRunTask task,
            Context parentCtx,
            LogicalContainerTracker tracker,
            EngineExecutionListener listener) throws Throwable {
        DefaultSuite sourceGroup = task.group();
        List<AtomicBoolean> executedFlags = new ArrayList<>(task.leaves().size());
        DefaultSuite filteredGroup = new DefaultSuite(sourceGroup.name(), sourceGroup.maxConcurrency())
                .withMetadata(sourceGroup.metadata());
        for (DefaultSuite.OrderedMiddleware mw : sourceGroup.suiteMiddlewares()) {
            filteredGroup = (DefaultSuite) filteredGroup.around(mw.order(), mw.middleware());
        }
        for (DefaultSuite.OrderedMiddleware mw : sourceGroup.workerMiddlewares()) {
            filteredGroup = (DefaultSuite) filteredGroup.aroundWorker(mw.order(), mw.middleware());
        }
        for (DefaultSuite.OrderedMiddleware mw : sourceGroup.childMiddlewares()) {
            filteredGroup = (DefaultSuite) filteredGroup.aroundEach(mw.order(), mw.middleware());
        }
        for (LeafPath leafPath : task.leaves()) {
            AtomicBoolean flag = new AtomicBoolean();
            executedFlags.add(flag);
            filteredGroup = (DefaultSuite) filteredGroup.add(leafPath.descriptor().getDisplayName(), ctx -> {
                flag.set(true);
                tracker.openAncestors(leafPath, listener);
                try {
                    executeScenarioLeafSuite(
                            leafPath.descriptor(), leafPath.descriptor().suite(), ctx, listener);
                } finally {
                    tracker.closeAncestors(leafPath, listener);
                }
            });
        }

        final DefaultSuite runnableGroup = filteredGroup;
        @Nullable Throwable groupFailure = null;
        try (ObjectFactory groupScope = parentCtx.objects().openScope()) {
            Context groupCtx = DefaultSuite.namedContext(parentCtx, runnableGroup.name(), groupScope);
            DefaultSuite.chain(featureSuite.childMiddlewares(), runnableGroup::proceed).proceed(groupCtx);
        } catch (Throwable err) {
            groupFailure = err;
        }

        boolean hadUnexecuted = false;
        for (int i = 0; i < task.leaves().size(); i++) {
            if (!executedFlags.get(i).get()) {
                hadUnexecuted = true;
                LeafPath missed = task.leaves().get(i);
                tracker.openAncestors(missed, listener);
                try {
                    if (groupFailure == null) {
                        listener.executionSkipped(missed.descriptor(), "Skipped by group middleware");
                    } else {
                        listener.executionStarted(missed.descriptor());
                        listener.executionFinished(missed.descriptor(), toTestExecutionResult(groupFailure));
                    }
                } finally {
                    tracker.closeAncestors(missed, listener);
                }
            }
        }
        if (groupFailure != null && !hadUnexecuted) {
            throw groupFailure;
        }
    }

    private record GroupRunTask(DefaultSuite group, List<LeafPath> leaves) {}

    private record LeafPath(SuiteNodeDescriptor descriptor, List<ContainerState> ancestors) {}

    private static final class ContainerState {
        final SuiteNodeDescriptor descriptor;
        int remaining;
        boolean started;

        ContainerState(SuiteNodeDescriptor descriptor, int remaining) {
            this.descriptor = descriptor;
            this.remaining = remaining;
        }
    }

    private static final class LogicalContainerTracker {

        private final Map<DefaultSuite, LeafPath> activeLeaves;
        private final List<SuiteNodeDescriptor> emptyContainers;
        private final Object lock = new Object();

        private LogicalContainerTracker(
                Map<DefaultSuite, LeafPath> activeLeaves,
                List<SuiteNodeDescriptor> emptyContainers) {
            this.activeLeaves = activeLeaves;
            this.emptyContainers = emptyContainers;
        }

        static LogicalContainerTracker create(SuiteNodeDescriptor rootFeature) {
            Map<DefaultSuite, LeafPath> leaves = new IdentityHashMap<>();
            List<SuiteNodeDescriptor> empties = new ArrayList<>();
            Map<SuiteNodeDescriptor, ContainerState> states = new IdentityHashMap<>();
            collect(rootFeature, List.of(), states, leaves, empties);
            return new LogicalContainerTracker(leaves, List.copyOf(empties));
        }

        private static int collect(
                SuiteNodeDescriptor current,
                List<ContainerState> ancestorStates,
                Map<SuiteNodeDescriptor, ContainerState> states,
                Map<DefaultSuite, LeafPath> leaves,
                List<SuiteNodeDescriptor> empties) {
            int count = 0;
            for (TestDescriptor child : current.getChildren()) {
                if (!(child instanceof SuiteNodeDescriptor childSuiteDesc)) {
                    continue;
                }
                if (childSuiteDesc.getType() == TestDescriptor.Type.TEST) {
                    leaves.put(childSuiteDesc.suite(), new LeafPath(childSuiteDesc, ancestorStates));
                    count++;
                } else {
                    ContainerState state = new ContainerState(childSuiteDesc, 0);
                    states.put(childSuiteDesc, state);
                    List<ContainerState> nextAncestors = new ArrayList<>(ancestorStates.size() + 1);
                    nextAncestors.addAll(ancestorStates);
                    nextAncestors.add(state);
                    int subCount = collect(childSuiteDesc, List.copyOf(nextAncestors), states, leaves, empties);
                    state.remaining = subCount;
                    if (subCount == 0) {
                        empties.add(childSuiteDesc);
                    }
                    count += subCount;
                }
            }
            return count;
        }

        Map<DefaultSuite, LeafPath> activeLeaves() {
            return activeLeaves;
        }

        void finishEmptyContainers(EngineExecutionListener listener) {
            for (SuiteNodeDescriptor empty : emptyContainers) {
                listener.executionStarted(empty);
                listener.executionFinished(empty, TestExecutionResult.successful());
            }
        }

        void openAncestors(LeafPath path, EngineExecutionListener listener) {
            synchronized (lock) {
                for (ContainerState state : path.ancestors()) {
                    if (!state.started) {
                        state.started = true;
                        listener.executionStarted(state.descriptor);
                    }
                }
            }
        }

        void closeAncestors(LeafPath path, EngineExecutionListener listener) {
            synchronized (lock) {
                List<ContainerState> ancestors = path.ancestors();
                for (int i = ancestors.size() - 1; i >= 0; i--) {
                    ContainerState state = ancestors.get(i);
                    state.remaining--;
                    if (state.remaining == 0 && state.started) {
                        listener.executionFinished(state.descriptor, TestExecutionResult.successful());
                    }
                }
            }
        }
    }

    private static DefaultSuite copyForSteps(DefaultSuite scenarioSuite) {
        DefaultSuite copy = new DefaultSuite(scenarioSuite.name(), 1);
        for (DefaultSuite.OrderedMiddleware mw : scenarioSuite.childMiddlewares()) {
            copy = (DefaultSuite) copy.aroundEach(mw.order(), mw.middleware());
        }
        for (DefaultSuite.Entry entry : scenarioSuite.entries()) {
            copy = (DefaultSuite) copy.add(entry.name(), entry.invocation());
        }
        return copy;
    }

    private static void runChildDescriptors(
            SuiteNodeDescriptor descriptor,
            DefaultSuite suite,
            Context containerCtx,
            EngineExecutionListener listener) throws Throwable {
        List<NodeDescriptor> children = descriptor.getChildren().stream()
                .filter(NodeDescriptor.class::isInstance)
                .map(NodeDescriptor.class::cast)
                .toList();
        if (children.isEmpty()) {
            return;
        }

        int workerCount = Math.min(suite.maxConcurrency(), children.size());
        if (workerCount == 1) {
            if (suite.workerMiddlewares().isEmpty()) {
                for (NodeDescriptor child : children) {
                    executeChildWithMiddleware(suite, child, containerCtx, listener);
                }
            } else {
                try (ObjectFactory workerScope = containerCtx.objects().openScope()) {
                    Context workerCtx = DefaultSuite.namedContext(containerCtx, suite.name() + "#1", workerScope);
                    DefaultSuite.chain(suite.workerMiddlewares(), ctx -> {
                        for (NodeDescriptor child : children) {
                            executeChildWithMiddleware(suite, child, ctx, listener);
                        }
                    }).proceed(workerCtx);
                }
            }
            return;
        }

        ConcurrentLinkedQueue<NodeDescriptor> queue = new ConcurrentLinkedQueue<>(children);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(workerCount);
            for (int i = 1; i <= workerCount; i++) {
                String workerName = suite.name() + "#" + i;
                futures.add(executor.submit(() -> {
                    try (ObjectFactory workerScope = containerCtx.objects().openScope()) {
                        Context workerCtx = DefaultSuite.namedContext(containerCtx, workerName, workerScope);
                        DefaultSuite.chain(suite.workerMiddlewares(), ctx -> {
                            NodeDescriptor child;
                            while ((child = queue.poll()) != null) {
                                executeChildWithMiddleware(suite, child, ctx, listener);
                            }
                        }).proceed(workerCtx);
                    } catch (RuntimeException | Error ex) {
                        throw ex;
                    } catch (Throwable ex) {
                        throw new RuntimeException(ex);
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause();
                    throw cause != null ? cause : ex;
                }
            }
        }
    }

    private static void executeChildWithMiddleware(
            DefaultSuite parentSuite,
            NodeDescriptor child,
            Context workerCtx,
            EngineExecutionListener listener) throws Throwable {
        Invocation childAction = ctx -> executeNodeDescriptor(child, ctx, listener);
        Context childCtx = DefaultSuite.namedContext(workerCtx, child.getDisplayName(), workerCtx.objects());
        DefaultSuite.chain(parentSuite.childMiddlewares(), childAction).proceed(childCtx);
    }

    private static TestExecutionResult toTestExecutionResult(Throwable error) {
        return ExecutionOutcomes.isAborted(error)
                ? TestExecutionResult.aborted(error)
                : TestExecutionResult.failed(error);
    }

    private static boolean isDiscoverableClass(Class<?> candidate) {
        return !candidate.isInterface() && !candidate.isAnnotation() && !candidate.isSynthetic();
    }

    private static boolean hasSpecMethods(Class<?> candidate) {
        try {
            return !ReflectionSupport.findMethods(
                    candidate, PickleFlowTestEngine::isSpecMethod, HierarchyTraversalMode.TOP_DOWN).isEmpty();
        } catch (LinkageError ignored) {
            return false;
        }
    }

    private static boolean isSpecMethod(Method method) {
        return !method.isSynthetic()
                && !method.isBridge()
                && method.isAnnotationPresent(ExecutableSpecification.class);
    }

    private static boolean matchesFilters(
            Class<?> candidate,
            Filter<String> classNameFilter,
            Filter<String> packageNameFilter) {
        return classNameFilter.apply(candidate.getName()).included()
                && packageNameFilter.apply(candidate.getPackageName()).included();
    }

    private static ClassLoader resolveClassLoader(@Nullable ClassLoader candidate) {
        if (candidate != null) {
            return candidate;
        }
        @Nullable ClassLoader tccl = Thread.currentThread().getContextClassLoader();
        if (tccl != null) {
            return tccl;
        }
        @Nullable ClassLoader own = PickleFlowTestEngine.class.getClassLoader();
        return own != null ? own : ClassLoader.getSystemClassLoader();
    }

    private static final class ClassContainerDescriptor extends AbstractTestDescriptor {

        private ClassContainerDescriptor(UniqueId uniqueId, Class<?> specClass) {
            super(uniqueId, specClass.getSimpleName(), ClassSource.from(specClass));
        }

        @Override
        public Type getType() {
            return Type.CONTAINER;
        }
    }

    private static final class MethodContainerDescriptor extends AbstractTestDescriptor {

        private final Class<?> specClass;
        private final Method method;
        private final Configuration junitConfig;

        private MethodContainerDescriptor(
                UniqueId uniqueId,
                Class<?> specClass,
                Method method,
                Configuration junitConfig) {
            super(uniqueId, method.getName() + "()", MethodSource.from(specClass, method));
            this.specClass = specClass;
            this.method = method;
            this.junitConfig = junitConfig;
        }

        Class<?> specClass() {
            return specClass;
        }

        Method method() {
            return method;
        }

        Configuration junitConfig() {
            return junitConfig;
        }

        @Override
        public Type getType() {
            return Type.CONTAINER;
        }
    }

    private static sealed abstract class NodeDescriptor extends AbstractTestDescriptor
            permits SuiteNodeDescriptor, TestLeafDescriptor {

        private NodeDescriptor(UniqueId uniqueId, String displayName, @Nullable TestSource source) {
            super(uniqueId, displayName, source);
        }
    }

    private static final class SuiteNodeDescriptor extends NodeDescriptor {

        private final DefaultSuite suite;
        private final Set<TestTag> tags;

        private SuiteNodeDescriptor(UniqueId uniqueId, DefaultSuite suite, @Nullable TestSource source) {
            super(uniqueId, suite.name(), source);
            this.suite = suite;
            Set<String> rawTags = suite.metadata().tags();
            if (rawTags.isEmpty()) {
                this.tags = Set.of();
            } else {
                Set<TestTag> converted = new LinkedHashSet<>(rawTags.size());
                for (String tag : rawTags) {
                    if (TestTag.isValid(tag)) {
                        converted.add(TestTag.create(tag));
                    }
                }
                this.tags = converted.isEmpty() ? Set.of() : Set.copyOf(converted);
            }
        }

        DefaultSuite suite() {
            return suite;
        }

        @Override
        public Set<TestTag> getTags() {
            return tags;
        }

        @Override
        public Type getType() {
            return suite.isLeafScenario() ? Type.TEST : Type.CONTAINER;
        }
    }

    private static final class TestLeafDescriptor extends NodeDescriptor {

        private final Invocation invocation;

        private TestLeafDescriptor(
                UniqueId uniqueId,
                String displayName,
                Invocation invocation,
                @Nullable TestSource source) {
            super(uniqueId, displayName, source);
            this.invocation = invocation;
        }

        Invocation invocation() {
            return invocation;
        }

        @Override
        public Type getType() {
            return Type.TEST;
        }
    }
}
