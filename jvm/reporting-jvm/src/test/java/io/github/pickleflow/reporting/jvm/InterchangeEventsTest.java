package io.github.pickleflow.reporting.jvm;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.reporting.api.ReportSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterchangeEventsTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private final List<RunEvent> told = new ArrayList<>();
    private boolean closed;
    private final InterchangeEvents events = new InterchangeEvents(new ReportSession() {
        @Override
        public void on(RunEvent event) {
            told.add(event);
        }

        @Override
        public void close() {
            closed = true;
        }
    });

    private final Leaf scenario = new Leaf(new Descriptor("features\\shop\\cart.feature:15@2#1",
            Descriptor.Kind.SCENARIO, "Buy", "scenario", null, new Location(15, 3), List.of()), List.of(), List.of(),
            List.of(), lifetime -> { });
    private final Container run = new Container(new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null,
            Location.UNKNOWN, List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
            List.of(scenario));

    @Test
    void aFeaturePathIsTheIdWithoutItsLineRowAndDuplicate() {
        Descriptor plain = new Descriptor("features/plain.feature", Descriptor.Kind.FEATURE, "Plain", null, null,
                Location.UNKNOWN, List.of());
        assertThat(InterchangeEvents.featurePath(run.descriptor())).isEmpty();
        assertThat(InterchangeEvents.featurePath(scenario.descriptor())).isEqualTo("features/shop/cart.feature");
        assertThat(InterchangeEvents.featurePath(plain)).isEqualTo("features/plain.feature");
    }

    @Test
    void thePlanComesFirstWithWhatHappenedBeforeTheRunWasToldOf() {
        events.on(new Completed(scenario, 1, new Result(Status.PASSED, null, Duration.ofMillis(3)), NOW));
        assertThat(told).isEmpty();

        events.on(new Started(run, 1, NOW));

        assertThat(told).hasSize(3);
        Plan plan = (Plan) told.get(0);
        assertThat(plan.producer()).isEqualTo(InterchangeEvents.PRODUCER);
        PlanNode buy = plan.root().children().get(0);
        assertThat(buy.kind()).isEqualTo(Kind.SCENARIO);
        assertThat(buy.leaf()).isTrue();
        assertThat(buy.path()).isEqualTo("features/shop/cart.feature");
        assertThat(buy.line()).isEqualTo(15);
        assertThat(((NodeCompleted) told.get(1)).node()).isEqualTo(scenario.descriptor().id());

        events.close();
        assertThat(closed).isTrue();
    }

    @Test
    void theSameThrowableKeepsItsIdAndTellsOfItsCauseAndWhatItSuppressed() {
        AssertionError cause = new AssertionError("boom");
        IllegalStateException closing = new IllegalStateException("close broke");
        AssertionError wrapper = new AssertionError("1 node failed", cause);
        wrapper.addSuppressed(closing);

        events.on(new Started(run, 1, NOW));
        events.on(new Completed(scenario, 1, new Result(Status.FAILED, cause, Duration.ZERO), NOW));
        events.on(new Completed(run, 1, new Result(Status.FAILED, wrapper, Duration.ZERO), NOW));

        Failure first = failureOf(told.get(2));
        Failure second = failureOf(told.get(3));
        assertThat(second.causeId()).isEqualTo(first.id());
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(second.suppressed()).singleElement()
                .satisfies(suppressed -> assertThat(suppressed.message()).isEqualTo("close broke"));
        assertThat(second.type()).isEqualTo(AssertionError.class.getName());
        assertThat(second.trace()).contains("1 node failed", "Caused by", "Suppressed");
        assertThatThrownBy(() -> events.on(null)).isInstanceOf(NullPointerException.class);
    }

    private static Failure failureOf(RunEvent event) {
        return Objects.requireNonNull(((NodeCompleted) event).outcome().failure());
    }
}
