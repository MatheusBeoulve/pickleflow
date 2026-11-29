package io.pickleflow.platform;

import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.EventPublisher;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.Node;
import org.jspecify.annotations.Nullable;
import org.opentest4j.TestAbortedException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Default {@link Suite} implementation supporting serial, parallel, and worker-pooled execution alongside ordered
 * suite, worker, and child middlewares.
 */
public final class DefaultSuite implements Suite {

    /** Ordered middleware registration entry. */
    public record OrderedMiddleware(int order, long seq, Middleware middleware) {}

    /** Named child entry inside a {@link DefaultSuite}. */
    public record Entry(String name, Invocation invocation) {}

    private final String name;
    private final int maxConcurrency;
    private final NodeMetadata metadata;
    private final List<OrderedMiddleware> suiteMiddlewares;
    private final List<OrderedMiddleware> workerMiddlewares;
    private final List<OrderedMiddleware> childMiddlewares;
    private final List<Entry> entries;
    private final List<DefaultSuite> executionGroups;

    /**
     * Creates an empty {@link DefaultSuite}.
     *
     * @param name           suite display name
     * @param maxConcurrency worker concurrency ({@code 1} for serial, {@code Integer.MAX_VALUE} for parallel)
     */
    public DefaultSuite(String name, int maxConcurrency) {
        this(name, maxConcurrency, NodeMetadata.custom(maxConcurrency),
                List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private DefaultSuite(
            String name,
            int maxConcurrency,
            NodeMetadata metadata,
            List<OrderedMiddleware> suiteMiddlewares,
            List<OrderedMiddleware> workerMiddlewares,
            List<OrderedMiddleware> childMiddlewares,
            List<Entry> entries,
            List<DefaultSuite> executionGroups) {
        this.name = Objects.requireNonNull(name, "name");
        this.maxConcurrency = maxConcurrency;
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.suiteMiddlewares = suiteMiddlewares.isEmpty() ? List.of() : List.copyOf(suiteMiddlewares);
        this.workerMiddlewares = workerMiddlewares.isEmpty() ? List.of() : List.copyOf(workerMiddlewares);
        this.childMiddlewares = childMiddlewares.isEmpty() ? List.of() : List.copyOf(childMiddlewares);
        this.entries = entries.isEmpty() ? List.of() : List.copyOf(entries);
        this.executionGroups = executionGroups.isEmpty() ? List.of() : List.copyOf(executionGroups);
    }

    @Override
    public String name() {
        return name;
    }

    /**
     * @return immutable structural and source metadata for this node
     */
    public NodeMetadata metadata() {
        return metadata;
    }

    /**
     * Returns a copy of this suite carrying updated {@code metadata}.
     *
     * @param metadata new node metadata
     * @return suite with updated metadata
     */
    public DefaultSuite withMetadata(NodeMetadata metadata) {
        return new DefaultSuite(name, maxConcurrency, Objects.requireNonNull(metadata, "metadata"),
                suiteMiddlewares, workerMiddlewares, childMiddlewares, entries, executionGroups);
    }

    /**
     * @return optional execution-group suites overriding direct {@link #entries()} scheduling while preserving the
     *         logical tree in {@link #entries()}
     */
    public List<DefaultSuite> executionGroups() {
        return executionGroups;
    }

    /**
     * Returns a copy of this suite whose workers schedule {@code groups} instead of raw {@link #entries()}.
     *
     * @param groups group execution suites containing the same leaf scenarios as {@link #entries()}
     * @return suite with updated execution groups
     */
    public DefaultSuite withExecutionGroups(List<DefaultSuite> groups) {
        Objects.requireNonNull(groups, "groups");
        return new DefaultSuite(name, maxConcurrency, metadata,
                suiteMiddlewares, workerMiddlewares, childMiddlewares, entries, groups);
    }

    @Override
    public Suite around(int order, Middleware middleware) {
        Objects.requireNonNull(middleware, "middleware");
        List<OrderedMiddleware> next = new ArrayList<>(suiteMiddlewares);
        next.add(new OrderedMiddleware(order, next.size(), middleware));
        return new DefaultSuite(name, maxConcurrency, metadata, next, workerMiddlewares, childMiddlewares, entries,
                executionGroups);
    }

    @Override
    public Suite aroundWorker(int order, Middleware middleware) {
        Objects.requireNonNull(middleware, "middleware");
        List<OrderedMiddleware> next = new ArrayList<>(workerMiddlewares);
        next.add(new OrderedMiddleware(order, next.size(), middleware));
        return new DefaultSuite(name, maxConcurrency, metadata, suiteMiddlewares, next, childMiddlewares, entries,
                executionGroups);
    }

    @Override
    public Suite aroundEach(int order, Middleware middleware) {
        Objects.requireNonNull(middleware, "middleware");
        List<OrderedMiddleware> next = new ArrayList<>(childMiddlewares);
        next.add(new OrderedMiddleware(order, next.size(), middleware));
        return new DefaultSuite(name, maxConcurrency, metadata, suiteMiddlewares, workerMiddlewares, next, entries,
                executionGroups);
    }

    @Override
    public Suite add(Node child) {
        Objects.requireNonNull(child, "child");
        List<Entry> next = new ArrayList<>(entries);
        next.add(new Entry(child.name(), child));
        return new DefaultSuite(name, maxConcurrency, metadata, suiteMiddlewares, workerMiddlewares, childMiddlewares,
                next, executionGroups);
    }

    @Override
    public Suite add(String actionName, Invocation action) {
        Objects.requireNonNull(actionName, "actionName");
        Objects.requireNonNull(action, "action");
        List<Entry> next = new ArrayList<>(entries);
        next.add(new Entry(actionName, action));
        return new DefaultSuite(name, maxConcurrency, metadata, suiteMiddlewares, workerMiddlewares, childMiddlewares,
                next, executionGroups);
    }

    /**
     * Runs this suite as an invocation: a child failure is rethrown instead of being isolated.
     */
    @Override
    public void proceed(Context context) throws Throwable {
        Objects.requireNonNull(context, "context");
        Context suiteContext = namedContext(context, name, context.objects());
        chain(suiteMiddlewares, ctx -> runWorkers(ctx, executionEntries())).proceed(suiteContext);
    }

    /**
     * Runs this suite as a terminal run: a failing child node is isolated and its siblings still run, while the plain
     * actions of a suite (its steps) stop at their first failure: the later ones still pass through {@code aroundEach}
     * but are not run, and the failure reaches the suite's {@code aroundWorker} and {@code around} middlewares.
     */
    @Override
    public Status run(Context context) {
        return run(context, node -> true);
    }

    /**
     * Runs this suite like {@link #run(Context)}, running only the nodes {@code include} accepts and publishing a
     * {@link NodeEvent} for this suite and each node below it to {@code context.events()}.
     *
     * @param context active execution context
     * @param include filter for the nodes below this suite
     * @return combined status of this suite and its nodes
     */
    public Status run(Context context, Predicate<? super Node> include) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(include, "include");
        return runNode(this, context, new Run(include, context.events()));
    }

    /** @return configured worker concurrency cap */
    public int maxConcurrency() {
        return maxConcurrency;
    }

    /** @return unmodifiable list of suite-level middlewares */
    public List<OrderedMiddleware> suiteMiddlewares() {
        return suiteMiddlewares;
    }

    /** @return unmodifiable list of worker-level middlewares */
    public List<OrderedMiddleware> workerMiddlewares() {
        return workerMiddlewares;
    }

    /** @return unmodifiable list of child-level middlewares */
    public List<OrderedMiddleware> childMiddlewares() {
        return childMiddlewares;
    }

    /** @return unmodifiable list of direct child entries */
    public List<Entry> entries() {
        return entries;
    }

    /**
     * @return {@code true} when this suite represents an executable leaf scenario
     */
    public boolean isLeafScenario() {
        if (metadata.kind() == NodeMetadata.Kind.SCENARIO) {
            return true;
        }
        if (metadata.kind() != NodeMetadata.Kind.CUSTOM) {
            return false;
        }
        if (entries.isEmpty()) {
            return false;
        }
        for (Entry entry : entries) {
            if (entry.invocation() instanceof Node) {
                return false;
            }
        }
        return true;
    }

    /**
     * Maps the outcome of an execution to its {@link Status}: no failure is {@link Status#PASSED}, a
     * {@link PendingException} is {@link Status#PENDING}, an opentest4j {@link TestAbortedException} (a failed
     * assumption) is {@link Status#SKIPPED}, and anything else is {@link Status#FAILED}.
     *
     * @param failure thrown failure, or {@code null} when execution succeeded
     * @return corresponding status
     */
    static Status statusOf(@Nullable Throwable failure) {
        if (failure == null) {
            return Status.PASSED;
        }
        if (failure instanceof PendingException) {
            return Status.PENDING;
        }
        if (failure instanceof TestAbortedException) {
            return Status.SKIPPED;
        }
        return Status.FAILED;
    }

    /** Returns the more severe status: failed over pending over skipped over passed. */
    static Status combine(Status current, Status next) {
        if (next == Status.FAILED || current == Status.FAILED) {
            return Status.FAILED;
        }
        if (next == Status.PENDING || current == Status.PENDING) {
            return Status.PENDING;
        }
        if (next == Status.SKIPPED || current == Status.SKIPPED) {
            return Status.SKIPPED;
        }
        return Status.PASSED;
    }

    /**
     * Chains {@code middlewares} outermost-to-innermost (ascending order) around {@code terminal}.
     *
     * @param middlewares ordered middlewares
     * @param terminal    innermost invocation
     * @return composed invocation
     */
    public static Invocation chain(List<OrderedMiddleware> middlewares, Invocation terminal) {
        Objects.requireNonNull(middlewares, "middlewares");
        Objects.requireNonNull(terminal, "terminal");
        if (middlewares.isEmpty()) {
            return terminal;
        }
        List<OrderedMiddleware> sorted = middlewares.stream()
                .sorted(Comparator.comparingInt(OrderedMiddleware::order)
                        .thenComparingLong(OrderedMiddleware::seq))
                .toList();
        Invocation current = terminal;
        for (int i = sorted.size() - 1; i >= 0; i--) {
            Middleware mw = sorted.get(i).middleware();
            Invocation next = current;
            current = ctx -> mw.execute(ctx, next);
        }
        return current;
    }

    /**
     * Returns a {@link Context} view with the supplied {@code name} and {@code scope}.
     *
     * @param delegate source context
     * @param name     new display name
     * @param scope    new object scope
     * @return context view
     */
    public static Context namedContext(Context delegate, String name, ObjectFactory scope) {
        if (delegate instanceof DefaultContext dc) {
            return dc.withScope(name, scope);
        }
        return new DefaultContext(name, delegate.configuration(), scope, delegate.expressions(), delegate.events());
    }

    /** Filter and event publisher of one {@link #run(Context, Predicate)} call. */
    private record Run(Predicate<? super Node> include, EventPublisher events) {}

    private static Status runNode(Node node, Context parent, Run run) {
        boolean[] started = {false};
        Status[] status = {Status.PASSED};
        @Nullable Throwable failure = null;
        try (ObjectFactory scope = parent.objects().openScope()) {
            Invocation body = ctx -> {
                if (!started[0]) {
                    started[0] = true;
                    run.events().publish(new NodeEvent.Started(Instant.now(), node));
                }
                if (node instanceof DefaultSuite suite) {
                    status[0] = suite.runChildren(ctx, run);
                } else {
                    node.proceed(ctx);
                }
            };
            Context nodeContext = namedContext(parent, node.name(), scope);
            if (node instanceof DefaultSuite suite) {
                chain(suite.suiteMiddlewares, body).proceed(nodeContext);
            } else {
                body.proceed(nodeContext);
            }
        } catch (Throwable err) {
            failure = err;
        }
        if (!started[0]) {
            if (failure == null) {
                run.events().publish(new NodeEvent.Skipped(Instant.now(), node));
                return Status.SKIPPED;
            }
            run.events().publish(new NodeEvent.Started(Instant.now(), node));
        }
        run.events().publish(new NodeEvent.Finished(Instant.now(), node, failure));
        return failure == null ? status[0] : statusOf(failure);
    }

    private Status runChildren(Context context, Run run) throws Throwable {
        AtomicReference<Status> status = new AtomicReference<>(Status.PASSED);
        if (executionGroups.isEmpty()) {
            runWorkers(context, work(run, status));
            return status.get();
        }
        // groups schedule the scenarios; the logical containers (rules, outlines) bracket the whole run
        List<DefaultSuite> containers = new ArrayList<>();
        collectContainers(run, containers);
        for (DefaultSuite container : containers) {
            run.events().publish(new NodeEvent.Started(Instant.now(), container));
        }
        try {
            runWorkers(context, work(run, status));
        } finally {
            for (int i = containers.size() - 1; i >= 0; i--) {
                run.events().publish(new NodeEvent.Finished(Instant.now(), containers.get(i), null));
            }
        }
        return status.get();
    }

    /** Lists what the workers run: plain actions as they are, child nodes (or groups) isolated into {@code status}. */
    private List<Entry> work(Run run, AtomicReference<Status> status) {
        List<Entry> scheduled = executionEntries();
        List<Entry> work = new ArrayList<>(scheduled.size());
        for (Entry entry : scheduled) {
            if (!(entry.invocation() instanceof Node node)) {
                work.add(entry);
            } else if (!executionGroups.isEmpty()) {
                DefaultSuite group = (DefaultSuite) node;
                if (!group.childNodes(run).isEmpty()) {
                    work.add(new Entry(entry.name(), ctx ->
                            status.accumulateAndGet(group.runGroup(ctx, run), DefaultSuite::combine)));
                }
            } else if (run.include().test(node)) {
                work.add(new Entry(entry.name(), ctx ->
                        status.accumulateAndGet(runNode(node, ctx, run), DefaultSuite::combine)));
            }
        }
        return work;
    }

    /**
     * Runs this execution group, which is not a node of its own: when its middlewares do not run its scenarios, the
     * scenarios are reported skipped (or failed); a failure after they ran fails the enclosing suite.
     */
    private Status runGroup(Context parent, Run run) throws Throwable {
        boolean[] started = {false};
        Status[] status = {Status.PASSED};
        @Nullable Throwable failure = null;
        try (ObjectFactory scope = parent.objects().openScope()) {
            chain(suiteMiddlewares, ctx -> {
                started[0] = true;
                status[0] = runChildren(ctx, run);
            }).proceed(namedContext(parent, name, scope));
        } catch (Throwable err) {
            failure = err;
        }
        if (started[0]) {
            if (failure != null) {
                throw failure;
            }
            return status[0];
        }
        for (Node scenario : childNodes(run)) {
            if (failure == null) {
                run.events().publish(new NodeEvent.Skipped(Instant.now(), scenario));
            } else {
                run.events().publish(new NodeEvent.Started(Instant.now(), scenario));
                run.events().publish(new NodeEvent.Finished(Instant.now(), scenario, failure));
            }
        }
        return failure == null ? Status.SKIPPED : statusOf(failure);
    }

    private List<Node> childNodes(Run run) {
        List<Node> nodes = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            if (entry.invocation() instanceof Node node && run.include().test(node)) {
                nodes.add(node);
            }
        }
        return nodes;
    }

