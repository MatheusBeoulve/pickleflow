package io.pickleflow.runner.junit;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import io.pickleflow.runner.core.PickleFlowRuntime;
import io.pickleflow.runtime.Launcher;
import org.jspecify.annotations.Nullable;
import org.junit.platform.engine.ConfigurationParameters;
import org.junit.platform.engine.EngineDiscoveryRequest;
import org.junit.platform.engine.EngineExecutionListener;
import org.junit.platform.engine.ExecutionRequest;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestEngine;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.TestTag;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.discovery.ClasspathResourceSelector;
import org.junit.platform.engine.discovery.FileSelector;
import org.junit.platform.engine.discovery.UniqueIdSelector;
import org.junit.platform.engine.discovery.UriSelector;
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor;
import org.junit.platform.engine.support.descriptor.EngineDescriptor;
import org.junit.platform.engine.support.descriptor.FilePosition;
import org.junit.platform.engine.support.descriptor.FileSource;
import org.junit.platform.engine.support.descriptor.UriSource;

import java.net.URI;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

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
        if (ServiceLoader.load(ExecutableSpecification.class, loader).findFirst().isEmpty()) {
            return new EngineDescriptor(uniqueId, "PickleFlow");
        }

        Map<String, String> overrides = extractParameters(request.getConfigurationParameters());
        Predicate<Node> selectorPredicate = buildSelectorPredicate(request, uniqueId);
        DelegatingListener delegatingListener = new DelegatingListener();
        Launcher launcher = PickleFlowRuntime.assemble(loader, overrides, selectorPredicate,
                List.of(delegatingListener));
        return toEngineDescriptor(uniqueId, launcher, delegatingListener);
    }

    static TestDescriptor discover(UniqueId uniqueId, Launcher launcher, DelegatingListener delegatingListener) {
        return toEngineDescriptor(uniqueId, launcher, delegatingListener);
    }

    @Override
    public void execute(ExecutionRequest request) {
        Objects.requireNonNull(request, "request");
        EngineExecutionListener listener = request.getEngineExecutionListener();
        TestDescriptor root = request.getRootTestDescriptor();
        if (!(root instanceof PickleFlowEngineDescriptor engineDescriptor) || root.getChildren().isEmpty()) {
            listener.executionStarted(root);
            listener.executionFinished(root, TestExecutionResult.successful());
            return;
        }

        Set<String> startedIds = ConcurrentHashMap.newKeySet();
        engineDescriptor.delegatingListener().setDelegate(event -> {
            String nodeId = event.node().descriptor().id();
            TestDescriptor descriptor = engineDescriptor.descriptorsByNodeId().get(nodeId);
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
                    listener.executionSkipped(descriptor, "Skipped");
                    return;
                }
                if (startedIds.add(nodeId)) {
                    listener.executionStarted(descriptor);
                }
                listener.executionFinished(descriptor, toJUnitResult(result));
            }
        });

        listener.executionStarted(engineDescriptor);
        try {
            engineDescriptor.launcher().run();
            // The engine node itself finishes successfully because child failures are reported on their descriptors.
            listener.executionFinished(engineDescriptor, TestExecutionResult.successful());
        } catch (RuntimeException | Error e) {
            listener.executionFinished(engineDescriptor, TestExecutionResult.failed(e));
        } finally {
            engineDescriptor.delegatingListener().setDelegate(null);
        }
    }

    private static TestDescriptor toEngineDescriptor(UniqueId uniqueId, Launcher launcher,
                                                     DelegatingListener delegatingListener) {
        Container plan = launcher.plan();
        if (plan.children().isEmpty()) {
            return new EngineDescriptor(uniqueId, "PickleFlow");
        }
        Map<String, TestDescriptor> byNodeId = new LinkedHashMap<>();
        PickleFlowEngineDescriptor engine = new PickleFlowEngineDescriptor(
                uniqueId, plan.descriptor().name(), launcher, delegatingListener, byNodeId);
        for (Node child : plan.children()) {
            attachNode(engine, child, byNodeId);
        }
        return engine;
    }

    private static void attachNode(TestDescriptor parent, Node node, Map<String, TestDescriptor> byNodeId) {
        Descriptor descriptor = node.descriptor();
        String segmentType = segmentType(descriptor.kind());
        UniqueId childId = parent.getUniqueId().append(segmentType, descriptor.id());
        boolean isTest = descriptor.kind() == Descriptor.Kind.SCENARIO || node instanceof Leaf;
        String displayName = descriptor.name().isBlank() ? descriptor.id() : descriptor.name();

        PickleFlowNodeDescriptor nodeDescriptor = new PickleFlowNodeDescriptor(
                childId, displayName, isTest ? TestDescriptor.Type.TEST : TestDescriptor.Type.CONTAINER,
                toTestSource(descriptor), toTestTags(descriptor.tags()));
        parent.addChild(nodeDescriptor);
        byNodeId.put(descriptor.id(), nodeDescriptor);

        if (!isTest && node instanceof Container container) {
            for (Node child : container.children()) {
                attachNode(nodeDescriptor, child, byNodeId);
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
            if (TestTag.isValid(tag.name())) {
                result.add(TestTag.create(tag.name()));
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

    private static Predicate<Node> buildSelectorPredicate(EngineDiscoveryRequest request, UniqueId engineId) {
        List<FileSelector> fileSelectors = request.getSelectorsByType(FileSelector.class);
        List<UriSelector> uriSelectors = request.getSelectorsByType(UriSelector.class);
        List<ClasspathResourceSelector> resourceSelectors = request.getSelectorsByType(ClasspathResourceSelector.class);
        List<UniqueIdSelector> uniqueIdSelectors = request.getSelectorsByType(UniqueIdSelector.class).stream()
                .filter(selector -> !selector.getUniqueId().equals(engineId))
                .toList();

        if (fileSelectors.isEmpty() && uriSelectors.isEmpty()
                && resourceSelectors.isEmpty() && uniqueIdSelectors.isEmpty()) {
            return node -> true;
        }

        return node -> matchesFile(node, fileSelectors)
                || matchesUri(node, uriSelectors)
                || matchesResource(node, resourceSelectors)
                || matchesUniqueId(node, uniqueIdSelectors);
    }

    private static boolean matchesFile(Node node, List<FileSelector> selectors) {
        URI uri = node.descriptor().uri();
        if (uri == null || !"file".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        Path nodePath = Path.of(uri).normalize().toAbsolutePath();
        for (FileSelector selector : selectors) {
            if (nodePath.equals(selector.getPath().normalize().toAbsolutePath())) {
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
            if (nodeId.equals(resource) || nodeId.startsWith(resource + ":")) {
                return true;
            }
            if (uri != null && uri.toString().endsWith("/" + resource)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesUniqueId(Node node, List<UniqueIdSelector> selectors) {
        String nodeId = node.descriptor().id();
        for (UniqueIdSelector selector : selectors) {
            List<UniqueId.Segment> segments = selector.getUniqueId().getSegments();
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

    /** Root {@link EngineDescriptor} holding the assembled {@link Launcher} and node descriptor lookup. */
    private static final class PickleFlowEngineDescriptor extends EngineDescriptor {

        private final Launcher launcher;
        private final DelegatingListener delegatingListener;
        private final Map<String, TestDescriptor> descriptorsByNodeId;

        private PickleFlowEngineDescriptor(UniqueId uniqueId, String displayName, Launcher launcher,
                                           DelegatingListener delegatingListener,
                                           Map<String, TestDescriptor> descriptorsByNodeId) {
            super(uniqueId, displayName);
            this.launcher = launcher;
            this.delegatingListener = delegatingListener;
            this.descriptorsByNodeId = Collections.unmodifiableMap(descriptorsByNodeId);
        }

        Launcher launcher() {
            return launcher;
        }

        DelegatingListener delegatingListener() {
            return delegatingListener;
        }

        Map<String, TestDescriptor> descriptorsByNodeId() {
            return descriptorsByNodeId;
        }
    }

    /** JUnit {@link TestDescriptor} for a PickleFlow Feature, Rule, Outline, Examples, or Scenario node. */
    private static final class PickleFlowNodeDescriptor extends AbstractTestDescriptor {

        private final Type type;
        private final Set<TestTag> tags;

        private PickleFlowNodeDescriptor(UniqueId uniqueId, String displayName, Type type,
                                         @Nullable TestSource source, Set<TestTag> tags) {
            super(uniqueId, displayName, source);
            this.type = type;
            this.tags = tags;
        }

        @Override
        public Type getType() {
            return type;
        }

        @Override
        public Set<TestTag> getTags() {
            return tags;
        }
    }
}
