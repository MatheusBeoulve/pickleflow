package io.pickleflow.platform.api;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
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
    private static final Concurrency SERIAL = new Concurrency(Concurrency.Mode.SERIAL, 1);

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
    void nodesCarryOrderConcurrencyConstraintsAndEffectiveTags() {
        Container run = pricingRun();
        Container feature = (Container) run.children().getFirst();
        Container rule = (Container) feature.children().getFirst();
        Container member = (Container) walk(run).filter(node -> node.descriptor().id().equals("pricing.feature:9"))
                .findFirst().orElseThrow();

        assertThat(run.concurrency()).isEqualTo(new Concurrency(Concurrency.Mode.PARALLEL, 4));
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
    void anExecutableSpecificationHoldsTheFeaturesOfOneFile() {
        ExecutableSpecification pricingFile = new ExecutableSpecification() {
            @Override
            public List<Container> features() {
                return List.of(pricingFeature());
            }

            @Override
            public List<Class<?>> glue() {
                return List.of(PricingSteps.class);
            }
        };

        assertThat(pricingFile.features()).singleElement()
                .satisfies(feature -> assertThat(feature.descriptor().kind()).isEqualTo(Descriptor.Kind.FEATURE));
        assertThat(pricingFile.glue()).containsExactly(PricingSteps.class);
        assertThat(new PendingException()).hasMessage("not implemented yet");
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
    }

    // What generated code would look like: the feature's data as constants, lambdas only calling glue.

    private static Container pricingRun() {
        return new Container(new Descriptor("run", Descriptor.Kind.RUN, "pricing-suite", "run", null, Location.UNKNOWN,
                List.of()), new Concurrency(Concurrency.Mode.PARALLEL, 4), OnChildFailure.CONTINUE,
                List.of(), List.of(), List.of(), List.of(pricingFeature()));
    }

    private static Container pricingFeature() {
        Container outline = container(descriptor("pricing.feature:5", Descriptor.Kind.OUTLINE, "Discount for <kind>",
                null, 5, 5), List.of(), List.of(container(descriptor("pricing.feature:7", Descriptor.Kind.EXAMPLES,
                "", null, 7, 7), List.of(), List.of(
                        scenario(9, "member", 90),
                        scenario(10, "staff", 80)))));
        Container rule = container(descriptor("pricing.feature:4", Descriptor.Kind.RULE, "Discounts stack", "rule", 4,
                3, DOMAIN, LOCK), List.of(new Lock("prices-db", Lock.Access.WRITE)), List.of(outline));
        return container(descriptor("pricing.feature:2", Descriptor.Kind.FEATURE, "Pricing", "feature", 2, 1, DOMAIN),
                List.of(), List.of(rule));
    }

    private static Container scenario(int line, String kind, int total) {
        Leaf step = new Leaf(descriptor("pricing.feature:6@" + line, Descriptor.Kind.STEP, "Then the total is " + total,
                "step", 6, 7, DOMAIN, LOCK), List.of(), List.of(), List.of(),
                lifetime -> lifetime.getInstance(PricingSteps.class).totalIs(total));
        return new Container(descriptor("pricing.feature:" + line, Descriptor.Kind.SCENARIO, "Discount for " + kind,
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
        public Lifetime open(String scope) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
        }
    }
}
