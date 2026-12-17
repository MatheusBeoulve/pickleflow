package io.pickleflow.runtime;

import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Constraint;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.Execution;
import io.pickleflow.platform.api.Finished;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One run of a tree by {@link DefaultEngine}.
 *
 * <p>Cancellation: the run is cancelled once the thread that started it is interrupted. From then on no node starts
 * (each completes {@link Status#SKIPPED}), threads waiting for a lock, permit or parallelism slot stop waiting, and
 * nodes already running finish. The interrupt flag of the calling thread is set again before the run returns.</p>
 */
final class EngineRun {

    private static final System.Logger LOG = System.getLogger(DefaultEngine.class.getName());

    private final ResolverFactory resolvers;
    private final int defaultParallelism;
    private final Clock clock;
    private final EventListener listener;
    private final ConstraintPool constraints;
    /** Each node's parent, by identity; the root has none. */
    private final IdentityHashMap<Node, Node> parents;
    private final Thread caller = Thread.currentThread();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    /** The threads waiting for a semaphore, interrupted on cancellation; guarded by itself. */
    private final Set<Thread> waiting = new HashSet<>();

    EngineRun(ResolverFactory resolvers, int defaultParallelism, Clock clock, EventListener listener,
              ConstraintPool constraints, IdentityHashMap<Node, Node> parents) {
        this.resolvers = resolvers;
        this.defaultParallelism = defaultParallelism;
        this.clock = clock;
        this.listener = listener;
        this.constraints = constraints;
        this.parents = parents;
    }

    Result run(Node root, Lifetime lifetime) {
        try {
            return runNode(root, lifetime, null, Hold.NONE);
        } finally {
            if (cancelled.get()) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // A node: constraints, policies, Completed
    // ------------------------------------------------------------------------------------------------

    /** What an ancestor of a node holds for it: the constraints of the ancestor's subtree, the node's included. */
    enum Hold {
        /** Nothing: the node takes its own subtree's constraints. */
        NONE,
        /** Read locks only: the node takes none, and children may run side by side, readers sharing them. */
        SHARED,
        /** A write lock or a permit: the node takes none, and children run one at a time, as their holder does. */
        EXCLUSIVE;

        /** What the children of a node holding {@code taken} hold, when nothing above it held anything. */
        static Hold of(List<Constraint> taken) {
            if (taken.isEmpty()) {
                return NONE;
            }
            boolean readsOnly = taken.stream()
                    .allMatch(constraint -> constraint instanceof Lock lock && lock.access() == Lock.Access.READ);
            return readsOnly ? SHARED : EXCLUSIVE;
        }
    }

    /**
     * Runs {@code node} in {@code parent}, publishing its events.
     *
     * @param hold what an ancestor holds for it: when anything, the node takes no constraint of its own
     * @return how it ended after its policies
     */
    private Result runNode(Node node, Lifetime parent, @Nullable Resolver parentResolver, Hold hold) {
        if (cancelled()) {
            return skip(node);
        }
        List<Constraint> take = hold != Hold.NONE || node.constraints().isEmpty() ? List.of()
                : ConstraintPool.subtree(node);
        ConstraintPool.Held held = constraints.take(take, this::await);
        if (held == null) {
            return skip(node);
        }
        // the node's time starts once it holds its constraints: waiting for a resource is not its own time
        long start = System.nanoTime();
        try {
            Hold childrenHold = hold != Hold.NONE ? hold : Hold.of(take);
            AtomicInteger attempts = new AtomicInteger();
            AtomicReference<@Nullable Result> last = new AtomicReference<>();
            AtomicBoolean attemptCancelled = new AtomicBoolean();
            Throwable failure = null;
            try {
                runPolicy(node, parent, parentResolver, childrenHold, 0, attempts, last, attemptCancelled);
            } catch (VirtualMachineError e) {
                throw e;
            } catch (Throwable e) {
                failure = e;
            }
            if (attempts.get() == 0) {
                skipChildren(node);
            }
            Result result = outcome(failure, last.get(), attemptCancelled.get(), start);
            publish(new Completed(node, attempts.get(), result, clock.instant()));
            return result;
        } finally {
            held.release();
        }
    }

    /** How a node ends after its policies (see {@link Node}). */
    private static Result outcome(@Nullable Throwable failure, @Nullable Result last, boolean attemptCancelled,
                                  long start) {
        Duration took = since(start);
        if (failure != null) {
            return new Result(failure instanceof PendingException ? Status.PENDING : Status.FAILED, failure, took);
        }
        if (last == null) {
            return new Result(Status.SKIPPED, null, took);
        }
        if (attemptCancelled && last.failure() != null) {
            return new Result(last.status(), last.failure(), took);
        }
        return new Result(last.status() == Status.SKIPPED ? Status.SKIPPED : Status.PASSED, null, took);
    }

    private void runPolicy(Node node, Lifetime parent, @Nullable Resolver parentResolver, Hold childrenHold,
                           int index, AtomicInteger attempts, AtomicReference<@Nullable Result> last,
                           AtomicBoolean attemptCancelled) throws Throwable {
        List<Middleware> policies = node.policies();
        if (index < policies.size()) {
            policies.get(index).execute(new PolicyExecution(node, parent, parentResolver, childrenHold, index,
                    attempts, last, attemptCancelled));
            return;
        }
        if (cancelled()) {
            attemptCancelled.set(true);
            return; // no further attempt starts
        }
        Result result = runAttempt(node, parent, parentResolver, childrenHold, attempts.incrementAndGet());
        last.set(result);
        Throwable failure = result.failure();
        if (failure != null) {
            throw failure;
        }
    }

    /** The run of a node as one of its policies sees it. */
    private final class PolicyExecution implements Execution {
        private final Node node;
        private final Lifetime parent;
        private final @Nullable Resolver parentResolver;
        private final Hold childrenHold;
        private final int index;
        private final AtomicInteger attempts;
        private final AtomicReference<@Nullable Result> last;
        private final AtomicBoolean attemptCancelled;

        PolicyExecution(Node node, Lifetime parent, @Nullable Resolver parentResolver, Hold childrenHold,
                        int index, AtomicInteger attempts, AtomicReference<@Nullable Result> last,
                        AtomicBoolean attemptCancelled) {
            this.node = node;
            this.parent = parent;
            this.parentResolver = parentResolver;
            this.childrenHold = childrenHold;
            this.index = index;
            this.attempts = attempts;
            this.last = last;
            this.attemptCancelled = attemptCancelled;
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
        public int attempt() {
            return attempts.get() + 1;
        }

        @Override
        public @Nullable Resolver resolver() {
            if (parentResolver == null) {
                return null;
            }
            return resolvers.resolver(path(node), parentResolver, parent);
        }

        @Override
        public void proceed() throws Throwable {
            runPolicy(node, parent, parentResolver, childrenHold, index + 1, attempts, last, attemptCancelled);
        }
    }

    // ------------------------------------------------------------------------------------------------
    // An attempt: Started, lifetime, arounds, body, Finished
    // ------------------------------------------------------------------------------------------------

    @SuppressWarnings("try") // active.enter() binds the active lifetime on the current thread
    private Result runAttempt(Node node, Lifetime parent, @Nullable Resolver parentResolver, Hold childrenHold,
                              int attempt) {
        publish(new Started(node, attempt, clock.instant()));
        long start = System.nanoTime();
        AtomicBoolean bodyRan = new AtomicBoolean();
        Throwable failure = null;
        Lifetime opened = null;
        Resolver currentResolver = parentResolver;
        try {
            String scope = node.descriptor().scope();
            if (scope != null) {
                opened = parent.open(scope);
                currentResolver = resolvers.resolver(path(node), parentResolver, opened);
                opened.addInstance(Resolver.class, currentResolver);
            }
            Lifetime active = opened != null ? opened : parent;
            try (Lifetime.Scope ignored = active.enter()) {
                runAround(node, active, currentResolver, childrenHold, attempt, 0, bodyRan);
            }
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable e) {
            failure = e;
        }
        if (opened != null) {
            try {
                opened.close();
            } catch (VirtualMachineError e) {
                throw e;
            } catch (Throwable e) {
                if (failure == null) {
                    failure = e;
                } else {
                    suppress(failure, e);
                }
            }
        }
        if (!bodyRan.get()) {
            skipChildren(node);
        }
        Status status = failure == null ? (bodyRan.get() ? Status.PASSED : Status.SKIPPED)
                : failure instanceof PendingException ? Status.PENDING : Status.FAILED;
        Result result = new Result(status, failure, since(start));
        publish(new Finished(node, attempt, result, clock.instant()));
        return result;
    }

    private void runAround(Node node, Lifetime lifetime, @Nullable Resolver resolver, Hold childrenHold,
                           int attempt, int index, AtomicBoolean bodyRan) throws Throwable {
        List<Middleware> arounds = node.arounds();
        if (index < arounds.size()) {
            arounds.get(index).execute(
                    new AroundExecution(node, lifetime, resolver, childrenHold, attempt, index, bodyRan));
            return;
        }
        bodyRan.set(true);
        switch (node) {
            case Leaf leaf -> leaf.action().run(lifetime);
            case Container container -> runChildren(container, lifetime, resolver, childrenHold);
        }
    }

    /** The run of a node as one of its arounds sees it: one attempt, proceeding at most once. */
    private final class AroundExecution implements Execution {
        private final Node node;
        private final Lifetime lifetime;
        private final @Nullable Resolver resolver;
        private final Hold childrenHold;
        private final int attempt;
        private final int index;
        private final AtomicBoolean bodyRan;
        private final AtomicBoolean proceeded = new AtomicBoolean();
        private volatile @Nullable Status status;

        AroundExecution(Node node, Lifetime lifetime, @Nullable Resolver resolver, Hold childrenHold, int attempt,
                        int index, AtomicBoolean bodyRan) {
            this.node = node;
            this.lifetime = lifetime;
            this.resolver = resolver;
            this.childrenHold = childrenHold;
            this.attempt = attempt;
            this.index = index;
            this.bodyRan = bodyRan;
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
        public int attempt() {
            return attempt;
        }

        @Override
        public @Nullable Resolver resolver() {
            return resolver;
        }

        @Override
        public @Nullable Status status() {
            return status;
        }

        @Override
        public void proceed() throws Throwable {
            if (!proceeded.compareAndSet(false, true)) {
                throw new IllegalStateException("an around of '" + node.descriptor().id() + "' proceeded twice");
            }
            try {
                runAround(node, lifetime, resolver, childrenHold, attempt, index + 1, bodyRan);
                status = Status.PASSED;
            } catch (PendingException e) {
                status = Status.PENDING;
                throw e;
            } catch (Throwable e) {
                status = Status.FAILED;
                throw e;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Children: one after another or side by side, STOP or CONTINUE
    // ------------------------------------------------------------------------------------------------

    private void runChildren(Container container, Lifetime lifetime, @Nullable Resolver resolver,
                             Hold hold) throws Throwable {
        boolean stop = container.onChildFailure() == OnChildFailure.STOP;
        ChildFailures failures = new ChildFailures();
        int limit = hold == Hold.EXCLUSIVE ? 1 : container.parallelism() == 0 ? defaultParallelism : container.parallelism();
        if (limit == 1) {
            for (Node child : container.children()) {
                if (stop && failures.any()) {
                    skip(child);
                } else {
                    failures.record(runNode(child, lifetime, resolver, hold));
                }
            }
        } else {
            Semaphore slots = new Semaphore(limit, true);
            AtomicReference<@Nullable VirtualMachineError> fatal = new AtomicReference<>();
            List<Thread> threads = new ArrayList<>();
            for (Node child : container.children()) {
                if (!await(slots, 1)) {
                    skip(child);
                } else if ((stop && failures.any()) || cancelled()) {
                    slots.release();
                    skip(child);
                } else {
                    threads.add(Thread.ofVirtual().name("pickleflow-" + child.descriptor().id()).start(() -> {
                        try {
                            failures.record(runNode(child, lifetime, resolver, hold));
                        } catch (VirtualMachineError e) {
                            fatal.compareAndSet(null, e);
                        } catch (Throwable e) {
                            // a defect of the engine's own, not of the node: still the child fails, visibly
                            failures.record(escaped(child, e));
                        } finally {
                            slots.release();
                        }
                    }));
                }
            }
            joinAll(threads);
            VirtualMachineError error = fatal.get();
            if (error != null) {
                throw error;
            }
        }
        if (stop) {
            failures.rethrow();
        }
    }

    /** The children of a container that failed or are pending, in the order they ended. */
    private static final class ChildFailures {
        private @Nullable Throwable firstFailed;
        private @Nullable Throwable firstPending;
        private final List<Throwable> others = new ArrayList<>();

        synchronized void record(Result result) {
            Throwable failure = result.failure();
            if (failure == null) {
                return;
            }
            if (result.status() == Status.FAILED && firstFailed == null) {
                firstFailed = failure;
            } else if (result.status() == Status.PENDING && firstPending == null) {
                firstPending = failure;
            } else {
                others.add(failure);
            }
        }

        synchronized boolean any() {
            return firstFailed != null || firstPending != null;
        }

        /** Throws the first failure, else the first pending, with the others suppressed in it. */
        synchronized void rethrow() throws Throwable {
            Throwable thrown = firstFailed != null ? firstFailed : firstPending;
            if (thrown == null) {
                return;
            }
            if (firstFailed != null && firstPending != null) {
                suppress(thrown, firstPending);
            }
            for (Throwable other : others) {
                suppress(thrown, other);
            }
            throw thrown;
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Skipping, waiting, cancelling, publishing
    // ------------------------------------------------------------------------------------------------

    /** The nodes from the root to {@code node}, {@code node} last. */
    private List<Node> path(Node node) {
        List<Node> path = new ArrayList<>();
        for (Node at = node; at != null; at = parents.get(at)) {
            path.add(at);
        }
        Collections.reverse(path);
        return Collections.unmodifiableList(path);
    }

    /**
     * Fails a node whose run threw past its own handling, on a thread of its own where nothing else would see it,
     * publishing its {@link Completed} so that listeners count it. Publishing may fail as well, the throwable possibly
     * coming from there: it is then logged.
     */
    private Result escaped(Node node, Throwable failure) {
        Result failed = new Result(Status.FAILED, failure, Duration.ZERO);
        try {
            publish(new Completed(node, 0, failed, clock.instant()));
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable e) {
            suppress(failure, e);
            LOG.log(System.Logger.Level.ERROR, "Node '" + node.descriptor().id() + "' failed unreported", failure);
        }
        return failed;
    }

    /** Completes a node that never started, and the nodes in it, {@link Status#SKIPPED} with no attempt. */
    private Result skip(Node node) {
        skipChildren(node);
        Result skipped = new Result(Status.SKIPPED, null, Duration.ZERO);
        publish(new Completed(node, 0, skipped, clock.instant()));
        return skipped;
    }

    private void skipChildren(Node node) {
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                skip(child);
            }
        }
    }

    /** Whether the run is cancelled, cancelling it if the calling thread was interrupted. */
    private boolean cancelled() {
        if (!cancelled.get() && caller.isInterrupted()) {
            cancel();
        }
        return cancelled.get();
    }

    private void cancel() {
        cancelled.set(true);
        synchronized (waiting) {
            for (Thread thread : waiting) {
                thread.interrupt();
            }
        }
    }

    /** Takes {@code permits} of {@code semaphore}, unless the run is or gets cancelled. */
    @SuppressWarnings("ResultOfMethodCallIgnored") // Thread.interrupted() intentionally clears cancel() wake-up flag
    private boolean await(Semaphore semaphore, int permits) {
        Thread current = Thread.currentThread();
        synchronized (waiting) {
            waiting.add(current);
        }
        try {
            if (cancelled()) {
                return false;
            }
            semaphore.acquire(permits);
            if (cancelled()) {
                semaphore.release(permits);
                return false;
            }
            return true;
        } catch (InterruptedException e) {
            if (current == caller) {
                cancel(); // interrupting the calling thread cancels the run
            } else if (!cancelled.get()) {
                current.interrupt(); // a worker's own interrupt does not cancel the run
            }
            return false;
        } finally {
            synchronized (waiting) {
                waiting.remove(current);
                if (current != caller && cancelled.get()) {
                    Thread.interrupted(); // a wake-up from cancel() must not reach the node's own code
                }
            }
        }
    }

    private void joinAll(List<Thread> threads) {
        Thread current = Thread.currentThread();
        boolean workerInterrupted = false;
        for (Thread thread : threads) {
            boolean joined = false;
            while (!joined) {
                try {
                    thread.join();
                    joined = true;
                } catch (InterruptedException e) {
                    if (current == caller) {
                        cancel(); // running nodes finish; the flag is set again when the run returns
                    } else {
                        workerInterrupted = true;
                    }
                }
            }
        }
        if (workerInterrupted) {
            current.interrupt();
        }
    }

    private void publish(Event event) {
        try {
            listener.on(event);
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable e) {
            LOG.log(System.Logger.Level.WARNING, "An event listener failed on " + event, e);
        }
    }

    @SuppressWarnings("ReferenceEquality") // addSuppressed refuses the very same throwable, not an equal one
    private static void suppress(Throwable into, Throwable suppressed) {
        if (into != suppressed) {
            into.addSuppressed(suppressed);
        }
    }

    private static Duration since(long start) {
        return Duration.ofNanos(Math.max(0, System.nanoTime() - start));
    }
}
