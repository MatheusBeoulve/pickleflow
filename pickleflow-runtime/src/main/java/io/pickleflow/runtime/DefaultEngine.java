package io.pickleflow.runtime;

import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Constraint;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Engine;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.Permit;
import io.pickleflow.platform.api.Result;

import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runs execution trees as {@link Node} and {@link Engine#run} describe them, children side by side on virtual threads.
 *
 * <pre>{@code
 * Engine engine = new DefaultEngine(resolvers);
 * Result result = engine.run(root, runLifetime, listener);
 * }</pre>
 *
 * <p>An engine holds no state between runs and may run several trees at once; the locks and permits of one run are
 * its own.</p>
 */
public final class DefaultEngine implements Engine {

    private final ResolverFactory resolvers;
    private final int defaultParallelism;
    private final Clock clock;

    /**
     * An engine running as many children at once, where a container leaves it to the runtime, as there are processors.
     *
     * @param resolvers makes the resolver added to each lifetime a node opens
     */
    public DefaultEngine(ResolverFactory resolvers) {
        this(resolvers, Runtime.getRuntime().availableProcessors(), Clock.systemUTC());
    }

    /**
     * @param resolvers          makes the resolver added to each lifetime a node opens
     * @param defaultParallelism how many children run at once where a container leaves it to the runtime
     *                           ({@link Container#parallelism()} {@code 0}); positive
     * @param clock              stamps the events
     * @throws IllegalArgumentException if {@code defaultParallelism} is not positive
     */
    public DefaultEngine(ResolverFactory resolvers, int defaultParallelism, Clock clock) {
        this.resolvers = Objects.requireNonNull(resolvers, "resolvers");
        if (defaultParallelism < 1) {
            throw new IllegalArgumentException("defaultParallelism must be positive: " + defaultParallelism);
        }
        this.defaultParallelism = defaultParallelism;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Result run(Node root, Lifetime lifetime, EventListener listener) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(lifetime, "lifetime");
        Objects.requireNonNull(listener, "listener");
        Map<String, Integer> pools = new HashMap<>();
        IdentityHashMap<Node, Node> parents = new IdentityHashMap<>();
        check(root, new HashSet<>(), pools, parents);
        return new EngineRun(resolvers, defaultParallelism, clock, listener, new ConstraintPool(pools), parents)
                .run(root, lifetime);
    }

    /**
     * Checks that ids are unique and that every permit of a pool declares the pool's size, collecting the sizes and
     * each node's parent.
     */
    private static void check(Node node, Set<String> ids, Map<String, Integer> pools,
                              IdentityHashMap<Node, Node> parents) {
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
                    parents.put(child, container);
                    check(child, ids, pools, parents);
                }
            }
            case Leaf ignored -> {
                // a leaf has no children
            }
        }
    }
}
