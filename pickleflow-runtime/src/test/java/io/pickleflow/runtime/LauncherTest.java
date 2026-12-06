package io.pickleflow.runtime;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Node;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.RunHooks;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LauncherTest {

    private final DefaultEngine engine = new DefaultEngine(path -> null, 2, Clock.systemUTC());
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
    void thePlanPutsTheFeaturesOfEverySpecificationUnderTheRunNode() {
        Middleware around = execution -> execution.proceed();

        Launcher launcher = Launcher.builder(engine, objects)
                .specifications(List.of(specification(List.of(CheckoutSteps.class), feature("checkout", "pay")),
                        specification(List.of(CheckoutSteps.class, Report.class), feature("refunds", "refund"))))
                .glue(Report.class)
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
                .specifications(List.of(specification(List.of(CheckoutSteps.class), feature("checkout", "pay"))))
                .listener(noting)
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(objects.log()).containsExactly("glue CheckoutSteps", "open run", "completed run", "close run");
    }

    @Test
    void observersAreMadeFromTheRunLifetimeAndSeeTheWholeRun() {
        AtomicReference<@Nullable Report> report = new AtomicReference<>();

        Launcher.builder(engine, objects)
                .specifications(List.of(specification(List.of(), feature("checkout", "pay"))))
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
    void runHooksWrapAndObserveTheRunOnceEach() {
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
        RunHooks hooks = hooks(List.of(hookAround), List.of(hookObserver), List.of(Report.class));

        Launcher launcher = Launcher.builder(engine, objects)
                .specifications(List.of(specification(List.of(CheckoutSteps.class), feature("checkout", "pay"))))
                .around(outer)
                .hooks(List.of(hooks, hooks(List.of(hookAround), List.of(hookObserver), List.of(Report.class))))
                .build();
        Result result = launcher.run();

        assertThat(result.status()).isEqualTo(Status.PASSED);
        assertThat(launcher.plan().arounds()).as("the same hook, listed twice, wraps once")
                .containsExactly(outer, hookAround);
        assertThat(launcher.glue()).containsExactly(Report.class, CheckoutSteps.class);
        assertThat(calls).containsExactly("builder around", "hook around RUN",
                "observed [Started, Finished, Completed]");
    }

    @Test
    void theSelectionKeepsMatchingNodesWithWhatHoldsThemAndWhatTheyHold() {
        Launcher launcher = Launcher.builder(engine, objects)
                .specifications(List.of(specification(List.of(),
                        feature("checkout", "pay", "refund"), feature("refunds", "partial"))))
                .select(node -> node.descriptor().id().equals("refund"))
                .build();

        assertThat(ids(launcher.plan())).containsExactly("run", "checkout", "refund", "refund-step");
    }

    @Test
    void selectingAContainerKeepsAllOfIt() {
        Launcher launcher = Launcher.builder(engine, objects)
                .specifications(List.of(specification(List.of(), feature("checkout", "pay"),
                        feature("refunds", "partial"))))
                .select(node -> node.descriptor().id().equals("refunds"))
                .build();

        assertThat(ids(launcher.plan())).containsExactly("run", "refunds", "partial", "partial-step");
    }

    @Test
    void aFailingListenerKeepsNoOtherFromTheEvents() {
        List<Event> seen = Collections.synchronizedList(new ArrayList<>());

        Result result = Launcher.builder(engine, objects)
                .specifications(List.of(specification(List.of(), feature("checkout", "pay"))))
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
                .specifications(List.of(specification(List.of(), feature("checkout", "pay"))))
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
                .specifications(List.of(specification(List.of(), feature("checkout", "pay"))))
                .around(failing)
                .build()
                .run();

        assertThat(result.status()).isEqualTo(Status.FAILED);
        assertThat(result.failure()).hasMessage("run hook");
        assertThat(result.failure().getSuppressed()).extracting(Throwable::getMessage).containsExactly("closing run");
    }

    @Test
    void aPlanTheEngineRefusesStillClosesTheRunLifetime() {
        Launcher launcher = Launcher.builder(engine, objects)
                .specifications(List.of(specification(List.of(), feature("checkout", "pay"),
                        feature("checkout", "again"))))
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
    void theBuilderRefusesWhatCannotRun() {
        Launcher.Builder builder = Launcher.builder(engine, objects);

        assertThatThrownBy(() -> builder.parallelism(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> builder.scope(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------------------------------------------------------------------------------

    private static ExecutableSpecification specification(List<Class<?>> glue, Container... features) {
        return new ExecutableSpecification() {
            @Override
            public List<Container> features() {
                return List.of(features);
            }

            @Override
            public List<Class<?>> glue() {
                return glue;
            }
        };
    }

    private static RunHooks hooks(List<Middleware> arounds, List<Function<Lifetime, EventListener>> observers,
                                  List<Class<?>> glue) {
        return new RunHooks() {
            @Override
            public List<Middleware> arounds() {
                return arounds;
            }

            @Override
            public List<Function<Lifetime, EventListener>> observers() {
                return observers;
            }

            @Override
            public List<Class<?>> glue() {
                return glue;
            }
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
