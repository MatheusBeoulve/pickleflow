package io.pickleflow.reporting.events;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Finished;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Started;
import io.pickleflow.platform.api.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class EventsReporterTest {

    @Test
    void streamsNdjsonEventsToStreamAndFile(@TempDir Path tempDir) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        EventsSession streamSession = new EventsSession(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Path eventsFile = tempDir.resolve("events.ndjson");
        EventsSession fileSession = new EventsSession(eventsFile);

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
                new Started(run, 1, now),
                new Started(scenario, 1, now),
                new Finished(step, 1, new Result(Status.PASSED, null, Duration.ofMillis(3)), now),
                new Completed(scenario, 1, new Result(Status.FAILED, new AssertionError("nope"), Duration.ofMillis(7)), now),
                new Completed(run, 1, new Result(Status.FAILED, new AssertionError("child failed"),
                        Duration.ofMillis(9)), now));

        for (Event event : events) {
            streamSession.on(event);
            fileSession.on(event);
        }
        streamSession.close();
        fileSession.close();

        List<String> streamLines = buffer.toString(StandardCharsets.UTF_8).strip().lines().toList();
        List<String> fileLines = Files.readAllLines(eventsFile, StandardCharsets.UTF_8);
        assertThat(streamLines).hasSize(5).isEqualTo(fileLines);
        assertThat(streamLines.get(0)).contains("\"type\":\"started\"", "\"kind\":\"RUN\"");
        assertThat(streamLines.get(1)).contains("\"type\":\"started\"", "\"parentId\":\"run\"",
                "\"resourcePath\":\"features/a.feature\"", "\"tags\":[\"@smoke\"]");
        assertThat(streamLines.get(2)).contains("\"type\":\"finished\"", "\"kind\":\"STEP\"",
                "\"parentId\":\"features/a.feature:4\"", "\"status\":\"PASSED\"");
        assertThat(streamLines.get(3)).contains("\"type\":\"completed\"", "\"kind\":\"SCENARIO\"",
                "\"status\":\"FAILED\"", "\"message\":\"nope\"");
    }

    @Test
    void enabledOnlyWhenFileOrEnvIsConfigured() {
        Configuration empty = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        EventsReporter disabled = new EventsReporter(System.out, key -> null);
        assertThat(disabled.id()).isEqualTo("events");
        assertThat(disabled.enabled(empty)).isFalse();

        EventsReporter fromEnv = new EventsReporter(System.out,
                key -> EventsReporter.ENVIRONMENT.equals(key) ? "/tmp/events.ndjson" : null);
        assertThat(fromEnv.enabled(empty)).isTrue();
    }
}
