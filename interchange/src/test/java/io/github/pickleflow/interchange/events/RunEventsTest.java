package io.github.pickleflow.interchange.events;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.pickleflow.interchange.results.JsonLine;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What {@link RunEvents} writes is the published shape, one line an event, and reads back whole. */
class RunEventsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant AT = Instant.parse("2026-12-23T10:00:00Z");

    private static final PlanNode STEP = new PlanNode("cart.feature:8", Kind.STEP, "When the shopper pays", true,
            "cart.feature", "file:///work/cart.feature", 8, 5, List.of(), false, List.of());
    private static final PlanNode SCENARIO = new PlanNode("cart.feature:7", Kind.SCENARIO, "Paying \"twice\"", false,
            "cart.feature", "file:///work/cart.feature", 7, 3, List.of("@Retry"), true, List.of(STEP));
    private static final PlanNode FEATURE = new PlanNode("cart.feature", Kind.FEATURE, "Cart", false, "cart.feature",
            "file:///work/cart.feature", 1, 1, List.of(), false, List.of(SCENARIO));
    private static final PlanNode RUN = new PlanNode("run", Kind.RUN, "", false, "", null, 0, 0, List.of(), false,
            List.of(FEATURE));

    private static final Failure CLOSING = new Failure("f2", null, "IOException", "", null, List.of());
    private static final Failure BOOM = new Failure("f1", "expected 2 but was 3\nat the total", "AssertionError",
            "AssertionError: expected 2 but was 3\n\tat Cart.total(Cart.java:12)", "f0", List.of(CLOSING));

    @Test
    void aRunIsWrittenOneLineAnEventInThePublishedShapeAndReadsBack() throws IOException {
        Outcome failed = new Outcome(Status.FAILED, Duration.ofMillis(20), BOOM);
        Outcome passed = new Outcome(Status.PASSED, Duration.ofMillis(11), null);
        List<RunEvent> events = List.of(
                new Plan("pickleflow-jvm", RUN, AT),
                new NodeStarted("cart.feature:7", 1, AT),
                new AroundStarted("cart.feature:7", 1, "transaction", AT),
                new NodeFinished("cart.feature:8", 1, failed, AT),
                new AroundFinished("cart.feature:7", 1, "transaction", failed, AT),
                new NodeFinished("cart.feature:7", 1, failed, AT),
                new NodeStarted("cart.feature:7", 2, AT),
                new NodeFinished("cart.feature:7", 2, passed, AT),
                new NodeCompleted("cart.feature:7", 2, passed, AT),
                new NodeCompleted("run", 1, new Outcome(Status.PENDING, Duration.ZERO, null), AT));

        Schema schema;
        try (InputStream in = Objects.requireNonNull(RunEvents.class.getResourceAsStream(RunEvents.SCHEMA))) {
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
        }
        List<Object> parsed = new ArrayList<>();
        for (RunEvent event : events) {
            String line = JsonLine.write(RunEvents.write(event));
            assertThat(line).doesNotContain("\n");
            assertThat(schema.validate(JSON.readTree(line))).as(line).isEmpty();
            parsed.add(JSON.readValue(line, Object.class));
        }
        RunEvents.Reading reading = RunEvents.read(parsed);
        assertThat(reading.problems()).isEmpty();
        assertThat(reading.events()).containsExactlyElementsOf(events);
    }

    @Test
    void badLinesAreToldOfAndEventsOfALaterVersionSkipped() {
        List<Object> lines = new ArrayList<>();
        lines.add(RunEvents.write(new Plan("py", RUN, AT)));
        lines.add(null);
        lines.add(Map.of("event", "nodeStarted", "node", "a", "attempt", 0, "at", "2026-12-23T10:00:00Z"));
        lines.add(Map.of("event", "attachment", "node", "a", "at", "2026-12-23T10:00:00Z"));
        lines.add(Map.of("event", "plan", "format", 2, "producer", "py", "root", Map.of(), "at",
                "2026-12-23T10:00:00Z"));
        lines.add(Map.of("event", "nodeStarted", "node", "a", "attempt", 1, "at", "yesterday"));
        lines.add(RunEvents.write(new NodeStarted("a", 1, AT)));

        RunEvents.Reading reading = RunEvents.read(lines);

        assertThat(reading.events()).containsExactly(new Plan("py", RUN, AT), new NodeStarted("a", 1, AT));
        assertThat(reading.problems()).satisfiesExactly(
                problem -> assertThat(problem).startsWith("line 2: an event is a JSON object"),
                problem -> assertThat(problem).startsWith("line 3: attempt must be positive"),
                problem -> assertThat(problem).startsWith("line 5: not events of format 1"),
                problem -> assertThat(problem).startsWith("line 6: at is not a UTC date-time"));
    }

    @Test
    void aDurationPastAnIntOfMillisecondsReadsBackAndOnlyWholeOnesFromZeroAreTaken() throws IOException {
        Outcome month = new Outcome(Status.PASSED, Duration.ofDays(30), null);
        NodeCompleted completed = new NodeCompleted("run", 1, month, AT);
        Object parsed = JSON.readValue(JsonLine.write(RunEvents.write(completed)), Object.class);

        assertThat(RunEvents.read(List.of(parsed)).events()).containsExactly(completed);
        assertThat(durationRead(Long.MAX_VALUE)).isEqualTo(Duration.ofMillis(Long.MAX_VALUE));
        assertThat(durationRead(3e9)).isEqualTo(Duration.ofMinutes(50_000));
        assertThat(durationRead(new BigDecimal("5.000"))).isEqualTo(Duration.ofMillis(5));
        for (Object refused : List.<Object>of(-1, 1.5, BigInteger.ONE.shiftLeft(63), 1e19, Double.NaN, "5")) {
            assertThat(RunEvents.read(List.of(completedIn(refused))).problems()).as("%s", refused)
                    .singleElement().asString().contains("durationMs is a whole number of milliseconds from 0");
        }
    }

    private static Duration durationRead(Object durationMs) {
        RunEvents.Reading reading = RunEvents.read(List.of(completedIn(durationMs)));
        assertThat(reading.problems()).isEmpty();
        return ((NodeCompleted) reading.events().getFirst()).outcome().duration();
    }

    private static Map<String, Object> completedIn(Object durationMs) {
        return Map.of("event", "nodeCompleted", "node", "run", "attempts", 1, "at", "2026-12-23T10:00:00Z",
                "outcome", Map.of("status", "PASSED", "durationMs", durationMs));
    }

    @Test
    void aPlanIsTheRunAndALeafHoldsNothing() {
        assertThatThrownBy(() -> new Plan("py", FEATURE, AT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PlanNode("s", Kind.STEP, "", true, "", null, 0, 0, List.of(), false,
                List.of(STEP))).isInstanceOf(IllegalArgumentException.class);
        assertThat(RUN.displayName()).isEqualTo("run");
        assertThat(FEATURE.displayName()).isEqualTo("Cart");
    }

    @Test
    void anUntitledExamplesTableIsNamedExamplesAndAnyOtherUnnamedNodeByItsId() {
        PlanNode untitled = new PlanNode("cart.feature:14", Kind.EXAMPLES, " ", false, "cart.feature", null, 14, 5,
                List.of(), false, List.of());
        PlanNode titled = new PlanNode("cart.feature:20", Kind.EXAMPLES, "Cards", false, "cart.feature", null, 20, 5,
                List.of(), false, List.of());
        PlanNode rule = new PlanNode("cart.feature:9", Kind.RULE, "", false, "cart.feature", null, 9, 3, List.of(),
                false, List.of());
        assertThat(untitled.displayName()).isEqualTo("Examples");
        assertThat(titled.displayName()).isEqualTo("Cards");
        assertThat(rule.displayName()).isEqualTo("cart.feature:9");
    }
}
