package io.pickleflow.platform.api;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.injection.api.ObjectFactory;
import org.junit.jupiter.api.Test;

import java.lang.annotation.ElementType;
import java.lang.annotation.Target;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlatformApiTest {

    record StepOutcome(Instant timestamp, String step, Status status) implements Event {}

    @Test
    void composesSuiteAndChildMiddlewareRetriesSkipsFailuresAndScopeLifecycle() throws Throwable {
        SuiteFactory factory = new InMemorySuiteFactory();
        List<String> trace = new ArrayList<>();
        AtomicInteger flakyAttempts = new AtomicInteger();
        AtomicBoolean scopeClosed = new AtomicBoolean();
        InMemoryEvents events = new InMemoryEvents();
        List<StepOutcome> outcomes = new ArrayList<>();
        events.subscribe(StepOutcome.class, 0, outcomes::add);

        Suite setupSubSuite = factory.serial("Setup")
                .add("Seed config", ctx -> ctx.objects().register(Integer.class,
                        ctx.configuration().get("qty", Integer.class).orElse(0)));

        Invocation retryStep = ctx -> {
            if (flakyAttempts.incrementAndGet() == 1) {
                throw new IllegalStateException("transient");
            }
            trace.add("flaky-ok");
        };

        Suite main = factory.serial("Checkout")
                .around(20, (ctx, next) -> {
                    trace.add("inner-before:" + ctx.name());
                    next.proceed(ctx);
                    trace.add("inner-after:" + ctx.name());
                })
                .around(10, (ctx, next) -> {
                    trace.add("outer-before:" + ctx.name());
                    next.proceed(ctx);
                    trace.add("outer-after:" + ctx.name());
                })
                .aroundEach(0, (ctx, next) -> {
                    trace.add("step-before:" + ctx.name());
                    next.proceed(ctx);
                    ctx.events().publish(new StepOutcome(Instant.now(), ctx.name(), Status.PASSED));
                })
                .aroundEach(10, (ctx, next) -> {
                    if (!"Flaky payment".equals(ctx.name())) {
                        next.proceed(ctx);
                        return;
                    }
                    while (true) {
                        try {
                            next.proceed(ctx);
                            return;
                        } catch (IllegalStateException retryable) {
                            if (flakyAttempts.get() >= 2) {
                                throw retryable;
                            }
                        }
                    }
                })
                .add(setupSubSuite)
                .add("Flaky payment", retryStep)
                .add("Verify qty", ctx -> {
                    int qty = ctx.objects().get(Integer.class).orElse(0);
                    String tier = ctx.expressions().evaluate("#tier", expressionContext(qty), String.class).orElse("0");
                    trace.add("qty=" + tier);
                });

        Status status = main.run(newContext(events, scopeClosed));

        assertThat(status).isEqualTo(Status.PASSED);
        assertThat(scopeClosed.get()).isTrue();
        assertThat(flakyAttempts.get()).isEqualTo(2);
        assertThat(outcomes).extracting(StepOutcome::step)
                .containsExactly("Setup", "Flaky payment", "Verify qty");
        assertThat(trace).containsExactly(
                "outer-before:Checkout",
                "inner-before:Checkout",
                "step-before:Setup",
                "step-before:Flaky payment",
                "flaky-ok",
                "step-before:Verify qty",
                "qty=2",
                "inner-after:Checkout",
                "outer-after:Checkout");

        Suite shortCircuited = factory.serial("Guarded")
                .around(0, (ctx, next) -> {
                    // intentionally skip without calling next.proceed(ctx)
                })
                .add("Should not run", ctx -> trace.add("unexpected"));

        AtomicBoolean skippedScopeClosed = new AtomicBoolean();
        assertThat(shortCircuited.run(newContext(events, skippedScopeClosed))).isEqualTo(Status.SKIPPED);
        assertThat(skippedScopeClosed.get()).isTrue();
        assertThat(trace).doesNotContain("unexpected");

        Suite failing = factory.serial("Failing")
                .add("Explode", ctx -> {
                    throw new AssertionError("boom");
                });
        AtomicBoolean failedScopeClosed = new AtomicBoolean();
        assertThat(failing.run(newContext(events, failedScopeClosed))).isEqualTo(Status.FAILED);
        assertThat(failedScopeClosed.get()).isTrue();
        assertThatThrownBy(() -> failing.proceed(newContext(events, new AtomicBoolean())))
                .isInstanceOf(AssertionError.class)
                .hasMessage("boom");

        AtomicBoolean leafScopeClosed = new AtomicBoolean();
        TestNode leaf = TestNode.of("LeafCheck", ctx -> trace.add("leaf:" + ctx.name()));
        assertThat(leaf.name()).isEqualTo("LeafCheck");
        assertThat(leaf.run(newContext(events, leafScopeClosed))).isEqualTo(Status.PASSED);
        assertThat(leafScopeClosed.get()).isTrue();
        assertThat(trace).contains("leaf:LeafCheck");
    }

    @Test
    void composesParallelSuiteWithSerialLockSubSuite() {
        SuiteFactory factory = new InMemorySuiteFactory();
        List<String> lockTrace = new CopyOnWriteArrayList<>();
        CountDownLatch bothStarted = new CountDownLatch(2);

        Suite dbLock = factory.serial("lock:database")
                .add("Rebuild index", ctx -> {
                    lockTrace.add("db-1:start");
                    bothStarted.countDown();
                    assertThat(bothStarted.await(5, TimeUnit.SECONDS)).isTrue();
                    lockTrace.add("db-1:end");
                })
                .add("Query catalog", ctx -> lockTrace.add("db-2"));

        Suite catalog = factory.parallel("Catalog")
                .add(dbLock)
                .add("Browse landing", ctx -> {
                    bothStarted.countDown();
                    assertThat(bothStarted.await(5, TimeUnit.SECONDS)).isTrue();
                });

        AtomicBoolean scopeClosed = new AtomicBoolean();
        assertThat(catalog.run(newContext(new InMemoryEvents(), scopeClosed))).isEqualTo(Status.PASSED);
        assertThat(scopeClosed.get()).isTrue();
        assertThat(lockTrace).containsExactly("db-1:start", "db-1:end", "db-2");
    }

    @Test
    void composesPoolSuiteWithWorkerScopedResources() {
        SuiteFactory factory = new InMemorySuiteFactory();
        AtomicInteger groupRuns = new AtomicInteger();
        AtomicInteger workerRuns = new AtomicInteger();
        AtomicInteger workerCleanups = new AtomicInteger();
        AtomicInteger childRuns = new AtomicInteger();
        CountDownLatch workersActive = new CountDownLatch(2);
        List<String> observedWorkers = new CopyOnWriteArrayList<>();

        Suite pool = factory.pool("chrome", 2)
                .around(0, (ctx, next) -> {
                    groupRuns.incrementAndGet();
                    next.proceed(ctx);
                })
                .aroundWorker(0, (ctx, next) -> {
                    int id = workerRuns.incrementAndGet();
                    ctx.objects().register(String.class, ctx.name() + ":browser-" + id);
                    workersActive.countDown();
                    assertThat(workersActive.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        next.proceed(ctx);
                    } finally {
                        workerCleanups.incrementAndGet();
                    }
                })
                .aroundEach(0, (ctx, next) -> {
                    childRuns.incrementAndGet();
                    next.proceed(ctx);
                });
        for (int i = 1; i <= 6; i++) {
            pool = pool.add("Scenario-" + i,
                    ctx -> observedWorkers.add(ctx.objects().get(String.class).orElseThrow()));
        }

        AtomicBoolean scopeClosed = new AtomicBoolean();
        assertThat(pool.run(newContext(new InMemoryEvents(), scopeClosed))).isEqualTo(Status.PASSED);
        assertThat(scopeClosed.get()).isTrue();
        assertThat(groupRuns.get()).isEqualTo(1);
        assertThat(workerRuns.get()).isEqualTo(2);
        assertThat(workerCleanups.get()).isEqualTo(2);
        assertThat(childRuns.get()).isEqualTo(6);
        assertThat(observedWorkers).hasSize(6);
        assertThat(observedWorkers.stream().distinct().count()).isEqualTo(2);
    }

    @Test
    void separatesEventPublishingFromOrderedSubscriptions() {
        InMemoryEvents events = new InMemoryEvents();
        List<Event> recorded = new ArrayList<>();
        List<String> orderTrace = new ArrayList<>();

        events.subscribe(Event.class, 0, recorded::add);
        events.subscribe(StepOutcome.class, 20, outcome -> orderTrace.add("second:" + outcome.step()));
        events.subscribe(StepOutcome.class, 10, outcome -> orderTrace.add("first:" + outcome.step()));

        EventPublisher publisher = events;
        publisher.publish(new StepOutcome(Instant.now(), "Given cart", Status.PASSED));

        assertThat(recorded).singleElement().isInstanceOf(StepOutcome.class);
        assertThat(orderTrace).containsExactly("first:Given cart", "second:Given cart");
        assertThat(ExecutableSpecification.class.getAnnotation(Target.class).value())
                .containsExactly(ElementType.METHOD);
        assertThat(ExecutableSpecification.class.getDeclaredMethods()).isEmpty();
    }

    private static ExpressionContext expressionContext(int qty) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return "tier".equals(name) ? Optional.of(qty) : Optional.empty();
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
    }

    private static final class InMemorySuiteFactory implements SuiteFactory {

        @Override
        public Suite serial(String name) {
            return InMemorySuite.of(name, 1);
        }

        @Override
        public Suite parallel(String name) {
            return InMemorySuite.of(name, Integer.MAX_VALUE);
        }

        @Override
        public Suite pool(String name, int maxConcurrency) {
            if (maxConcurrency <= 0) {
                throw new IllegalArgumentException("maxConcurrency must be positive: " + maxConcurrency);
            }
            return InMemorySuite.of(name, maxConcurrency);
        }
    }

    private static final class InMemorySuite implements Suite {

        private record OrderedMiddleware(int order, long seq, Middleware middleware) {}

        private record Entry(String name, Invocation invocation) {}

        private final String name;
        private final int maxConcurrency;
        private final List<OrderedMiddleware> suiteMiddlewares;
        private final List<OrderedMiddleware> workerMiddlewares;
        private final List<OrderedMiddleware> childMiddlewares;
        private final List<Entry> entries;

        private InMemorySuite(String name, int maxConcurrency, List<OrderedMiddleware> suiteMiddlewares,
                              List<OrderedMiddleware> workerMiddlewares, List<OrderedMiddleware> childMiddlewares,
                              List<Entry> entries) {
            this.name = name;
            this.maxConcurrency = maxConcurrency;
            this.suiteMiddlewares = List.copyOf(suiteMiddlewares);
            this.workerMiddlewares = List.copyOf(workerMiddlewares);
            this.childMiddlewares = List.copyOf(childMiddlewares);
            this.entries = List.copyOf(entries);
        }

        static InMemorySuite of(String name, int maxConcurrency) {
            return new InMemorySuite(name, maxConcurrency, List.of(), List.of(), List.of(), List.of());
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Suite around(int order, Middleware middleware) {
            List<OrderedMiddleware> next = new ArrayList<>(suiteMiddlewares);
            next.add(new OrderedMiddleware(order, next.size(), middleware));
            return new InMemorySuite(name, maxConcurrency, next, workerMiddlewares, childMiddlewares, entries);
        }

        @Override
        public Suite aroundWorker(int order, Middleware middleware) {
            List<OrderedMiddleware> next = new ArrayList<>(workerMiddlewares);
            next.add(new OrderedMiddleware(order, next.size(), middleware));
            return new InMemorySuite(name, maxConcurrency, suiteMiddlewares, next, childMiddlewares, entries);
        }

        @Override
        public Suite aroundEach(int order, Middleware middleware) {
            List<OrderedMiddleware> next = new ArrayList<>(childMiddlewares);
            next.add(new OrderedMiddleware(order, next.size(), middleware));
            return new InMemorySuite(name, maxConcurrency, suiteMiddlewares, workerMiddlewares, next, entries);
        }

        @Override
        public Suite add(TestNode child) {
            List<Entry> next = new ArrayList<>(entries);
            next.add(new Entry(child.name(), child));
            return new InMemorySuite(name, maxConcurrency, suiteMiddlewares, workerMiddlewares, childMiddlewares, next);
        }

        @Override
        public Suite add(String actionName, Invocation invocation) {
            List<Entry> next = new ArrayList<>(entries);
            next.add(new Entry(actionName, invocation));
            return new InMemorySuite(name, maxConcurrency, suiteMiddlewares, workerMiddlewares, childMiddlewares, next);
        }

        @Override
        public void proceed(Context context) throws Throwable {
            Context suiteContext = withScope(context, name, context.objects());
            Invocation body = this::runEntries;
            chain(suiteMiddlewares, body).proceed(suiteContext);
        }

        @Override
        public Status run(Context context) {
            boolean[] proceeded = {false};
            Invocation body = ctx -> {
                proceeded[0] = true;
                runEntries(ctx);
            };
            try (ObjectFactory scope = context.objects().openScope()) {
                Context suiteContext = withScope(context, name, scope);
                chain(suiteMiddlewares, body).proceed(suiteContext);
                return proceeded[0] ? Status.PASSED : Status.SKIPPED;
            } catch (Throwable failure) {
                return Status.FAILED;
            }
        }

        private void runEntries(Context context) throws Throwable {
            if (entries.isEmpty()) {
                return;
            }
            int workerCount = Math.min(maxConcurrency, entries.size());
            if (workerCount == 1) {
                if (workerMiddlewares.isEmpty()) {
                    for (Entry entry : entries) {
                        runEntry(context, entry);
                    }
                } else {
                    try (ObjectFactory workerScope = context.objects().openScope()) {
                        Context workerContext = withScope(context, name + "#1", workerScope);
                        chain(workerMiddlewares, ctx -> {
                            for (Entry entry : entries) {
                                runEntry(ctx, entry);
                            }
                        }).proceed(workerContext);
                    }
                }
                return;
            }
            ConcurrentLinkedQueue<Entry> queue = new ConcurrentLinkedQueue<>(entries);
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<?>> futures = new ArrayList<>(workerCount);
                for (int i = 1; i <= workerCount; i++) {
                    String workerName = name + "#" + i;
                    futures.add(executor.submit(() -> {
                        try (ObjectFactory workerScope = context.objects().openScope()) {
                            Context workerContext = withScope(context, workerName, workerScope);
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
                        throw ex.getCause() != null ? ex.getCause() : ex;
                    }
                }
            }
        }

        private void runEntry(Context context, Entry entry) throws Throwable {
            Context childContext = withScope(context, entry.name(), context.objects());
            chain(childMiddlewares, entry.invocation()).proceed(childContext);
        }

        private static Invocation chain(List<OrderedMiddleware> middlewares, Invocation terminal) {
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

        private static Context withScope(Context delegate, String name, ObjectFactory scope) {
            return new Context() {
                @Override
                public String name() {
                    return name;
                }

                @Override
                public Configuration configuration() {
                    return delegate.configuration();
                }

                @Override
                public ObjectFactory objects() {
                    return scope;
                }

                @Override
                public ExpressionEngine expressions() {
                    return delegate.expressions();
                }

                @Override
                public EventPublisher events() {
                    return delegate.events();
                }
            };
        }
    }

    private static final class InMemoryEvents implements EventPublisher, EventSource {

        private record Subscription<T extends Event>(Class<T> type, int order, long seq, Consumer<T> listener) {
            void notifyIfMatches(Event event) {
                if (type.isInstance(event)) {
                    listener.accept(type.cast(event));
                }
            }
        }

        private final List<Subscription<?>> subscriptions = new CopyOnWriteArrayList<>();
        private long nextSeq;

        @Override
        public void publish(Event event) {
            subscriptions.stream()
                    .filter(sub -> sub.type().isInstance(event))
                    .sorted(Comparator.<Subscription<?>>comparingInt(Subscription::order)
                            .thenComparingLong(Subscription::seq))
                    .forEach(sub -> sub.notifyIfMatches(event));
        }

        @Override
        public synchronized <T extends Event> void subscribe(Class<T> type, int order, Consumer<T> listener) {
            subscriptions.add(new Subscription<>(type, order, nextSeq++, listener));
        }
    }

    private static Context newContext(EventPublisher events, AtomicBoolean scopeClosed) {
        Configuration config = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return "qty".equals(key) ? Optional.of(clazz.cast(2)) : Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        ObjectFactory objects = new ScopedMapFactory(null, scopeClosed);
        ExpressionEngine expressions = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expression, ExpressionContext ctx, Class<T> clazz) {
                Object value = ctx.variable("tier").map(String::valueOf).orElse(null);
                return Optional.ofNullable(value).map(clazz::cast);
            }
        };
        return new Context() {
            @Override
            public String name() {
                return "root";
            }

            @Override
            public Configuration configuration() {
                return config;
            }

            @Override
            public ObjectFactory objects() {
                return objects;
            }

            @Override
            public ExpressionEngine expressions() {
                return expressions;
            }

            @Override
            public EventPublisher events() {
                return events;
            }
        };
    }

    private static final class ScopedMapFactory implements ObjectFactory {

        private final ScopedMapFactory parent;
        private final AtomicBoolean scopeClosed;
        private final Map<Class<?>, Object> byType = new ConcurrentHashMap<>();

        private ScopedMapFactory(ScopedMapFactory parent, AtomicBoolean scopeClosed) {
            this.parent = parent;
            this.scopeClosed = scopeClosed;
        }

        @Override
        public <T> Optional<T> get(Class<T> type) {
            Object found = byType.get(type);
            if (found != null) {
                return Optional.of(type.cast(found));
            }
            return parent != null ? parent.get(type) : Optional.empty();
        }

        @Override
        public <T> Optional<T> get(Class<T> type, String name) {
            return Optional.empty();
        }

        @Override
        public void register(Class<?> type) {
        }

        @Override
        public <T> void register(Class<T> type, T instance) {
            byType.put(type, type.cast(instance));
        }

        @Override
        public <T> void register(Class<T> type, String name, T instance) {
        }

        @Override
        public ObjectFactory openScope() {
            return new ScopedMapFactory(this, scopeClosed);
        }

        @Override
        public void close() {
            scopeClosed.set(true);
        }
    }
}
