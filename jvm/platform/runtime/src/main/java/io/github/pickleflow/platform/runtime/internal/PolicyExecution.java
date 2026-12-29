package io.github.pickleflow.platform.runtime.internal;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Value;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** The run of a node as one of its policies sees it. */
final class PolicyExecution implements Execution {
    private final EngineRun run;
    private final Node node;
    private final Lifetime parent;
    private final EngineRun.Hold childrenHold;
    private final int index;
    private final AtomicBoolean attempted;
    private final AtomicReference<@Nullable Result> last;
    private final AtomicBoolean attemptCancelled;
    /** Whether the node has yet to complete. */
    private final AtomicBoolean open;

    PolicyExecution(EngineRun run, Node node, Lifetime parent, EngineRun.Hold childrenHold, int index, AtomicBoolean attempted,
                    AtomicReference<@Nullable Result> last, AtomicBoolean attemptCancelled, AtomicBoolean open) {
        this.run = run;
        this.node = node;
        this.parent = parent;
        this.childrenHold = childrenHold;
        this.index = index;
        this.attempted = attempted;
        this.last = last;
        this.attemptCancelled = attemptCancelled;
        this.open = open;
    }

    @Override
    public Node node() {
        return node;
    }

    @Override
    public Lifetime lifetime() {
        return parent;
    }

    @Override
    public void onRunEnd(AutoCloseable resource) {
        run.handToRunEnd(resource);
    }

    @Override
    public void publish(String type, Map<String, Value> data, @Nullable Content content) {
        run.publishOf(node, open, -1, type, data, content);
    }

    @Override
    public void proceed() throws Throwable {
        run.runPolicy(node, parent, childrenHold, index + 1, attempted, last, attemptCancelled, open);
    }

    @Override
    @SuppressWarnings("ReferenceEquality") // the parent's lifetime itself, not one equal to it
    public void proceed(Lifetime lifetime) throws Throwable {
        Objects.requireNonNull(lifetime, "lifetime");
        if (lifetime != parent) {
            throw new UnsupportedOperationException("a policy of '" + node.descriptor().id()
                    + "' runs its node in the parent's lifetime alone");
        }
        proceed();
    }
}
