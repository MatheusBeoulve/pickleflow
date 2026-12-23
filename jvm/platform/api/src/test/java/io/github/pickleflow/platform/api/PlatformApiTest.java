package io.github.pickleflow.platform.api;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Builds the tree of the "Pricing" feature the way generated code would, and checks it says what the feature file
 * says:
 *
 * <pre>
 * &#64;Domain("Billing")
 * Feature: Pricing
 *   &#64;ResourceLock("prices-db")
 *   Rule: Discounts stack
 *     Scenario Outline: Discount for &lt;kind&gt;
 *       Then the total is &lt;total&gt;
 *       Examples:
 *         | kind   | total |
 *         | member | 90    |
 *         | staff  | 80    |
 * </pre>
 */
class PlatformApiTest {

    private static final URI PRICING = URI.create("classpath:features/pricing.feature");
    private static final Tag DOMAIN = Tag.of("Domain", "Billing");
    private static final Tag LOCK = Tag.of("ResourceLock", "prices-db");
    private static final int SERIAL = 1;

    /** A glue class the steps are bound to. */
    static final class PricingSteps {
        final List<Integer> totals = new ArrayList<>();

        void totalIs(int total) {
            totals.add(total);
        }
    }

    @Test
    void treeMirrorsTheFeatureFile() {
        Node run = pricingRun();

        assertThat(walk(run)).extracting(node -> node.descriptor().kind(), node -> node.descriptor().name(),
                        node -> node.descriptor().scope())
                .containsExactly(
                        tuple(Descriptor.Kind.RUN, "pricing-suite", "run"),
                        tuple(Descriptor.Kind.FEATURE, "Pricing", "feature"),
                        tuple(Descriptor.Kind.RULE, "Discounts stack", "rule"),
                        tuple(Descriptor.Kind.OUTLINE, "Discount for <kind>", null),
                        tuple(Descriptor.Kind.EXAMPLES, "", null),
                        tuple(Descriptor.Kind.SCENARIO, "Discount for member", "scenario"),
                        tuple(Descriptor.Kind.STEP, "Then the total is 90", "step"),
                        tuple(Descriptor.Kind.SCENARIO, "Discount for staff", "scenario"),
                        tuple(Descriptor.Kind.STEP, "Then the total is 80", "step"));
    }

    @Test
    void nodesCarryOrderParallelismConstraintsAndEffectiveTags() {
        Container run = pricingRun();
        Container feature = (Container) run.children().getFirst();
        Container rule = (Container) feature.children().getFirst();
        Container member = (Container) walk(run).filter(node -> node.descriptor().id().equals("features/pricing.feature:9"))
                .findFirst().orElseThrow();

        assertThat(run.parallelism()).isEqualTo(4);
        assertThat(feature.onChildFailure()).isEqualTo(OnChildFailure.CONTINUE);
        assertThat(rule.constraints()).containsExactly(new Lock("prices-db", Lock.Access.WRITE));
        assertThat(member.onChildFailure()).isEqualTo(OnChildFailure.STOP);
        assertThat(member.descriptor().tags()).containsExactly(DOMAIN, LOCK);
        assertThat(member.descriptor().location()).isEqualTo(new Location(9, 11));
    }

    @Test
    void actionsAndMiddlewareAreWhatGeneratedCodeCalls() throws Throwable {
        Leaf step = (Leaf) walk(pricingRun()).filter(Leaf.class::isInstance).findFirst().orElseThrow();
        PricingSteps glue = new PricingSteps();
        Lifetime lifetime = new SingleObjectLifetime(glue);

        step.action().run(lifetime);

        assertThat(glue.totals).containsExactly(90);
        assertThat(step.arounds()).isEmpty();
    }

