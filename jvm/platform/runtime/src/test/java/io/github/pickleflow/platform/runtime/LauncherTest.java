package io.github.pickleflow.platform.runtime;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.platform.api.Action;
import io.github.pickleflow.platform.api.Around;
import io.github.pickleflow.platform.api.AroundDefinition;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.FeatureLocation;
import io.github.pickleflow.platform.api.GlueFilter;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.ObserverDefinition;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.ParameterTypeDefinition;
import io.github.pickleflow.platform.api.PendingException;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.StepDefinition;
import io.github.pickleflow.platform.api.TagDefinition;
import io.github.pickleflow.platform.api.Value;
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
import java.util.Map;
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

    private final DefaultEngine engine = new DefaultEngine(2, Clock.systemUTC());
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
        Around around = new Around("around", Around.Kind.AROUND, execution -> execution.proceed());

        Launcher launcher = Launcher.builder(engine, objects)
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

        Result result = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay")))
                .glue(CheckoutSteps.class)
                .listener(noting)
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(objects.log()).containsExactly("glue CheckoutSteps", "open run", "completed run", "close run");
    }

    @Test
    void releasingClosesTheRunLifetimeWithoutRegisteringGlueOrRunningAnything() {
        List<Event> events = new ArrayList<>();
        Around around = new Around("around", Around.Kind.AROUND, execution -> {
            objects.note("around");
            execution.proceed();
        });

        Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay")))
                .glue(CheckoutSteps.class)
                .around(around)
                .listener(events::add)
                .build()
                .release();

        assertThat(objects.log()).containsExactly("open run", "close run");
        assertThat(events).isEmpty();
    }

    @Test
    void observersAreMadeFromTheRunLifetimeAndSeeTheWholeRun() {
        AtomicReference<@Nullable Report> report = new AtomicReference<>();

        Launcher.builder(engine, objects)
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

        Launcher launcher = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay")))
                .glue(CheckoutSteps.class)
                .around(new Around("outer", Around.Kind.AROUND, outer))
                .specifications(List.of(hooks, hooks(List.of(runAround(hookAround, 0, Report.class)),
                        List.of(new ObserverDefinition(0, null, hookObserver, List.of(Report.class))))))
                .build();
        Result result = launcher.run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(launcher.plan().arounds()).as("the same hook, listed twice, wraps once")
                .extracting(Around::middleware).containsExactly(outer, hookAround);
        assertThat(launcher.glue()).containsExactly(CheckoutSteps.class, Report.class);
        assertThat(calls).containsExactly("builder around", "hook around RUN",
                "observed [Started, AroundStarted, AroundStarted, AroundFinished, AroundFinished, Finished, Completed]");
    }

    @Test
    void theSelectionKeepsMatchingNodesWithWhatHoldsThemAndWhatTheyHold() {
        Launcher launcher = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay", "refund"), feature("refunds", "partial")))
                .select(node -> node.descriptor().id().equals("refund"))
                .build();

        assertThat(ids(launcher.plan())).containsExactly("run", "checkout", "refund", "refund-step");
    }

    @Test
    void selectingAContainerKeepsAllOfIt() {
        Launcher launcher = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay"), feature("refunds", "partial")))
                .select(node -> node.descriptor().id().equals("refunds"))
                .build();

        assertThat(ids(launcher.plan())).containsExactly("run", "refunds", "partial", "partial-step");
    }

    @Test
    void aFailingListenerKeepsNoOtherFromTheEvents() {
        List<Event> seen = Collections.synchronizedList(new ArrayList<>());

        Result result = Launcher.builder(engine, objects)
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

        Result result = Launcher.builder(engine, objects)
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

        Result result = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay")))
                .around(new Around("failing", Around.Kind.AROUND, failing))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).hasMessage("run hook");
        assertThat(result.failure().getSuppressed()).extracting(Throwable::getMessage).containsExactly("closing run");
    }

    @Test
    void aPlanTheEngineRefusesStillClosesTheRunLifetime() {
        Launcher launcher = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay"), feature("checkout", "again")))
                .build();

        assertThatThrownBy(launcher::run).isInstanceOf(IllegalArgumentException.class);
        assertThat(objects.log()).containsExactly("open run", "close run");
    }

    @Test
    void aRunOpensTheConfiguredScope() {
        Launcher.builder(engine, objects).scope("suite").build().run();

        assertThat(objects.log()).containsExactly("open suite", "close suite");
    }

    @Test
    void discoveringWithALoaderThatHasNoSpecificationsAddsNone() {
        Launcher launcher = Launcher.builder(engine, objects)
                .discover(new ClassLoader(null) { })
                .build();

        assertThat(launcher.plan().children()).isEmpty();
    }

    @Test
    void aRunFailsWhenAFeatureOrScenarioFailsThoughItsNodeContinues() {
        Result result = Launcher.builder(engine, objects)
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

        Result result = Launcher.builder(engine, objects)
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
        Result result = Launcher.builder(engine, objects)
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
        Policy retrying = new Policy("retry once", Map.of(Policy.RERUNS, new Value.Flag(true)), retryOnce);
        Container retried = new Container(flaky.descriptor(), flaky.parallelism(), flaky.onChildFailure(),
                List.of(retrying), flaky.arounds(), flaky.constraints(), flaky.children());

        Result result = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", retried)))
                .build()
                .run();

        assertThat(attempts).hasSize(2);
        assertThat(result.status()).isEqualTo(Status.PASSED);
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
            Launcher launcher = Launcher.builder(engine, objects).discover(loader).build();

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
        Launcher launcher = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay", "refund")))
                .specifications(List.of(hooks(List.of(runAround(hook, 0)), List.of())))
                .select(node -> node.descriptor().id().equals("refund"))
                .build();

        assertThat(launcher.plan().arounds()).extracting(Around::middleware).containsExactly(hook);
        assertThat(ids(launcher.plan())).containsExactly("run", "checkout", "refund", "refund-step");
    }

    @Test
    void filesLeftOutAreNotBuiltButStillReachTheRunAroundsOfTheirPackage(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("kept.feature"), """
                Feature: Kept
                  Scenario: Runs
                """);
        Files.createDirectories(directory.resolve("other"));
        Files.writeString(directory.resolve("other/broken.feature"), "this is no Gherkin\n");
        Middleware hook = execution -> execution.proceed();
        AroundDefinition otherAround = new AroundDefinition("Other.around", "run", 0, GlueFilter.NONE, "other", hook,
                List.of(Report.class));
        ExecutableSpecification specification = new Specification(
                List.of(new FeatureLocation.Directory(directory.toUri())), List.of(), List.of(otherAround), List.of(),
                List.of());
        List<Launcher.FeatureFile> seen = new ArrayList<>();

        Launcher launcher = Launcher.builder(engine, objects)
                .specifications(List.of(specification))
                .files(file -> {
                    seen.add(file);
                    return file.path().equals("kept.feature");
                })
                .build();

        assertThat(seen).extracting(Launcher.FeatureFile::path).containsExactly("kept.feature", "other/broken.feature");
        assertThat(seen).extracting(Launcher.FeatureFile::uri)
                .containsExactly(directory.resolve("kept.feature").toUri(),
                        directory.resolve("other/broken.feature").toUri());
        assertThat(launcher.plan().children()).as("the broken file is not parsed, so it does not fail")
                .extracting(node -> node.descriptor().id()).containsExactly("kept.feature:1");
        assertThat(launcher.plan().arounds()).as("its package still reaches the run around")
                .extracting(Around::middleware).containsExactly(hook);
        assertThat(launcher.glue()).containsExactly(Report.class);

        Launcher everything = Launcher.builder(engine, new TestObjectContainer())
                .specifications(List.of(specification))
                .build();
        assertThat(everything.plan().children()).extracting(node -> node.descriptor().id())
                .containsExactly("kept.feature:1", "other/broken.feature");
    }

    @Test
    void narrowingALauncherKeepsItsRunNodeGlueAndObserversWithoutBuildingAgain() {
        Middleware hook = execution -> execution.proceed();
        AtomicReference<@Nullable Report> report = new AtomicReference<>();
        Launcher launcher = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay", "refund"), feature("refunds", "partial")))
                .specifications(List.of(hooks(List.of(runAround(hook, 0)), List.of())))
                .glue(Report.class)
                .observer(lifetime -> {
                    report.set(lifetime.getInstance(Report.class));
                    return report.get();
                })
                .parallelism(3)
                .name("nightly")
                .select(node -> node.descriptor().id().equals("checkout"))
                .build();

        Launcher narrowed = launcher.select(node -> node.descriptor().id().equals("refund"));

        assertThat(ids(narrowed.plan())).containsExactly("run", "checkout", "refund", "refund-step");
        assertThat(narrowed.plan().descriptor()).isEqualTo(launcher.plan().descriptor());
        assertThat(narrowed.plan().parallelism()).isEqualTo(3);
        assertThat(narrowed.plan().arounds()).extracting(Around::middleware).containsExactly(hook);
        assertThat(narrowed.glue()).isEqualTo(launcher.glue());
        assertThat(ids(launcher.plan())).as("the launcher narrowed from is left as it was")
                .containsExactly("run", "checkout", "pay", "pay-step", "refund", "refund-step");
        assertThat(launcher.select(node -> node.descriptor().id().equals("partial")).plan().children())
                .as("what the builder's selection left out is not there to narrow to").isEmpty();

        assertThat(narrowed.run().status()).isEqualTo(Status.PASSED);
        assertThat(objects.log()).containsExactly("glue Report", "open run", "close run");
        assertThat(report.get()).isNotNull();
        assertThat(report.get().seen).contains("Started", "Completed");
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

        Result result = Launcher.builder(engine, objects)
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

        Result result = Launcher.builder(engine, failingObjects)
                .features(List.of(feature("checkout", "pay")))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).isInstanceOf(AssertionError.class).hasMessage("mock not verified");
    }

    @Test
    void anAssertionErrorFromClosingTheRunLifetimeIsSuppressedInAFailingRun() {
        ObjectContainer failingObjects = failingCloseObjects(new AssertionError("closing run error"));

        Result result = Launcher.builder(engine, failingObjects)
                .features(List.of(feature("checkout", "pay")))
                .around(new Around("run hook", Around.Kind.AROUND, execution -> {
                    throw new IllegalStateException("run hook");
                }))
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

        Result result = Launcher.builder(engine, objects)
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

            CloseableObserver(String name) {
                this.name = name;
            }

            @Override
            public void on(Event event) { }

            @Override
            public void close() {
                log.add("close " + name);
            }
        }

        Result result = Launcher.builder(engine, objects)
                .features(List.of(feature("checkout", "pay")))
                .listener(event -> {
                    if (event instanceof Completed completed && completed.node().descriptor().kind() == Descriptor.Kind.RUN) {
                        objects.note("completed run");
                        log.add("completed run");
                    }
                })
                .observer(lifetime -> new CloseableObserver("first"))
                .observer(lifetime -> new CloseableObserver("second"))
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(log).containsExactly("completed run", "close second", "close first");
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

        Result result = Launcher.builder(engine, objects)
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

        Result result = Launcher.builder(engine, objects)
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
        Launcher.Builder builder = Launcher.builder(engine, objects);

        assertThatThrownBy(() -> builder.parallelism(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.scope(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------------------------------------

    /** A specification of no features, holding run arounds and observers, as a compilation of glue lists them. */
    private static ExecutableSpecification hooks(List<AroundDefinition> arounds, List<ObserverDefinition> observers) {
        return new Specification(List.of(), List.of(), arounds, observers, List.of());
    }

    private static AroundDefinition runAround(Middleware middleware, int order, Class<?>... glue) {
        return new AroundDefinition("Report.around", "run", order, GlueFilter.NONE, null, middleware, List.of(glue));
    }

    /** A specification, as the indexer generates one. */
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
