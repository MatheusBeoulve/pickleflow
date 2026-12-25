package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.NodeCompleted;
import io.github.pickleflow.interchange.events.Plan;
import io.github.pickleflow.interchange.events.PlanNode;
import io.github.pickleflow.interchange.events.PlanPolicy;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.RunEvents;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Policy;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.api.Value;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterchangeEventsTest {

    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    private final List<RunEvent> told = new ArrayList<>();
    private final InterchangeEvents events = new InterchangeEvents(told::add);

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
        events.on(new Completed(scenario, new Result(Status.PASSED, null, Duration.ofMillis(3)), NOW));
        assertThat(told).isEmpty();

        events.on(new Started(run, NOW));

        assertThat(told).hasSize(3);
        Plan plan = (Plan) told.get(0);
        assertThat(plan.producer()).isEqualTo(InterchangeEvents.PRODUCER);
        PlanNode buy = plan.root().children().get(0);
        assertThat(buy.kind()).isEqualTo(Kind.SCENARIO);
        assertThat(buy.leaf()).isTrue();
        assertThat(buy.path()).isEqualTo("features/shop/cart.feature");
        assertThat(buy.line()).isEqualTo(15);
        assertThat(((NodeCompleted) told.get(1)).node()).isEqualTo(scenario.descriptor().id());

    }

    @Test
    void contentOverTheCapIsLeftOutAndTheEventTellsOfIt() {
        List<RunEvent> capped = new ArrayList<>();
        InterchangeEvents threeBytes = new InterchangeEvents(capped::add, 3);
        threeBytes.on(new Started(run, NOW));

        threeBytes.on(new Published(scenario, Published.ATTACHMENT, Map.of("name", new Value.Text("shot")),
                new Content("image/png", new Content.Binary(new byte[] {1, 2, 3, 4})), NOW));
        threeBytes.on(new Published(scenario, Published.LOG, Map.of(),
                new Content("text/plain", new Content.Text("né")), NOW));
        threeBytes.on(new Published(scenario, Published.LOG, Map.of(),
                new Content("text/plain", new Content.Text("néé")), NOW));

        assertThat(RunEvents.write(capped.get(2)))
                .doesNotContainKey("content")
                .containsEntry("data", Map.of("name", "shot",
                        Published.OMITTED, Map.of("mediaType", "image/png", "bytes", BigDecimal.valueOf(4))));
        assertThat(RunEvents.write(capped.get(3))).as("three bytes of UTF-8 are not over the cap")
                .containsEntry("content", Map.of("mediaType", "text/plain", "text", "né"));
        assertThat(RunEvents.write(capped.get(4))).doesNotContainKey("content")
                .containsEntry("data", Map.of(Published.OMITTED,
                        Map.of("mediaType", "text/plain", "bytes", BigDecimal.valueOf(5))));
        assertThatThrownBy(() -> new InterchangeEvents(capped::add, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void policiesAreDeclaredInThePlanAndPublishedBytesTravelAsBase64() {
        Leaf retried = new Leaf(new Descriptor("features/pay.feature:3", Descriptor.Kind.SCENARIO, "Pay", "scenario",
                null, Location.UNKNOWN, List.of()),
                List.of(new Policy("@Retry", Map.of(Policy.RERUNS, new Value.Flag(true),
                        "attempts", new Value.Decimal(BigDecimal.TWO)), Execution::proceed)),
                List.of(), List.of(), lifetime -> { });
        Container planned = new Container(new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null,
                Location.UNKNOWN, List.of()), 1, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(retried));

        events.on(new Started(planned, NOW));
        events.on(new Published(retried, "com.acme.shot",
                Map.of("page", new Value.Items(List.of(new Value.Text("pay")))),
                new Content("image/png", new Content.Binary(new byte[] {1, 2, 3})), NOW));

        PlanPolicy policy = ((Plan) told.get(0)).root().children().get(0).policies().get(0);
        assertThat(policy.name()).isEqualTo("@Retry");
        assertThat(policy.reruns()).isTrue();
        assertThat(policy.attributes()).containsOnlyKeys(Policy.RERUNS, "attempts");
        assertThat(RunEvents.write(told.get(2)))
                .containsEntry("type", "com.acme.shot")
                .containsEntry("data", Map.of("page", List.of("pay")))
                .containsEntry("content", Map.of("mediaType", "image/png", "base64", "AQID"));
    }

    @Test
    void theSameThrowableKeepsItsIdAndTellsOfItsCauseAndWhatItSuppressed() {
        AssertionError cause = new AssertionError("boom");
        IllegalStateException closing = new IllegalStateException("close broke");
        AssertionError wrapper = new AssertionError("1 node failed", cause);
        wrapper.addSuppressed(closing);

        events.on(new Started(run, NOW));
        events.on(new Completed(scenario, new Result(Status.FAILED, cause, Duration.ZERO), NOW));
        events.on(new Completed(run, new Result(Status.FAILED, wrapper, Duration.ZERO), NOW));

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
