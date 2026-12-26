package io.github.pickleflow.interchange.results;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.Value;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/** What {@link RunResults} writes is the published shape, one line an event, and reads back whole. */
class RunResultsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final RunResults.Failure BOOM = new RunResults.Failure("expected 2 but was 3\nat the total",
            "AssertionError", "AssertionError: expected 2 but was 3\n\tat Cart.total(Cart.java:12)");

    private static final Instant AT = Instant.parse("2026-12-18T10:00:01Z");

    private static final RunResults.Scenario FLAKY = new RunResults.Scenario("features/cart.feature:7",
            "Paying \"twice\"", "Cart", "features/cart.feature", 7, List.of("@Retry(max = 2)"),
            RunResults.Status.PASSED, 31, null,
            List.of(new RunResults.Attempt(RunResults.Status.FAILED, 20, BOOM, List.of(
                            new Published("features/cart.feature:8", Published.LOG, Map.of(),
                                    new Content("text/plain", new Content.Text("paying 12.50")), AT),
                            new Published("features/cart.feature:7", "com.acme.retrying",
                                    Map.of("after", new Value.Decimal(new BigDecimal("1.5")),
                                            "codes", new Value.Items(List.of(new Value.Text("declined")))),
                                    null, AT))),
                    new RunResults.Attempt(RunResults.Status.PASSED, 11, null, List.of(
                            new Published("features/cart.feature:7", Published.ATTACHMENT,
                                    Map.of("name", new Value.Text("receipt")),
                                    new Content("application/pdf", new Content.Base64("AQID")), AT)))),
            List.of(new RunResults.Step("When the shopper pays", 8, RunResults.Status.PASSED, 9, null)));

    @Test
    void aRunIsWrittenOneLineAnEventInThePublishedShapeAndReadsBack() throws IOException {
        RunResults.Scenario failing = new RunResults.Scenario("x", "Unpaid", "Cart", "", 0, List.of(),
                RunResults.Status.FAILED, 5, BOOM, List.of(new RunResults.Attempt(RunResults.Status.FAILED, 5, BOOM)),
                List.of(new RunResults.Step("Then it is paid", 12, RunResults.Status.FAILED, 5, BOOM)));
        List<String> lines = List.of(
                JsonLine.write(RunResults.started("pickleflow-jvm", "2026-12-18T10:00:00Z")),
                JsonLine.write(RunResults.scenario(FLAKY)),
                JsonLine.write(RunResults.scenario(failing)),
                JsonLine.write(RunResults.failed("feature", "broken.feature", "features/broken.feature",
                        new RunResults.Failure("cannot run", "", ""))),
                JsonLine.write(RunResults.finished(RunResults.Status.FAILED, 40, new RunResults.Counts(1, 1, 0, 0))));

        Schema schema;
        try (InputStream in = Objects.requireNonNull(RunResults.class.getResourceAsStream(RunResults.SCHEMA))) {
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
        }
        List<Object> parsed = new ArrayList<>();
        for (String line : lines) {
            assertThat(line).doesNotContain("\n");
            assertThat(schema.validate(JSON.readTree(line))).as(line).isEmpty();
            parsed.add(JSON.readValue(line, Object.class));
        }
        RunResults.Reading reading = RunResults.read(parsed);
        assertThat(reading.problems()).isEmpty();
        assertThat(reading.producer()).isEqualTo("pickleflow-jvm");
        assertThat(reading.scenarios()).containsExactly(FLAKY, failing);
        assertThat(reading.failures()).hasSize(1);
        assertThat(Objects.requireNonNull(reading.finished()).get("status")).isEqualTo("FAILED");
    }

    @Test
    void aRunCutShortReadsAsFarAsItGotAndBadLinesAreToldOf() {
        List<Object> lines = new ArrayList<>();
        lines.add(RunResults.started("py", "2026-12-18T10:00:00Z"));
        lines.add(null);
        lines.add(Map.of("event", "scenario", "id", "a"));
        lines.add(Map.of("event", "coverage", "lines", 3));
        lines.add(RunResults.scenario(FLAKY));

        RunResults.Reading reading = RunResults.read(lines);
        assertThat(reading.scenarios()).containsExactly(FLAKY);
        assertThat(reading.finished()).isNull();
        assertThat(reading.problems()).hasSize(2).first().asString().startsWith("line 2:");
    }

    @Test
    void aPublishedEntryThatCannotBeReadIsToldOfAsItsLine() {
        Map<String, Object> line = RunResults.scenario(FLAKY);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> attempts = (List<Map<String, Object>>) line.get("attempts");
        attempts.getFirst().put("published", List.of(Map.of("node", "x", "type", "com.acme.note")));

        RunResults.Reading reading = RunResults.read(List.of(line));

        assertThat(reading.scenarios()).isEmpty();
        assertThat(reading.problems()).singleElement().asString().startsWith("line 1: a published entry: ");
    }

    @Test
    void textIsEscapedSoAnEventStaysOnItsLine() {
        assertThat(JsonLine.write(Map.of("text", "a\"b\\c\nd e\u0001")))
                .isEqualTo("{\"text\":\"a\\\"b\\\\c\\nd\\u2028e\\u0001\"}");
    }

    @Test
    void reportsMissingEventAndPreservesSurrogatePairsWhenTruncatingTrace() {
        RunResults.Reading reading = RunResults.read(List.of(Map.of("id", "no-event")));
        assertThat(reading.problems()).singleElement().asString().startsWith("line 1:");

        String prefix = "x".repeat(RunResults.MAX_TRACE - 1);
        String withEmojiAtBoundary = prefix + "\uD83D\uDE00";
        RunResults.Failure failure = new RunResults.Failure("boom", "Error", withEmojiAtBoundary);
        String trace = failure.trace();
        assertThat(Character.isHighSurrogate(trace.charAt(trace.length() - 1))).isFalse();
    }
}