    @Test
    void anExecutableSpecificationSaysWhereItsFeaturesAreAndWhatGlueTheyBindTo() throws Throwable {
        List<String> ran = new ArrayList<>();
        StepDefinition total = new StepDefinition(
                new StepType("PricingSteps#total", StepType.Kind.THEN, "the total is {int}",
                        StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE, "", "", ""),
                GlueFilter.NONE, null, null, (lifetime, values, argument) -> ran.add("total " + values.get(0)),
                List.of(PricingSteps.class));
        ExecutableSpecification pricing = new ExecutableSpecification() {
            @Override
            public List<FeatureLocation> features() {
                return List.of(new FeatureLocation.Classpath("features", List.of("features/pricing.feature")));
            }

            @Override
            public List<StepDefinition> steps() {
                return List.of(total);
            }

            @Override
            public List<ParameterTypeDefinition> parameterTypes() {
                return List.of();
            }

            @Override
            public List<AroundDefinition> arounds() {
                return List.of();
            }

            @Override
            public List<ObserverDefinition> observers() {
                return List.of();
            }

            @Override
            public List<TagDefinition> tags() {
                return List.of();
            }
        };

        pricing.steps().get(0).action().run(new SingleObjectLifetime(new PricingSteps()), List.of("90"), null);

        assertThat(pricing.features()).containsExactly(
                new FeatureLocation.Classpath("features", List.of("features/pricing.feature")));
        assertThat(ran).containsExactly("total 90");
        assertThat(total.glue()).containsExactly(PricingSteps.class);
    }

