package io.pickleflow.runtime;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.platform.api.Action;
import io.pickleflow.platform.api.AroundDefinition;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.ObserverDefinition;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.ParameterTypeDefinition;
import io.pickleflow.platform.api.PendingException;
import io.pickleflow.platform.api.Resolver;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.StepDefinition;
import io.pickleflow.platform.api.TagDefinition;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LauncherTest {

    /** Resolves to the ids of the path it is bound to, such as {@code run/checkout:raw}. */
    private final ResolverFactory resolvers = path -> new Resolver() {
        @Override
        public String text(String raw) {
            return String.join("/", path.stream().map(node -> node.descriptor().id()).toList()) + ":" + raw;
        }

        @Override
        public Object value(String raw) {
            return text(raw);
        }
    };
    private final DefaultEngine engine = new DefaultEngine(resolvers, 2, Clock.systemUTC());
    private static final Action PASS = lifetime -> { };

    private final TestObjectContainer objects = new TestObjectContainer();

    /** Glue observing the run, as an {@code @Observer} class would. */
    public static final class Report implements EventListener {
        private final List<String> seen = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void on(Event event) {
            if (event.node().descriptor().kind() == Descriptor.Kind.RUN) {
                seen.add(event.getClass().getSimpleName());
            }
        }
    }

    /** Glue the steps are bound to. */
    public static final class CheckoutSteps {
    }

    @Test
    void thePlanPutsTheFeaturesUnderTheRunNode() {
        Middleware around = execution -> execution.proceed();

        Launcher launcher = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay"), feature("refunds", "refund")))
                .glue(Report.class, CheckoutSteps.class, Report.class)
                .around(around)
                .parallelism(3)
                .name("nightly")
                .build();

        Container plan = launcher.plan();
        assertThat(plan.descriptor()).isEqualTo(new Descriptor(Launcher.RUN_ID, Descriptor.Kind.RUN, "nightly", null,
                null, Location.UNKNOWN, List.of()));
        assertThat(plan.parallelism()).isEqualTo(3);
        assertThat(plan.onChildFailure()).isEqualTo(OnChildFailure.CONTINUE);
        assertThat(plan.arounds()).containsExactly(around);
        assertThat(plan.policies()).isEmpty();
        assertThat(plan.children()).extracting(node -> node.descriptor().id()).containsExactly("checkout", "refunds");
        assertThat(launcher.glue()).containsExactly(Report.class, CheckoutSteps.class);
    }

    @Test
    void aRunRegistersTheGlueOpensTheRunLifetimeAndClosesItAfterTheLastEvent() {
        EventListener noting = event -> {
            if (event instanceof Completed completed && completed.node().descriptor().kind() == Descriptor.Kind.RUN) {
                objects.note("completed run");
            }
        };

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .glue(CheckoutSteps.class)
                .listener(noting)
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(objects.log()).containsExactly("glue CheckoutSteps", "open run", "completed run", "close run");
    }

    @Test
    void observersAreMadeFromTheRunLifetimeAndSeeTheWholeRun() {
        AtomicReference<@Nullable Report> report = new AtomicReference<>();

        Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .glue(Report.class)
                .observer(lifetime -> {
                    report.set(lifetime.getInstance(Report.class));
                    return report.get();
                })
                .build()
                .run();

        assertThat(report.get()).isNotNull();
        assertThat(report.get().seen).containsExactly("Started", "Finished", "Completed");
    }

    @Test
    void runAroundsAndObserversOfTheSpecificationsWrapAndObserveTheRunOnceEach() {
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        Middleware outer = execution -> {
            calls.add("builder around");
            execution.proceed();
        };
        Middleware hookAround = execution -> {
            calls.add("hook around " + execution.node().descriptor().kind());
            execution.proceed();
        };
        Function<Lifetime, EventListener> hookObserver = lifetime -> {
            Report report = lifetime.getInstance(Report.class);
            return event -> {
                report.on(event);
                if (event instanceof Completed && event.node().descriptor().kind() == Descriptor.Kind.RUN) {
                    calls.add("observed " + report.seen);
                }
            };
        };
        ExecutableSpecification hooks = hooks(List.of(runAround(hookAround, 0, Report.class)),
                List.of(new ObserverDefinition(0, null, hookObserver, List.of(Report.class))));

        Launcher launcher = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .glue(CheckoutSteps.class)
                .around(outer)
                .specifications(List.of(hooks, hooks(List.of(runAround(hookAround, 0, Report.class)),
                        List.of(new ObserverDefinition(0, null, hookObserver, List.of(Report.class))))))
                .build();
        Result result = launcher.run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(launcher.plan().arounds()).as("the same hook, listed twice, wraps once")
                .containsExactly(outer, hookAround);
        assertThat(launcher.glue()).containsExactly(CheckoutSteps.class, Report.class);
        assertThat(calls).containsExactly("builder around", "hook around RUN",
                "observed [Started, Finished, Completed]");
    }

    @Test
    void theSelectionKeepsMatchingNodesWithWhatHoldsThemAndWhatTheyHold() {
        Launcher launcher = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay", "refund"), feature("refunds", "partial")))
                .select(node -> node.descriptor().id().equals("refund"))
                .build();

        assertThat(ids(launcher.plan())).containsExactly("run", "checkout", "refund", "refund-step");
    }

    @Test
    void selectingAContainerKeepsAllOfIt() {
        Launcher launcher = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay"), feature("refunds", "partial")))
                .select(node -> node.descriptor().id().equals("refunds"))
                .build();

        assertThat(ids(launcher.plan())).containsExactly("run", "refunds", "partial", "partial-step");
    }

    @Test
    void aFailingListenerKeepsNoOtherFromTheEvents() {
        List<Event> seen = Collections.synchronizedList(new ArrayList<>());

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .listener(event -> {
                    throw new AssertionError("broken listener");
                })
                .listener(seen::add)
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(seen).hasSize(12);
        assertThat(seen.get(0)).isInstanceOf(Started.class);
    }

    @Test
    void aRunLifetimeFailingToCloseFailsAPassingRun() {
        objects.failClosing("run");

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).hasMessage("closing run");
    }

    @Test
    void aRunLifetimeFailingToCloseIsSuppressedInAFailingRun() {
        objects.failClosing("run");
        Middleware failing = execution -> {
            throw new IllegalStateException("run hook");
        };

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .around(failing)
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).hasMessage("run hook");
        assertThat(result.failure().getSuppressed()).extracting(Throwable::getMessage).containsExactly("closing run");
    }

    @Test
    void aPlanTheEngineRefusesStillClosesTheRunLifetime() {
        Launcher launcher = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay"), feature("checkout", "again")))
                .build();

        assertThatThrownBy(launcher::run).isInstanceOf(IllegalArgumentException.class);
        assertThat(objects.log()).containsExactly("open run", "close run");
    }

    @Test
    void aRunOpensTheConfiguredScope() {
        Launcher.builder(engine, objects, resolvers).scope("suite").build().run();

        assertThat(objects.log()).containsExactly("open suite", "close suite");
    }

    @Test
    void discoveringWithALoaderThatHasNoSpecificationsAddsNone() {
        Launcher launcher = Launcher.builder(engine, objects, resolvers)
                .discover(new ClassLoader(null) { })
                .build();

        assertThat(launcher.plan().children()).isEmpty();
    }

    @Test
    void aRunFailsWhenAFeatureOrScenarioFailsThoughItsNodeContinues() {
        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", scenario("pay", PASS), scenario("refund", fail("refund broke"))),
                        feature("cart", scenario("add", fail("add broke")))))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).isInstanceOf(AssertionError.class)
                .hasMessage("2 nodes failed: refund (refund), add (add)")
                .hasRootCauseMessage("refund broke");
    }

    @Test
    void aRunWithManyFailuresNamesTheFirstTwentyAndCountsTheRest() {
        List<Container> scenarios = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            scenarios.add(scenario("s" + i, fail("broke " + i)));
        }

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", scenarios.toArray(Container[]::new))))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).hasMessage("25 nodes failed: " + String.join(", ",
                        IntStream.range(0, 20).mapToObj(i -> "s" + i + " (s" + i + ")").toList())
                        + ", and 5 more")
                .hasRootCauseMessage("broke 0");
    }

    @Test
    void aRunIsPendingWhenNothingFailedAndAScenarioIsPending() {
        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", scenario("pay", PASS),
                        scenario("refund", lifetime -> {
                            throw new PendingException("not yet");
                        }))))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PENDING);
        assertThat(result.failure()).isInstanceOf(PendingException.class)
                .hasMessage("1 node is pending: refund (refund)")
                .hasCauseInstanceOf(PendingException.class);
    }

    @Test
    void aScenarioAPolicyRetriedToPassingPassesTheRunThoughItsStepFailedFirst() {
        List<String> attempts = Collections.synchronizedList(new ArrayList<>());
        Middleware retryOnce = execution -> {
            try {
                execution.proceed();
            } catch (AssertionError e) {
                execution.proceed();
            }
        };
        Container flaky = scenario("flaky", lifetime -> {
            attempts.add("attempt");
            if (attempts.size() == 1) {
                throw new AssertionError("first time");
            }
        });
        Container retried = new Container(flaky.descriptor(), flaky.parallelism(), flaky.onChildFailure(),
                List.of(retryOnce), flaky.arounds(), flaky.constraints(), flaky.children());

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", retried)))
                .build()
                .run();

        assertThat(attempts).hasSize(2);
        assertThat(result.status()).isEqualTo(Status.PASSED);
    }

    @Test
    void theRunsLifetimeHasTheResolverOfTheRunsNode() {
        List<String> resolved = Collections.synchronizedList(new ArrayList<>());

        Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .around(execution -> {
                    resolved.add(execution.lifetime().getInstance(Resolver.class).text("${env}"));
                    execution.proceed();
                })
                .build()
                .run();

        assertThat(resolved).containsExactly("run:${env}");
    }

    @Test
    void discoveryFindsTheSpecificationsTheProcessorListsAndReadsTheirFeaturesThroughTheLoader(
            @TempDir Path directory) throws Exception {
        Path services = directory.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(ExecutableSpecification.class.getName()),
                DiscoveredSpecification.class.getName() + "\n");
        Files.createDirectories(directory.resolve("features"));
        Files.writeString(directory.resolve("features/discovered.feature"), """
                Feature: Discovered
                  Scenario: Found
                    Given a step the specification binds
                """);
        System.clearProperty(DiscoveredSpecification.PROPERTY);

        try (Unnamed loader = new Unnamed(directory, DiscoveredSpecification.class)) {
            Launcher launcher = Launcher.builder(engine, objects, resolvers).discover(loader).build();

            assertThat(launcher.plan().children()).extracting(node -> node.descriptor().id())
                    .containsExactly("features/discovered.feature:1");
            assertThat(launcher.glue()).extracting(Class::getName)
                    .containsExactly(DiscoveredSpecification.class.getName());
            assertThat(launcher.plan().arounds()).hasSize(1);
            assertThat(launcher.run().status()).isEqualTo(Status.PASSED);
        }
        assertThat(System.clearProperty(DiscoveredSpecification.PROPERTY)).as("its step and run around ran")
                .isEqualTo("step, around RUN");
    }

    /**
     * Defines its own copies of some classes, in its unnamed module, as an application's generated classes are: a
     * named module's own {@code META-INF/services} entries do not count, and these tests run in this module.
     */
    private static final class Unnamed extends URLClassLoader {
        private final Set<String> copied;

        Unnamed(Path directory, Class<?>... copied) throws IOException {
            super(new URL[]{directory.toUri().toURL()}, LauncherTest.class.getClassLoader());
            this.copied = Arrays.stream(copied).map(Class::getName).collect(Collectors.toSet());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!copied.contains(name)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    byte[] bytes = Objects.requireNonNull(in, name).readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        }
    }

    @Test
    void selectingKeepsTheRunArounds() {
        Middleware hook = execution -> execution.proceed();
        Launcher launcher = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay", "refund")))
                .specifications(List.of(hooks(List.of(runAround(hook, 0)), List.of())))
                .select(node -> node.descriptor().id().equals("refund"))
                .build();

        assertThat(launcher.plan().arounds()).containsExactly(hook);
        assertThat(ids(launcher.plan())).containsExactly("run", "checkout", "refund", "refund-step");
    }

    @Test
    void runAroundsAndObserversAcrossCompilationsAreSortedByOrder() {
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        Middleware secondAround = execution -> {
            calls.add("around 2");
            execution.proceed();
        };
        Middleware firstAround = execution -> {
            calls.add("around 1");
            execution.proceed();
        };
        Function<Lifetime, EventListener> secondObserver = lifetime -> event -> {
            if (event instanceof Started && event.node().descriptor().kind() == Descriptor.Kind.RUN) {
                calls.add("observer 2");
            }
        };
        Function<Lifetime, EventListener> firstObserver = lifetime -> event -> {
            if (event instanceof Started && event.node().descriptor().kind() == Descriptor.Kind.RUN) {
                calls.add("observer 1");
            }
        };

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .specifications(List.of(
                        hooks(List.of(runAround(secondAround, 10)),
                                List.of(new ObserverDefinition(10, null, secondObserver, List.of()))),
                        hooks(List.of(runAround(firstAround, -5)),
                                List.of(new ObserverDefinition(-5, null, firstObserver, List.of())))))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(calls).containsExactly("observer 1", "observer 2", "around 1", "around 2");
    }

    @Test
    void anAssertionErrorFromClosingTheRunLifetimeFailsAPassingRun() {
        ObjectContainer failingObjects = failingCloseObjects(new AssertionError("mock not verified"));

        Result result = Launcher.builder(engine, failingObjects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).isInstanceOf(AssertionError.class).hasMessage("mock not verified");
    }

    @Test
    void anAssertionErrorFromClosingTheRunLifetimeIsSuppressedInAFailingRun() {
        ObjectContainer failingObjects = failingCloseObjects(new AssertionError("closing run error"));

        Result result = Launcher.builder(engine, failingObjects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .around(execution -> {
                    throw new IllegalStateException("run hook");
                })
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).hasMessage("run hook");
        assertThat(result.failure().getSuppressed())
                .anySatisfy(error -> assertThat(error).isInstanceOf(AssertionError.class)
                        .hasMessage("closing run error"));
    }

    private static ObjectContainer failingCloseObjects(Error error) {
        return new ObjectContainer() {
            @Override
            public void addClass(Class<?> glueClass) { }

            @Override
            public <T> void addInstance(Class<T> type, T instance) { }

            @Override
            public Lifetime open(String scope) {
                return new Lifetime() {
                    @Override
                    public <T> T getInstance(Class<T> type) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public <T> void addInstance(Class<T> type, T instance) { }

                    @Override
                    public void onClose(AutoCloseable resource) {}

                    @Override
                    public <T> Optional<T> findInstance(Class<T> type) {
                        try {
                            return Optional.of(getInstance(type));
                        } catch (NoSuchElementException e) {
                            return Optional.empty();
                        }
                    }

                    @Override
                    public Lifetime open(String nested) {
                        return this;
                    }

                    @Override
                    public void close() {
                        throw error;
                    }
                };
            }
        };
    }

    @Test
    void observersReturningNullAreSkippedCleanly() {
        List<Event> seen = Collections.synchronizedList(new ArrayList<>());

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .observer(lifetime -> null)
                .observer(lifetime -> seen::add)
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(seen).isNotEmpty();
    }

    @Test
    void autoCloseableObserversCloseInReverseOrderBeforeLifetimeCloses() {
        List<String> log = Collections.synchronizedList(new ArrayList<>());
        class CloseableObserver implements EventListener, AutoCloseable {
            private final String name;
            private final Lifetime lifetime;

            CloseableObserver(String name, Lifetime lifetime) {
                this.name = name;
                this.lifetime = lifetime;
            }

            @Override
            public void on(Event event) { }

            @Override
            public void close() {
                Resolver resolver = lifetime.getInstance(Resolver.class);
                log.add("close " + name + " " + resolver.text("ok"));
            }
        }

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .listener(event -> {
                    if (event instanceof Completed completed && completed.node().descriptor().kind() == Descriptor.Kind.RUN) {
                        objects.note("completed run");
                        log.add("completed run");
                    }
                })
                .observer(lifetime -> new CloseableObserver("first", lifetime))
                .observer(lifetime -> new CloseableObserver("second", lifetime))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(log).containsExactly("completed run", "close second run:ok", "close first run:ok");
        assertThat(objects.log()).containsExactly("open run", "completed run", "close run");
    }

    @Test
    void autoCloseableObserverFailingToCloseFailsAPassingRun() {
        class BrokenObserver implements EventListener, AutoCloseable {
            @Override
            public void on(Event event) { }

            @Override
            public void close() throws IOException {
                throw new IOException("disk full");
            }
        }

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", "pay")))
                .observer(lifetime -> new BrokenObserver())
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).isInstanceOf(IOException.class).hasMessage("disk full");
    }

    @Test
    void autoCloseableObserverFailingToCloseIsSuppressedWhenAScenarioFailed() {
        class BrokenObserver implements EventListener, AutoCloseable {
            @Override
            public void on(Event event) { }

            @Override
            public void close() {
                throw new UncheckedIOException(new IOException("disk full"));
            }
        }

        Result result = Launcher.builder(engine, objects, resolvers)
                .features(List.of(feature("checkout", scenario("pay", fail("payment declined")))))
                .observer(lifetime -> new BrokenObserver())
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure())
                .hasMessage("1 node failed: pay (pay)")
                .hasRootCauseMessage("payment declined");
        assertThat(result.failure().getSuppressed())
                .anySatisfy(error -> assertThat(error).isInstanceOf(UncheckedIOException.class)
                        .hasMessageContaining("disk full"));
    }

    @Test
    void theBuilderRefusesWhatCannotRun() {
        Launcher.Builder builder = Launcher.builder(engine, objects, resolvers);

        assertThatThrownBy(() -> builder.parallelism(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.scope(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------------------------------------

    /** A specification of no features, holding run arounds and observers, as a compilation of glue lists them. */
    private static ExecutableSpecification hooks(List<AroundDefinition> arounds, List<ObserverDefinition> observers) {
        return new Specification(List.of(), List.of(), arounds, observers, List.of());
    }

    private static AroundDefinition runAround(Middleware middleware, int order, Class<?>... glue) {
        return new AroundDefinition("run", order, GlueFilter.NONE, null, middleware, List.of(glue));
    }

    /** A specification, as the processor generates one. */
    record Specification(List<FeatureLocation> features, List<StepDefinition> steps, List<AroundDefinition> arounds,
                         List<ObserverDefinition> observers, List<TagDefinition> tags)
            implements ExecutableSpecification {

        @Override
        public List<ParameterTypeDefinition> parameterTypes() {
            return List.of();
        }
    }

    /** A feature of the given scenarios. */
    private static Container feature(String id, Container... scenarios) {
        return new Container(descriptor(id, Descriptor.Kind.FEATURE), 1, OnChildFailure.CONTINUE, List.of(),
                List.of(), List.of(), List.of(scenarios));
    }

    /** A scenario of one step, {@code <scenario>-step}, running {@code action}. */
    private static Container scenario(String id, Action action) {
        Leaf step = new Leaf(descriptor(id + "-step", Descriptor.Kind.STEP), List.of(), List.of(), List.of(), action);
        return new Container(descriptor(id, Descriptor.Kind.SCENARIO), 1, OnChildFailure.STOP, List.of(), List.of(),
                List.of(), List.of(step));
    }

    private static Action fail(String message) {
        return lifetime -> {
            throw new AssertionError(message);
        };
    }

    /** A feature of scenarios with one step each, {@code <scenario>-step}. */
    private static Container feature(String id, String... scenarios) {
        List<Node> children = new ArrayList<>();
        for (String scenario : scenarios) {
            Leaf step = new Leaf(descriptor(scenario + "-step", Descriptor.Kind.STEP), List.of(), List.of(), List.of(),
                    lifetime -> { });
            children.add(new Container(descriptor(scenario, Descriptor.Kind.SCENARIO), 1, OnChildFailure.STOP,
                    List.of(), List.of(), List.of(), List.of(step)));
        }
        return new Container(descriptor(id, Descriptor.Kind.FEATURE), 1, OnChildFailure.CONTINUE, List.of(),
                List.of(), List.of(), children);
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind) {
        return new Descriptor(id, kind, id, null, null, Location.UNKNOWN, List.of());
    }

    /** The ids of a tree, depth first. */
    private static List<String> ids(Node node) {
        List<String> ids = new ArrayList<>();
        ids.add(node.descriptor().id());
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                ids.addAll(ids(child));
            }
        }
        return ids;
    }
}
