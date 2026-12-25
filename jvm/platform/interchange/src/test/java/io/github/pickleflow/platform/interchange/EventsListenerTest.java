package io.github.pickleflow.platform.interchange;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.events.RunEvents;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Finished;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EventsListenerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void streamsNdjsonEventsToStreamAndFile(@TempDir Path tempDir) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Sessions.Report streamSession = Sessions.events(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Path eventsFile = tempDir.resolve("events.ndjson");
        Sessions.Report fileSession = Sessions.events(eventsFile);

        Instant now = Instant.parse("2026-12-19T00:00:00Z");
        Leaf step = new Leaf(
                new Descriptor("features/a.feature:5", Descriptor.Kind.STEP, "Given ok", null,
                        URI.create("classpath:features/a.feature"), new Location(5, 5), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});
        Container scenario = new Container(
                new Descriptor("features/a.feature:4", Descriptor.Kind.SCENARIO, "Works", "scenario",
                        URI.create("classpath:features/a.feature"), new Location(4, 3),
                        List.of(new Tag("smoke", Map.of(), 3, 3))),
                1, OnChildFailure.STOP, List.of(), List.of(), List.of(), List.of(step));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));

        List<Event> events = List.of(
                new Started(run, now),
                new Started(scenario, now),
                new Finished(step, new Result(Status.PASSED, null, Duration.ofMillis(3)), now),
                new Completed(scenario, new Result(Status.FAILED, new AssertionError("nope"), Duration.ofMillis(7)), now),
                new Completed(run, new Result(Status.FAILED, new AssertionError("child failed"),
                        Duration.ofMillis(9)), now));

        for (Event event : events) {
            streamSession.on(event);
            fileSession.on(event);
        }
        streamSession.close();
        fileSession.close();

        List<String> streamLines = buffer.toString(StandardCharsets.UTF_8).strip().lines().toList();
        List<String> fileLines = Files.readAllLines(eventsFile, StandardCharsets.UTF_8);
        assertThat(streamLines).hasSize(6).isEqualTo(fileLines);
        assertThat(read(streamLines)).hasSize(6);
        assertThat(streamLines.get(0)).contains("\"event\":\"plan\"", "\"kind\":\"RUN\"",
                "\"path\":\"features/a.feature\"", "\"tags\":[\"@smoke\"]", "\"leaf\":true");
        assertThat(streamLines.get(1)).contains("\"event\":\"nodeStarted\"", "\"node\":\"run\"");
        assertThat(streamLines.get(2)).contains("\"event\":\"nodeStarted\"", "\"node\":\"features/a.feature:4\"");
        assertThat(streamLines.get(3)).contains("\"event\":\"nodeFinished\"", "\"node\":\"features/a.feature:5\"",
                "\"status\":\"PASSED\"");
        assertThat(streamLines.get(4)).contains("\"event\":\"nodeCompleted\"", "\"status\":\"FAILED\"",
                "\"message\":\"nope\"", "\"type\":\"java.lang.AssertionError\"");
    }

    @Test
    void handlesRetriesNullFailureMessagesNestedParentsAndClosedSession(@TempDir Path tempDir) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        Sessions.Report session = Sessions.events(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Instant now = Instant.parse("2026-12-19T00:00:00Z");

        Leaf scenario = new Leaf(
                new Descriptor("features\\nested\\a.feature:10@1", Descriptor.Kind.SCENARIO, "Row", "scenario",
                        null, new Location(10, 5), List.of()),
                List.of(), List.of(), List.of(), lifetime -> {});
        Container examples = new Container(
                new Descriptor("features/nested/a.feature:8", Descriptor.Kind.EXAMPLES, "Examples", null,
                        null, new Location(8, 3), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(scenario));
        Container outline = new Container(
                new Descriptor("features/nested/a.feature:5", Descriptor.Kind.OUTLINE, "Outline", null,
                        null, new Location(5, 3), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(examples));
        Container rule = new Container(
                new Descriptor("features/nested/a.feature:3", Descriptor.Kind.RULE, "Rule", "rule",
                        null, new Location(3, 3), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(outline));
        Container feature = new Container(
                new Descriptor("features/nested/a.feature:1", Descriptor.Kind.FEATURE, "Feat", "feature",
                        null, new Location(1, 1), List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(rule));
        Container run = new Container(
                new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of(feature));

        session.on(new Started(run, now));
        session.on(new Started(scenario, now));
        session.on(new Finished(scenario, new Result(Status.FAILED, new IllegalStateException(),
                Duration.ofMillis(2)), now));
        session.on(new Started(scenario, now));
        session.on(new Finished(scenario, new Result(Status.PASSED, null, Duration.ofMillis(4)), now));
        session.on(new Completed(scenario, new Result(Status.PASSED, null, Duration.ofMillis(6)), now));
        session.close();
        session.close();
        // Events after close are silently ignored.
        session.on(new Completed(run, new Result(Status.PASSED, null, Duration.ofMillis(10)), now));

        List<String> lines = buffer.toString(StandardCharsets.UTF_8).strip().lines().toList();
        assertThat(lines).hasSize(7);
        assertThat(read(lines)).hasSize(7);
        assertThat(lines.get(0)).contains("\"kind\":\"EXAMPLES\"", "\"path\":\"features/nested/a.feature\"");
        assertThat(lines.get(3))
                .contains("\"event\":\"nodeFinished\"")
                .doesNotContain("\"attempt")
                .contains("\"type\":\"java.lang.IllegalStateException\"")
                .doesNotContain("\"message\"");
        assertThat(lines.get(6))
                .contains("\"event\":\"nodeCompleted\"", "\"status\":\"PASSED\"")
                .doesNotContain("\"attempt")
                .doesNotContain("\"failure\"");

        Path nestedFile = tempDir.resolve("sub/dir/events.ndjson");
        try (Sessions.Report fileSession = Sessions.events(nestedFile)) {
            fileSession.on(new Started(run, now));
        }
        assertThat(Files.isRegularFile(nestedFile)).isTrue();
    }

    /** The events the lines are, which must all read back. */
    private static List<RunEvent> read(List<String> lines) {
        List<@Nullable Object> parsed = new ArrayList<>();
        for (String line : lines) {
            parsed.add(JSON.readValue(line, Object.class));
        }
        RunEvents.Reading reading = RunEvents.read(parsed);
        assertThat(reading.problems()).isEmpty();
        return reading.events();
    }
}
