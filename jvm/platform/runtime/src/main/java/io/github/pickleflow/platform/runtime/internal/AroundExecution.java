package io.github.pickleflow.platform.runtime.internal;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Publisher;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.pickleflow.platform.runtime.internal.EngineRun.ACTING;
import static io.github.pickleflow.platform.runtime.internal.EngineRun.restoreActing;
import static io.github.pickleflow.platform.runtime.internal.EngineRun.since;

/** The run of a node as one of its arounds sees it: one attempt, proceeding at most once. */
final class AroundExecution implements Execution {
    private final EngineRun run;
    private final Node node;
    private final Lifetime lifetime;
    private final EngineRun.Hold childrenHold;
    private final int index;
    private final AtomicBoolean bodyRan;
    /** Whether the attempt has yet to finish. */
    private final AtomicBoolean open;
    private final AtomicBoolean proceeded = new AtomicBoolean();
    private volatile @Nullable Status status;
    private volatile @Nullable Throwable failure;
    private volatile @Nullable Result wrapped;
    private volatile @Nullable Lifetime proceededInto;

    AroundExecution(EngineRun run, Node node, Lifetime lifetime, EngineRun.Hold childrenHold, int index, AtomicBoolean bodyRan,
                    AtomicBoolean open) {
        this.run = run;
        this.node = node;
        this.lifetime = lifetime;
        this.childrenHold = childrenHold;
        this.index = index;
        this.bodyRan = bodyRan;
        this.open = open;
    }

    @Override
    public Node node() {
        return node;
    }

    @Override
    public Lifetime lifetime() {
        return lifetime;
    }

    @Override
    public void onRunEnd(AutoCloseable resource) {
        run.handToRunEnd(resource);
    }

    @Override
    public void publish(String type, Map<String, Value> data, @Nullable Content content) {
        Lifetime into = proceededInto;
        if (into != null) {
            EngineRun.Acting acting = ACTING.get();
            if (acting != null && acting.isIn(into)) {
                run.publishOf(acting.node(), acting.open(), acting.around(), type, data, content);
                return;
            }
            run.publishOf(node, open, -1, type, data, content);
            return;
        }
        run.publishOf(node, open, index, type, data, content);
    }

    @Override
    public @Nullable Status status() {
        return status;
    }

    @Override
    public @Nullable Throwable failure() {
        return failure;
    }

    @Override
    public void proceed() throws Throwable {
        proceed(lifetime);
    }

    @Override
    @SuppressWarnings({"try", "ReferenceEquality"}) // reference equality avoids re-entering the same lifetime
    public void proceed(Lifetime override) throws Throwable {
        Objects.requireNonNull(override, "override");
        if (!proceeded.compareAndSet(false, true)) {
            throw new IllegalStateException("an around of '" + node.descriptor().id() + "' proceeded twice");
        }
        Lifetime.Scope entered = null;
        EngineRun.Acting outer = ACTING.get();
        long start = System.nanoTime();
        try {
            if (override != lifetime) {
                override.addInstance(Publisher.class, new LifetimePublisher(run, node, open, override));
                override.addInstance(Descriptor.class, node.descriptor());
            }
            entered = override == lifetime ? null : override.enter();
            ACTING.set(new EngineRun.Acting(node, open, override, -1));
            proceededInto = override;
            run.runAround(node, override, childrenHold, index + 1, bodyRan, open);
            status = Status.PASSED;
        } catch (Throwable e) {
            failure = e;
            status = run.classify(e);
            throw e;
        } finally {
            proceededInto = null;
            restoreActing(outer);
            if (entered != null) {
                entered.close();
            }
            Status ended = status;
            if (ended != null) {
                wrapped = new Result(ended, failure, since(start));
            }
        }
    }

    /** What it wrapped, once it proceeded. */
    @Nullable Result wrapped() {
        return wrapped;
    }
}
