package io.github.pickleflow.platform.runtime;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundFinished;
import io.github.pickleflow.platform.api.AroundStarted;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Lock;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Publisher;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import org.jspecify.annotations.Nullable;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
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
    /** The step running on each thread, for the publishers of the lifetimes they run in. */
    private static final ThreadLocal<@Nullable Acting> ACTING = new ThreadLocal<>();

    private final int defaultParallelism;
    private final Clock clock;
    private final EventListener listener;
    private final ConstraintPool constraints;
    private final Thread caller = Thread.currentThread();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    /** The threads waiting for a semaphore, interrupted on cancellation; guarded by itself. */
    private final Set<Thread> waiting = new HashSet<>();
    /** What was handed to the run to close when it ends, each once; guarded by itself. */
    private final Set<AutoCloseable> runEnd = Collections.newSetFromMap(new IdentityHashMap<>());
    /** The lifetime given to {@link #run}, closed by the caller when the run ends. */
    private @Nullable Lifetime runLifetime;

    EngineRun(int defaultParallelism, Clock clock, EventListener listener, ConstraintPool constraints) {
        this.defaultParallelism = defaultParallelism;
        this.clock = clock;
        this.listener = listener;
        this.constraints = constraints;
    }

    Result run(Node root, Lifetime lifetime) {
        runLifetime = lifetime;
        try {
            return runNode(root, lifetime, Hold.NONE);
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
    private Result runNode(Node node, Lifetime parent, Hold hold) {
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
            AtomicBoolean attempted = new AtomicBoolean();
            AtomicReference<@Nullable Result> last = new AtomicReference<>();
            AtomicBoolean attemptCancelled = new AtomicBoolean();
            AtomicBoolean open = new AtomicBoolean(true);
            Throwable failure = null;
            try {
                runPolicy(node, parent, childrenHold, 0, attempted, last, attemptCancelled, open);
            } catch (VirtualMachineError e) {
                throw e;
            } catch (Throwable e) {
                failure = e;
            }
            if (!attempted.get()) {
                skipChildren(node);
            }
            Result result = outcome(failure, last.get(), attemptCancelled.get(), start);
            open.set(false);
            publish(new Completed(node, result, clock.instant()));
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

    private void runPolicy(Node node, Lifetime parent, Hold childrenHold, int index, AtomicBoolean attempted,
                           AtomicReference<@Nullable Result> last, AtomicBoolean attemptCancelled, AtomicBoolean open)
            throws Throwable {
        List<Policy> policies = node.policies();
        if (index < policies.size()) {
            policies.get(index).middleware().execute(new PolicyExecution(node, parent, childrenHold, index, attempted,
                    last, attemptCancelled, open));
            return;
        }
        if (cancelled()) {
            attemptCancelled.set(true);
            return; // no further attempt starts
        }
        attempted.set(true);
        Result result = runAttempt(node, parent, childrenHold);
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
        private final Hold childrenHold;
        private final int index;
        private final AtomicBoolean attempted;
        private final AtomicReference<@Nullable Result> last;
        private final AtomicBoolean attemptCancelled;
        /** Whether the node has yet to complete. */
        private final AtomicBoolean open;

        PolicyExecution(Node node, Lifetime parent, Hold childrenHold, int index, AtomicBoolean attempted,
                        AtomicReference<@Nullable Result> last, AtomicBoolean attemptCancelled, AtomicBoolean open) {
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
            handToRunEnd(resource);
        }

        @Override
        public void publish(String type, Map<String, Value> data, @Nullable Content content) {
            publishOf(node, open, type, data, content);
        }

        @Override
        public void proceed() throws Throwable {
            runPolicy(node, parent, childrenHold, index + 1, attempted, last, attemptCancelled, open);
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

    // ------------------------------------------------------------------------------------------------
    // An attempt: Started, lifetime, arounds, body, Finished
    // ------------------------------------------------------------------------------------------------

    @SuppressWarnings("try") // active.enter() binds the active lifetime on the current thread
    private Result runAttempt(Node node, Lifetime parent, Hold childrenHold) {
        publish(new Started(node, clock.instant()));
        long start = System.nanoTime();
        AtomicBoolean bodyRan = new AtomicBoolean();
        AtomicBoolean open = new AtomicBoolean(true);
        Throwable failure = null;
        Lifetime opened = null;
        try {
            String scope = node.descriptor().scope();
            if (scope != null) {
                opened = parent.open(scope);
                opened.addInstance(Publisher.class, new LifetimePublisher(node, open, opened));
            }
            Lifetime active = opened != null ? opened : parent;
            try (Lifetime.Scope ignored = active.enter()) {
                runAround(node, active, childrenHold, 0, bodyRan, open);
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
        open.set(false);
        publish(new Finished(node, result, clock.instant()));
        return result;
    }

    private void runAround(Node node, Lifetime lifetime, Hold childrenHold, int index, AtomicBoolean bodyRan,
                           AtomicBoolean open) throws Throwable {
        List<Around> arounds = node.arounds();
        if (index < arounds.size()) {
            Around around = arounds.get(index);
            publish(new AroundStarted(node, around, clock.instant()));
            long start = System.nanoTime();
            Throwable failure = null;
            try {
                around.middleware().execute(new AroundExecution(node, lifetime, childrenHold, index, bodyRan, open));
            } catch (Throwable e) {
                failure = e;
                throw e;
            } finally {
                Status status = failure == null ? Status.PASSED
                        : failure instanceof PendingException ? Status.PENDING : Status.FAILED;
                publish(new AroundFinished(node, around, new Result(status, failure, since(start)), clock.instant()));
            }
            return;
        }
        bodyRan.set(true);
        switch (node) {
            case Leaf leaf -> act(leaf, lifetime, open);
            case Container container -> runChildren(container, lifetime, childrenHold);
        }
    }

    /** The run of a node as one of its arounds sees it: one attempt, proceeding at most once. */
    private final class AroundExecution implements Execution {
        private final Node node;
        private final Lifetime lifetime;
        private final Hold childrenHold;
        private final int index;
        private final AtomicBoolean bodyRan;
        /** Whether the attempt has yet to finish. */
        private final AtomicBoolean open;
        private final AtomicBoolean proceeded = new AtomicBoolean();
        private volatile @Nullable Status status;
        private volatile @Nullable Throwable failure;

        AroundExecution(Node node, Lifetime lifetime, Hold childrenHold, int index, AtomicBoolean bodyRan,
                        AtomicBoolean open) {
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
            handToRunEnd(resource);
        }

        @Override
        public void publish(String type, Map<String, Value> data, @Nullable Content content) {
            publishOf(node, open, type, data, content);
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
            try {
                if (override != lifetime) {
                    override.addInstance(Publisher.class, new LifetimePublisher(node, open, override));
                }
                entered = override == lifetime ? null : override.enter();
                runAround(node, override, childrenHold, index + 1, bodyRan, open);
                status = Status.PASSED;
            } catch (PendingException e) {
                failure = e;
                status = Status.PENDING;
                throw e;
            } catch (Throwable e) {
                failure = e;
                status = Status.FAILED;
                throw e;
            } finally {
                if (entered != null) {
                    entered.close();
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Children: one after another or side by side, STOP or CONTINUE
    // ------------------------------------------------------------------------------------------------

    private void runChildren(Container container, Lifetime lifetime, Hold hold) throws Throwable {
        boolean stop = container.onChildFailure() == OnChildFailure.STOP;
        ChildFailures failures = new ChildFailures();
        int limit = hold == Hold.EXCLUSIVE ? 1 : container.parallelism() == 0 ? defaultParallelism : container.parallelism();
        if (limit == 1) {
            for (Node child : container.children()) {
                if (stop && failures.any()) {
                    skip(child);
                } else {
                    failures.record(runNode(child, lifetime, hold));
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
                            failures.record(runNode(child, lifetime, hold));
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

    /**
     * Fails a node whose run threw past its own handling, on a thread of its own where nothing else would see it,
     * publishing its {@link Completed} so that listeners count it. Publishing may fail as well, the throwable possibly
     * coming from there: it is then logged.
     */
    private Result escaped(Node node, Throwable failure) {
        Result failed = new Result(Status.FAILED, failure, Duration.ZERO);
        try {
            publish(new Completed(node, failed, clock.instant()));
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
        publish(new Completed(node, skipped, clock.instant()));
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

    /** Hands {@code resource} to the run lifetime's closing, once however often it is handed over. */
    private void handToRunEnd(AutoCloseable resource) {
        Objects.requireNonNull(resource, "resource");
        Lifetime run = Objects.requireNonNull(runLifetime, "the run lifetime");
        synchronized (runEnd) {
            if (!runEnd.add(resource)) {
                return;
            }
        }
        run.onClose(resource);
    }

    /** Runs what {@code leaf} does, telling what glue publishes in {@code lifetime} on this thread of it. */
    private static void act(Leaf leaf, Lifetime lifetime, AtomicBoolean open) throws Throwable {
        Acting outer = ACTING.get();
        ACTING.set(new Acting(leaf, open, lifetime));
        try {
            leaf.action().run(lifetime);
        } finally {
            if (outer == null) {
                ACTING.remove();
            } else {
                ACTING.set(outer);
            }
        }
    }

    /** A step running on a thread: what it is, whether its attempt is open, and the lifetime it runs in. */
    private record Acting(Node node, AtomicBoolean open, Lifetime lifetime) {

        @SuppressWarnings("ReferenceEquality") // the step runs in this very lifetime
        boolean isIn(Lifetime candidate) {
            return lifetime == candidate;
        }
    }

    /**
     * The publisher the engine adds to a lifetime: of the step running in the lifetime on the calling thread, else of
     * the node that opened it, while their attempt is open.
     */
    private final class LifetimePublisher implements Publisher {
        private final Node node;
        private final AtomicBoolean open;
        private final Lifetime lifetime;

        LifetimePublisher(Node node, AtomicBoolean open, Lifetime lifetime) {
            this.node = node;
            this.open = open;
            this.lifetime = lifetime;
        }

        @Override
        public void publish(String type, Map<String, Value> data, @Nullable Content content) {
            Acting acting = ACTING.get();
            if (acting != null && acting.isIn(lifetime)) {
                publishOf(acting.node(), acting.open(), type, data, content);
            } else {
                publishOf(node, open, type, data, content);
            }
        }
    }

    /** Publishes what a middleware of {@code node} tells of while it is {@code open}. */
    private void publishOf(Node node, AtomicBoolean open, String type, Map<String, Value> data,
                           @Nullable Content content) {
        Published event = new Published(node, type, data, content, clock.instant());
        if (!open.get()) {
            throw new IllegalStateException("cannot publish " + type + ": what '" + node.descriptor().id()
                    + "' ran is over");
        }
        publish(event);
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
