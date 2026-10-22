package io.pickleflow.platform;

import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.TestNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
    public Suite add(TestNode child) {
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

    @Override
    public void proceed(Context context) throws Throwable {
        Objects.requireNonNull(context, "context");
        Context suiteContext = namedContext(context, name, context.objects());
        chain(suiteMiddlewares, this::runWorkers).proceed(suiteContext);
    }

    @Override
    public Status run(Context context) {
        Objects.requireNonNull(context, "context");
        boolean[] proceeded = {false};
        Invocation body = ctx -> {
            proceeded[0] = true;
            runWorkers(ctx);
        };
        try (ObjectFactory scope = context.objects().openScope()) {
            Context suiteContext = namedContext(context, name, scope);
            chain(suiteMiddlewares, body).proceed(suiteContext);
            return proceeded[0] ? Status.PASSED : Status.SKIPPED;
        } catch (Throwable failure) {
            return ExecutionOutcomes.classifyFailure(failure);
        }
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
            if (entry.invocation() instanceof TestNode) {
                return false;
            }
        }
        return true;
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

    private void runWorkers(Context context) throws Throwable {
        List<Entry> activeEntries = executionEntries();
        if (activeEntries.isEmpty()) {
            return;
        }
        int workerCount = Math.min(maxConcurrency, activeEntries.size());
        if (workerCount == 1) {
            if (workerMiddlewares.isEmpty()) {
                for (Entry entry : activeEntries) {
                    runEntry(context, entry);
                }
            } else {
                try (ObjectFactory workerScope = context.objects().openScope()) {
                    Context workerContext = namedContext(context, name + "#1", workerScope);
                    chain(workerMiddlewares, ctx -> {
                        for (Entry entry : activeEntries) {
                            runEntry(ctx, entry);
                        }
                    }).proceed(workerContext);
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
                        chain(workerMiddlewares, ctx -> {
                            Entry entry;
                            while ((entry = queue.poll()) != null) {
                                runEntry(ctx, entry);
                            }
                        }).proceed(workerContext);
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

    private void runEntry(Context context, Entry entry) throws Throwable {
        if (entry.invocation() instanceof TestNode) {
            try (ObjectFactory childScope = context.objects().openScope()) {
                Context childContext = namedContext(context, entry.name(), childScope);
                chain(childMiddlewares, entry.invocation()).proceed(childContext);
            }
            return;
        }
        Context childContext = namedContext(context, entry.name(), context.objects());
        chain(childMiddlewares, entry.invocation()).proceed(childContext);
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
