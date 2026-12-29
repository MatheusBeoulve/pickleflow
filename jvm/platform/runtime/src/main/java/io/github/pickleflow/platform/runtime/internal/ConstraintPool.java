package io.github.pickleflow.platform.runtime.internal;

import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Permit;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * The locks and permits of one run, as fair semaphores: a lock's has {@value #ALL} permits, a reader taking one and a
 * writer all of them; a pool's has the pool's size. Semaphores belong to no thread, so a node may take and release them
 * on different threads.
 */
public final class ConstraintPool {

    /** The permits of a lock's semaphore: a writer takes them all. */
    static final int ALL = Integer.MAX_VALUE;

    /** Waits for a semaphore's permits, or gives up when the run is cancelled. */
    @FunctionalInterface
    interface Waiter {
        /**
         * @return whether the permits were taken; {@code false} when the run was cancelled while waiting
         */
        boolean await(Semaphore semaphore, int permits);
    }

    /** What a node took, to release once. */
    static final class Held {
        private final List<Semaphore> semaphores;
        private final List<Integer> permits;

        private Held(List<Semaphore> semaphores, List<Integer> permits) {
            this.semaphores = semaphores;
            this.permits = permits;
        }

        void release() {
            for (int i = semaphores.size() - 1; i >= 0; i--) {
                semaphores.get(i).release(permits.get(i));
            }
        }
    }

    private static final Held NOTHING = new Held(List.of(), List.of());

    private final Map<String, Semaphore> locks = new ConcurrentHashMap<>();
    private final Map<String, Semaphore> pools = new ConcurrentHashMap<>();

    /**
     * @param poolSizes the size of each pool the tree names
     */
    public ConstraintPool(Map<String, Integer> poolSizes) {
        poolSizes.forEach((pool, size) -> pools.put(pool, new Semaphore(size, true)));
    }

    /**
     * The constraints of {@code node} and of all its descendants, as one: a lock per resource, writing if any of them
     * writes it, then a permit per pool; each kind ordered by name, the same order for every node.
     */
    public static List<Constraint> subtree(Node node) {
        Map<String, Lock.Access> locks = new TreeMap<>();
        Map<String, Permit> permits = new TreeMap<>();
        collect(node, locks, permits);
        List<Constraint> all = new ArrayList<>(locks.size() + permits.size());
        locks.forEach((resource, access) -> all.add(new Lock(resource, access)));
        all.addAll(permits.values());
        return all;
    }

    private static void collect(Node node, Map<String, Lock.Access> locks, Map<String, Permit> permits) {
        for (Constraint constraint : node.constraints()) {
            switch (constraint) {
                case Lock lock -> locks.merge(lock.resource(), lock.access(),
                        (held, wanted) -> held == Lock.Access.WRITE ? held : wanted);
                case Permit permit -> permits.putIfAbsent(permit.pool(), permit);
            }
        }
        switch (node) {
            case Container container -> {
                for (Node child : container.children()) {
                    collect(child, locks, permits);
                }
            }
            case Leaf ignored -> {
                // a leaf has no children
            }
        }
    }

    /**
     * Takes {@code constraints} in their order, waiting for each.
     *
     * @return what was taken, or {@code null} when the run was cancelled while waiting, nothing then being held
     */
    @Nullable Held take(List<Constraint> constraints, Waiter waiter) {
        if (constraints.isEmpty()) {
            return NOTHING;
        }
        List<Semaphore> taken = new ArrayList<>(constraints.size());
        List<Integer> counts = new ArrayList<>(constraints.size());
        for (Constraint constraint : constraints) {
            Semaphore semaphore = switch (constraint) {
                case Lock lock -> locks.computeIfAbsent(lock.resource(), ignored -> new Semaphore(ALL, true));
                case Permit permit -> Objects.requireNonNull(pools.get(permit.pool()), permit.pool());
            };
            int count = constraint instanceof Lock lock && lock.access() == Lock.Access.WRITE ? ALL : 1;
            if (!waiter.await(semaphore, count)) {
                new Held(taken, counts).release();
                return null;
            }
            taken.add(semaphore);
            counts.add(count);
        }
        return new Held(taken, counts);
    }
}
