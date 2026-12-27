package io.github.pickleflow.platform.runtime;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundFinished;
import io.github.pickleflow.platform.api.AroundStarted;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Constraint;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.FailureClassifier;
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
    private final List<FailureClassifier> classifiers;
    /** What a failure was classified as when a classifier threw on it, so it is suppressed once; guarded by itself. */
    private final IdentityHashMap<Throwable, Status> classified = new IdentityHashMap<>();
    private volatile boolean anyClassifierFailed;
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

    EngineRun(int defaultParallelism, Clock clock, List<FailureClassifier> classifiers, EventListener listener,
              ConstraintPool constraints) {
        this.defaultParallelism = defaultParallelism;
        this.clock = clock;
        this.classifiers = classifiers;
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
    private Result outcome(@Nullable Throwable failure, @Nullable Result last, boolean attemptCancelled, long start) {
        Duration took = since(start);
        if (failure != null) {
            return new Result(classify(failure), failure, took);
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
            publishOf(node, open, -1, type, data, content);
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
                opened.addInstance(Descriptor.class, node.descriptor());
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
        Status status = failure == null ? (bodyRan.get() ? Status.PASSED : Status.SKIPPED) : classify(failure);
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
            publish(new AroundStarted(node, around, index, clock.instant()));
            long start = System.nanoTime();
            Throwable failure = null;
            AroundExecution execution = new AroundExecution(node, lifetime, childrenHold, index, bodyRan, open);
            Acting outer = ACTING.get();
            ACTING.set(new Acting(node, open, lifetime, index));
            try {
                around.middleware().execute(execution);
            } catch (Throwable e) {
                failure = e;
                throw e;
            } finally {
                restoreActing(outer);
                Status status = failure == null ? Status.PASSED : classify(failure);
                publish(new AroundFinished(node, around, index, new Result(status, failure, since(start)),
                        clock.instant(), execution.wrapped()));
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
        private volatile @Nullable Result wrapped;
        private volatile @Nullable Lifetime proceededInto;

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
            Lifetime into = proceededInto;
            if (into != null) {
                Acting acting = ACTING.get();
                if (acting != null && acting.isIn(into)) {
                    publishOf(acting.node(), acting.open(), acting.around(), type, data, content);
                    return;
                }
                publishOf(node, open, -1, type, data, content);
                return;
            }
            publishOf(node, open, index, type, data, content);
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
            Acting outer = ACTING.get();
            long start = System.nanoTime();
            try {
                if (override != lifetime) {
                    override.addInstance(Publisher.class, new LifetimePublisher(node, open, override));
                    override.addInstance(Descriptor.class, node.descriptor());
                }
                entered = override == lifetime ? null : override.enter();
                ACTING.set(new Acting(node, open, override, -1));
                proceededInto = override;
                runAround(node, override, childrenHold, index + 1, bodyRan, open);
                status = Status.PASSED;
            } catch (Throwable e) {
                failure = e;
                status = classify(e);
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

    /**
     * The children of a container that failed, are pending, or were skipped by what they threw, in the order they
     * ended.
     */
    private static final class ChildFailures {
        private @Nullable Throwable firstFailed;
        private @Nullable Throwable firstPending;
        private @Nullable Throwable firstSkipped;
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
            } else if (result.status() == Status.SKIPPED) {
                // a skip tells of no failure, to be suppressed in another: only the first one is kept
                if (firstSkipped == null) {
                    firstSkipped = failure;
                }
            } else {
                others.add(failure);
            }
        }

        synchronized boolean any() {
            return firstFailed != null || firstPending != null || firstSkipped != null;
        }

        /**
         * Throws the first failure, else the first pending, with the others suppressed in it, else what skipped the
         * first child skipped by what it threw.
         */
        synchronized void rethrow() throws Throwable {
            Throwable thrown = firstFailed != null ? firstFailed : firstPending;
            if (thrown == null) {
                if (firstSkipped != null) {
                    throw firstSkipped;
                }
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

    /**
     * What {@code failure} ends a node, or an around, as: {@link Status#PENDING} for a {@link PendingException}, else
     * the first classifier's answer, else {@link Status#FAILED}. A classifier that throws leaves the failure failed,
     * with what it threw suppressed in it; only such a failure is remembered so it is suppressed once.
     */
    private Status classify(Throwable failure) {
        if (failure instanceof PendingException) {
            return Status.PENDING;
        }
        if (classifiers.isEmpty()) {
            return Status.FAILED;
        }
        if (anyClassifierFailed) {
            synchronized (classified) {
                Status cached = classified.get(failure);
                if (cached != null) {
                    return cached;
                }
            }
        }
        for (FailureClassifier classifier : classifiers) {
            Status status;
            try {
                status = classifier.classify(failure);
            } catch (VirtualMachineError e) {
                throw e;
            } catch (Throwable e) {
                suppress(failure, e);
                synchronized (classified) {
                    classified.put(failure, Status.FAILED);
                    anyClassifierFailed = true;
                }
                return Status.FAILED;
            }
            if (status != null) {
                return status == Status.PENDING || status == Status.SKIPPED ? status : Status.FAILED;
            }
        }
        return Status.FAILED;
    }

    /**
     * Completes a node that never started, and the nodes in it, {@link Status#SKIPPED} with no attempt.
     */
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
        ACTING.set(new Acting(leaf, open, lifetime, -1));
        try {
            leaf.action().run(lifetime);
        } finally {
            restoreActing(outer);
        }
    }

    private static void restoreActing(@Nullable Acting outer) {
        if (outer == null) {
            ACTING.remove();
        } else {
            ACTING.set(outer);
        }
    }

    /** What is running on a thread: the node, whether its attempt is open, its lifetime, and its around index or -1. */
    private record Acting(Node node, AtomicBoolean open, Lifetime lifetime, int around) {

        @SuppressWarnings("ReferenceEquality") // the node or around runs in this very lifetime
        boolean isIn(Lifetime candidate) {
            return lifetime == candidate;
        }
    }

    /**
     * The publisher the engine adds to a lifetime: of the step or around running in the lifetime on the calling
     * thread, else of the node that opened it, while their attempt is open.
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
                publishOf(acting.node(), acting.open(), acting.around(), type, data, content);
            } else {
                publishOf(node, open, -1, type, data, content);
            }
        }
    }

    /** Publishes what a middleware of {@code node} tells of while it is {@code open}. */
    private void publishOf(Node node, AtomicBoolean open, int around, String type, Map<String, Value> data,
                           @Nullable Content content) {
        Published event = new Published(node, around, type, data, content, clock.instant());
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
