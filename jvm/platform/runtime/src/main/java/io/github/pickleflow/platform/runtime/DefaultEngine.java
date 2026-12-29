package io.github.pickleflow.platform.runtime;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Engine;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Permit;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.runtime.internal.ConstraintPool;
import io.github.pickleflow.platform.runtime.internal.EngineRun;

import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runs execution trees as {@link Node} and {@link Engine#run} describe them, children side by side on virtual threads.
 *
 * <pre>{@code
 * Engine engine = new DefaultEngine();
 * Result result = engine.run(root, runLifetime, listener);
 * }</pre>
 *
 * <p>An engine holds no state between runs and may run several trees at once; the locks and permits of one run are
 * its own.</p>
 */
public final class DefaultEngine implements Engine {

    private final int defaultParallelism;
    private final Clock clock;
    private final List<FailureClassifier> classifiers;

    /**
     * An engine running as many children at once, where a container leaves it to the runtime, as there are processors.
     */
    public DefaultEngine() {
        this(Runtime.getRuntime().availableProcessors(), Clock.systemUTC());
    }

    /**
     * @param defaultParallelism how many children run at once where a container leaves it to the runtime
     *                           ({@link Container#parallelism()} {@code 0}); positive
     * @param clock              stamps the events
     * @throws IllegalArgumentException if {@code defaultParallelism} is not positive
     */
    public DefaultEngine(int defaultParallelism, Clock clock) {
        this(defaultParallelism, clock, List.of());
    }

    /**
     * @param defaultParallelism how many children run at once where a container leaves it to the runtime
     *                           ({@link Container#parallelism()} {@code 0}); positive
     * @param clock              stamps the events
     * @param classifiers        what failures mean, asked in order (see {@link FailureClassifier})
     * @throws IllegalArgumentException if {@code defaultParallelism} is not positive
     */
    public DefaultEngine(int defaultParallelism, Clock clock, List<FailureClassifier> classifiers) {
        if (defaultParallelism < 1) {
            throw new IllegalArgumentException("defaultParallelism must be positive: " + defaultParallelism);
        }
        this.defaultParallelism = defaultParallelism;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.classifiers = List.copyOf(classifiers);
    }

    @Override
    public Result run(Node root, Lifetime lifetime, EventListener listener) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(lifetime, "lifetime");
        Objects.requireNonNull(listener, "listener");
        Map<String, Integer> pools = new HashMap<>();
        check(root, new HashSet<>(), pools);
        return new EngineRun(defaultParallelism, clock, classifiers, listener, new ConstraintPool(pools)).run(root, lifetime);
    }

    /**
     * Checks that ids are unique and that every permit of a pool declares the pool's size, collecting the sizes.
     */
    private static void check(Node node, Set<String> ids, Map<String, Integer> pools) {
        String id = node.descriptor().id();
        if (!ids.add(id)) {
            throw new IllegalArgumentException("two nodes have the id '" + id + "'");
        }
        for (Constraint constraint : node.constraints()) {
            if (constraint instanceof Permit permit) {
                Integer size = pools.putIfAbsent(permit.pool(), permit.size());
                if (size != null && size != permit.size()) {
                    throw new IllegalArgumentException("pool '" + permit.pool() + "' is declared with " + size
                            + " and with " + permit.size() + " permits");
                }
            }
        }
        switch (node) {
            case Container container -> {
                for (Node child : container.children()) {
                    check(child, ids, pools);
                }
            }
            case Leaf ignored -> {
                // a leaf has no children
            }
        }
    }
}
