package io.github.pickleflow.runner.junit5.internal;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.runtime.Launcher;
import org.jspecify.annotations.Nullable;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.TestTag;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.support.descriptor.EngineDescriptor;
import org.junit.platform.engine.support.descriptor.FilePosition;
import org.junit.platform.engine.support.descriptor.FileSource;
import org.junit.platform.engine.support.descriptor.UriSource;

import java.net.URI;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The JUnit test descriptors of a plan: one per node, with its source, its tags and its parameters, and the JUnit
 * result of a node's.
 */
public final class EngineDescriptors {

    private EngineDescriptors() {}

    public static TestDescriptor toEngineDescriptor(UniqueId uniqueId, Container plan, ClassLoader loader,
                                                     Map<String, String> overrides,
                                                     @Nullable List<ExecutableSpecification> selectedSpecs,
                                                     List<DiscoverySelectors.SpecPlan> groups) {
        if (plan.children().isEmpty()) {
            return new EngineDescriptor(uniqueId, "PickleFlow");
        }
        PickleFlowEngineDescriptor engine = new PickleFlowEngineDescriptor(
                uniqueId, plan.descriptor().name(), loader, overrides, selectedSpecs, null, null);
        for (DiscoverySelectors.SpecPlan group : groups) {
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

    public static TestDescriptor toPrebuiltEngineDescriptor(UniqueId uniqueId, Launcher launcher,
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

    public static TestExecutionResult toJUnitResult(Result result) {
        return switch (result.status()) {
            case PASSED -> TestExecutionResult.successful();
            case FAILED -> TestExecutionResult.failed(result.failure());
            case PENDING, SKIPPED -> TestExecutionResult.aborted(result.failure());
        };
    }
}