    @Test
    void eventsCountAttemptsFromOne() {
        Container run = pricingRun();
        Instant now = Instant.parse("2026-12-06T12:00:00Z");
        Result passed = new Result(Status.PASSED, null, Duration.ofMillis(15));

        assertThat(new Started(run, 1, now).timestamp()).isEqualTo(now);
        assertThat(new Finished(run, 1, passed, now.plusMillis(15)).result()).isEqualTo(passed);
        assertThat(new Completed(run, 0, new Result(Status.SKIPPED, null, Duration.ZERO), now).attempts()).isZero();

        assertThatThrownBy(() -> new Started(run, 0, now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Started(run, 1, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Finished(run, 0, passed, now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Finished(run, 1, passed, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Completed(run, -1, passed, now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Completed(run, 0, passed, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aResultEndsWithWhatItsStatusSays() {
        AssertionError failure = new AssertionError("expected 90");
        PendingException pending = new PendingException();

        assertThat(new Result(Status.FAILED, failure, Duration.ZERO).failure()).isSameAs(failure);
        assertThat(new Result(Status.PENDING, pending, Duration.ZERO).failure()).isSameAs(pending);

        assertThatThrownBy(() -> new Result(Status.PASSED, failure, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Result(Status.SKIPPED, failure, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Result(Status.FAILED, null, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Result(Status.PENDING, failure, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Result(Status.PASSED, null, Duration.ofNanos(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Result(null, null, Duration.ZERO)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aPendingExceptionSaysWhatIsMissing() {
        PendingException step = new PendingException("the refund step");

        assertThat(new PendingException()).hasMessage("not implemented yet").hasNoCause();
        assertThat(new PendingException("todo")).hasMessage("todo").hasNoCause();
        assertThat(new PendingException("1 node is pending", step)).hasMessage("1 node is pending").hasCause(step);
        assertThat(new PendingException("todo", null)).hasNoCause();
    }

    /** Glue observing the run, as an {@code @Observer} method's class would. */
    static final class RunReport {
        final List<String> seen = new ArrayList<>();
    }

    @Test
    void anObserverMakesItsListenerFromTheRunsLifetime() {
        ObserverDefinition observer = new ObserverDefinition(0, null, lifetime -> {
            RunReport report = lifetime.getInstance(RunReport.class);
            return event -> report.seen.add(event.getClass().getSimpleName() + " " + event.node().descriptor().id());
        }, List.of(RunReport.class));
        RunReport report = new RunReport();
        Container run = pricingRun();

        EventListener listener = observer.observer().apply(new SingleObjectLifetime(report));
        listener.on(new Started(run, 1, Instant.parse("2026-12-06T12:00:00Z")));

        assertThat(observer.glue()).containsExactly(RunReport.class);
        assertThat(report.seen).containsExactly("Started " + run.descriptor().id());
    }

    @Test
    void tagDefinitionsRefuseAnEmptyPool() {
        assertThatThrownBy(() -> new TagDefinition.Pool("browsers", 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recordsRejectWhatTheTreeCannotHold() {
        assertThatThrownBy(() -> descriptor(" ", Descriptor.Kind.STEP, "x", null, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> descriptor("a:1", Descriptor.Kind.RULE, "x", " ", 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Lock(" ", Lock.Access.READ)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Permit("browsers", 0)).isInstanceOf(IllegalArgumentException.class);

        List<Node> children = new ArrayList<>();
        Container container = new Container(descriptor("a:1", Descriptor.Kind.RULE, "x", null, 1, 1), SERIAL,
                OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), children);
        children.add(container);
        assertThat(container.children()).as("children are copied").isEmpty();

        Descriptor rule = descriptor("a:2", Descriptor.Kind.RULE, "x", null, 2, 1);
        assertThat(new Container(rule, 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of())
                .parallelism()).as("0 leaves it to the runtime").isZero();
        assertThatThrownBy(() -> new Container(rule, -1, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    // What generated code would look like: the feature's data as constants, lambdas only calling glue.

    private static Container pricingRun() {
        return new Container(new Descriptor("run", Descriptor.Kind.RUN, "pricing-suite", "run", null, Location.UNKNOWN,
                List.of()), 4, OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of(pricingFeature()));
    }

    private static Container pricingFeature() {
        Container outline = container(descriptor("features/pricing.feature:5", Descriptor.Kind.OUTLINE, "Discount for <kind>",
                null, 5, 5), List.of(), List.of(container(descriptor("features/pricing.feature:7", Descriptor.Kind.EXAMPLES,
                "", null, 7, 7), List.of(), List.of(
                        scenario(9, "member", 90),
                        scenario(10, "staff", 80)))));
        Container rule = container(descriptor("features/pricing.feature:4", Descriptor.Kind.RULE, "Discounts stack", "rule", 4,
                3, DOMAIN, LOCK), List.of(new Lock("prices-db", Lock.Access.WRITE)), List.of(outline));
        return container(descriptor("features/pricing.feature:2", Descriptor.Kind.FEATURE, "Pricing", "feature", 2, 1, DOMAIN),
                List.of(), List.of(rule));
    }

    private static Container scenario(int line, String kind, int total) {
        Leaf step = new Leaf(descriptor("features/pricing.feature:6@" + line, Descriptor.Kind.STEP, "Then the total is " + total,
                "step", 6, 7, DOMAIN, LOCK), List.of(), List.of(), List.of(),
                lifetime -> lifetime.getInstance(PricingSteps.class).totalIs(total));
        return new Container(descriptor("features/pricing.feature:" + line, Descriptor.Kind.SCENARIO, "Discount for " + kind,
                "scenario", line, 11, DOMAIN, LOCK), SERIAL, OnChildFailure.STOP, List.of(), List.of(), List.of(),
                List.of(step));
    }

    private static Container container(Descriptor descriptor, List<Constraint> constraints, List<Node> children) {
        return new Container(descriptor, SERIAL, OnChildFailure.CONTINUE, List.of(), List.of(), constraints, children);
    }

    private static Descriptor descriptor(String id, Descriptor.Kind kind, String name, @Nullable String scope, int line,
                                         int column, Tag... tags) {
        return new Descriptor(id, kind, name, scope, PRICING, new Location(line, column), List.of(tags));
    }

    private static Stream<Node> walk(Node node) {
        return switch (node) {
            case Container container -> Stream.concat(Stream.of(container),
                    container.children().stream().flatMap(PlatformApiTest::walk));
            case Leaf leaf -> Stream.of(leaf);
        };
    }

    /** A lifetime holding one glue object, enough to run an action. */
    private record SingleObjectLifetime(Object glue) implements Lifetime {

        @Override
        public <T> T getInstance(Class<T> type) {
            return type.cast(glue);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            throw new UnsupportedOperationException();
        }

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
        public Lifetime open(String scope) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
        }
    }
}
