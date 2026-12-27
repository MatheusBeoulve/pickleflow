package io.github.pickleflow.reporting.wasm;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.pickleflow.interchange.events.RunEvents;
import io.github.pickleflow.interchange.results.RunResults;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The reports the bundle writes, as the JVM writes them: each held to the expected report beside the run's events,
 * which the bundle's Node test holds it to as well, so that every host writes the same.
 */
class PlainReportTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(nullValues = "-", value = {
        "console,   scenarios, -,                                 console.txt",
        "junit-xml, scenarios, -,                                 junit.xml",
        "results,   scenarios, file:///work/build/results.ndjson, results.ndjson",
        "events,    scenarios, file:///work/build/events.ndjson,  events.ndjson",
        "teamcity,  scenarios, -,                                 teamcity.txt",
        "teamcity,  steps,     -,                                 teamcity-steps.txt",
        "teamcity,  arounds,   -,                                 teamcity-tree.txt",
        "cucumber-json, scenarios, -,                             cucumber.json"})
    void writesTheExpectedReportOfTheRun(String kind, String detail, @Nullable String file, String expected)
            throws IOException {
        PlainReport report = PlainReport.open(kind, detail, file);
        StringBuilder written = new StringBuilder();
        for (Object event : events()) {
            written.append(report.on(event));
        }
        written.append(report.close());

        Path actual = Path.of("build/reports/expected-reports", expected);
        Files.createDirectories(actual.getParent());
        Files.writeString(actual, written, StandardCharsets.UTF_8);
        assertThat(written.toString()).as("as %s is", actual.toAbsolutePath()).isEqualTo(resource(expected));
    }

    @Test
    void theRunAndItsInterchangeReportsAreValidInTheirFormats() throws IOException {
        assertValid(RunEvents.SCHEMA, resource("run.ndjson"));
        assertValid(RunEvents.SCHEMA, resource("events.ndjson"));
        assertValid(RunResults.SCHEMA, resource("results.ndjson"));
    }

    @Test
    void answersEachEventWithWhatItWroteOfIt() throws IOException {
        List<Object> events = events();
        PlainReport streaming = PlainReport.open("events", "scenarios", null);
        assertThat(streaming.on(events.getFirst())).startsWith("{\"event\":\"plan\"").endsWith("}\n");
        assertThat(streaming.on(events.get(1))).isEqualTo(
                "{\"event\":\"nodeStarted\",\"node\":\"run\",\"at\":\"2026-12-24T10:00:00Z\"}\n");

        PlainReport summary = PlainReport.open("console", "scenarios", "");
        for (Object event : events) {
            assertThat(summary.on(event)).as("written when closed").isEmpty();
        }
        assertThat(summary.close()).startsWith("\nPickleFlow Run: PickleFlow [FAILED]");
        assertThat(summary.close()).as("closed once").isEmpty();
        assertThatThrownBy(() -> summary.on(events.getFirst())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("the report was closed");
    }

    @Test
    void refusesWhatIsNoReportOrNoEvent() {
        assertThatThrownBy(() -> PlainReport.open("html", "scenarios", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("no report 'html': there are [console, junit-xml, results, events, teamcity, cucumber-json]");
        assertThatThrownBy(() -> PlainReport.open("teamcity", "tree", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("no detail 'tree': there are [scenarios, steps, arounds]");
        assertThatThrownBy(() -> PlainReport.open("results", "scenarios", "not a uri"))
                .isInstanceOf(IllegalArgumentException.class);
        PlainReport report = PlainReport.open("console", "scenarios", null);
        assertThatThrownBy(() -> report.on(Map.of("event", "nodeStarted", "at", "2026-12-24T10:00:00Z")))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("not an event: node is a non-blank text");
        assertThatThrownBy(() -> report.on("text")).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("not an event: an event is a JSON object");
        assertThat(report.on(Map.of("event", "later", "at", "2026-12-24T10:00:00Z"))).as("of a later version")
                .isEmpty();
    }

    private static void assertValid(String schemaResource, String lines) throws IOException {
        Schema schema;
        try (InputStream in = Objects.requireNonNull(RunEvents.class.getResourceAsStream(schemaResource))) {
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
        }
        for (String line : lines.lines().toList()) {
            assertThat(schema.validate(JSON.readTree(line))).as(line).isEmpty();
        }
    }

    /** The run's events, as {@code JSON.parse} gives them. */
    private static List<Object> events() throws IOException {
        List<Object> events = new ArrayList<>();
        for (String line : resource("run.ndjson").lines().toList()) {
            events.add(JSON.readValue(line, Object.class));
        }
        return events;
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = PlainReportTest.class.getResourceAsStream(name)) {
            return new String(Objects.requireNonNull(in, name + " is beside the run's events").readAllBytes(),
                    StandardCharsets.UTF_8);
        }
    }
}
