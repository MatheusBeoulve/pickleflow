package io.github.pickleflow.runner.junit5.internal;

import org.jspecify.annotations.Nullable;
import org.junit.platform.engine.TestDescriptor;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.TestTag;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor;

import java.util.Set;

/** JUnit {@link TestDescriptor} for a PickleFlow Feature, Rule, Outline, Examples, or Scenario node. */
public final class PickleFlowNodeDescriptor extends AbstractTestDescriptor {

    private final Type type;
    private final Set<TestTag> tags;
    private final String nodeId;

    PickleFlowNodeDescriptor(UniqueId uniqueId, String displayName, Type type,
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

    public String nodeId() {
        return nodeId;
    }
}