    private void collectContainers(Run run, List<DefaultSuite> containers) {
        for (Entry entry : entries) {
            if (entry.invocation() instanceof DefaultSuite child && !child.isLeafScenario()
                    && run.include().test(child)) {
                containers.add(child);
                child.collectContainers(run, containers);
            }
        }
    }

    private void runWorkers(Context context, List<Entry> activeEntries) throws Throwable {
        if (activeEntries.isEmpty()) {
            return;
        }
        AtomicBoolean failed = new AtomicBoolean();
        int workerCount = Math.min(maxConcurrency, activeEntries.size());
        if (workerCount == 1) {
            Iterator<Entry> entries = activeEntries.iterator();
            Invocation lane = ctx -> runLane(ctx, () -> entries.hasNext() ? entries.next() : null, failed);
            if (workerMiddlewares.isEmpty()) {
                lane.proceed(context);
            } else {
                try (ObjectFactory workerScope = context.objects().openScope()) {
                    chain(workerMiddlewares, lane).proceed(namedContext(context, name + "#1", workerScope));
                }
            }
            return;
        }

        ConcurrentLinkedQueue<Entry> queue = new ConcurrentLinkedQueue<>(activeEntries);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(workerCount);
            for (int i = 1; i <= workerCount; i++) {
                String workerName = name + "#" + i;
                futures.add(executor.submit(() -> {
                    try (ObjectFactory workerScope = context.objects().openScope()) {
                        Context workerContext = namedContext(context, workerName, workerScope);
                        chain(workerMiddlewares, ctx -> runLane(ctx, queue::poll, failed)).proceed(workerContext);
                    } catch (RuntimeException | Error ex) {
                        throw ex;
                    } catch (Throwable ex) {
                        throw new RuntimeException(ex);
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause();
                    throw cause != null ? cause : ex;
                }
            }
        }
    }

    /**
     * Runs one worker lane's entries in order. Once an entry of the suite fails, the later entries still run through
     * their {@code aroundEach} middlewares, but their own action is skipped; the lane then rethrows its first failure
     * (later ones are added to it as suppressed).
     */
    private void runLane(Context context, Supplier<@Nullable Entry> entries, AtomicBoolean failed) throws Throwable {
        @Nullable Throwable first = null;
        for (@Nullable Entry entry = entries.get(); entry != null; entry = entries.get()) {
            try {
                runEntry(context, entry, failed.get());
            } catch (Throwable failure) {
                failed.set(true);
                if (first == null) {
                    first = failure;
                } else if (failure != first) {
                    first.addSuppressed(failure);
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }

    private void runEntry(Context context, Entry entry, boolean skipAction) throws Throwable {
        Invocation action = skipAction ? ctx -> {} : entry.invocation();
        if (entry.invocation() instanceof Node) {
            try (ObjectFactory childScope = context.objects().openScope()) {
                Context childContext = namedContext(context, entry.name(), childScope);
                chain(childMiddlewares, action).proceed(childContext);
            }
            return;
        }
        Context childContext = namedContext(context, entry.name(), context.objects());
        chain(childMiddlewares, action).proceed(childContext);
    }

    private List<Entry> executionEntries() {
        if (executionGroups.isEmpty()) {
            return entries;
        }
        List<Entry> groupEntries = new ArrayList<>(executionGroups.size());
        for (DefaultSuite group : executionGroups) {
            groupEntries.add(new Entry(group.name(), group));
        }
        return groupEntries;
    }
}
