package io.github.pickleflow.reporting.jvm;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.injection.api.Lifetime;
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
import io.github.pickleflow.reporting.events.EventsReporter;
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
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class EventsReporterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void streamsNdjsonEventsToStreamAndFile(@TempDir Path tempDir) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        InterchangeEvents streamSession = Sessions.events(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        Path eventsFile = tempDir.resolve("events.ndjson");
        InterchangeEvents fileSession = Sessions.events(eventsFile);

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
        assertThat(disabled.enabled(new ConfigurationSettings(empty))).isFalse();

        EventsReporter fromEnv = new EventsReporter(System.out,
                key -> EventsReporter.ENVIRONMENT.equals(key) ? "/tmp/events.ndjson" : null);
        assertThat(fromEnv.enabled(new ConfigurationSettings(empty))).isTrue();

        EventsReporter stdoutFromEnv = new EventsReporter(System.out,
                key -> EventsReporter.ENVIRONMENT.equals(key) ? "-" : null);
        assertThat(stdoutFromEnv.enabled(new ConfigurationSettings(empty))).isTrue();

        Configuration stdoutConfig = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                if (EventsReporter.FILE_KEY.equals(key) && clazz == String.class) {
                    return Optional.of(clazz.cast("-"));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        assertThat(disabled.enabled(new ConfigurationSettings(stdoutConfig))).isTrue();

        EventsReporter configOverridesEnv = new EventsReporter(System.out,
                key -> EventsReporter.ENVIRONMENT.equals(key) ? "/tmp/ignored.ndjson" : null);
        assertThat(configOverridesEnv.enabled(new ConfigurationSettings(stdoutConfig))).isTrue();
        assertThat(disabled.enabled(new ConfigurationSettings(
                configOf(EventsReporter.ENVIRONMENT, "/tmp/from-config-env.ndjson")))).isTrue();
    }

    @Test
    void handlesRetriesNullFailureMessagesNestedParentsAndClosedSession(@TempDir Path tempDir) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        InterchangeEvents session = Sessions.events(new PrintStream(buffer, true, StandardCharsets.UTF_8));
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

        session.on(new Started(run, 1, now));
        session.on(new Started(scenario, 1, now));
        session.on(new Finished(scenario, 1, new Result(Status.FAILED, new IllegalStateException(),
                Duration.ofMillis(2)), now));
        session.on(new Started(scenario, 2, now));
        session.on(new Finished(scenario, 2, new Result(Status.PASSED, null, Duration.ofMillis(4)), now));
        session.on(new Completed(scenario, 2, new Result(Status.PASSED, null, Duration.ofMillis(6)), now));
        session.close();
        session.close();
        // Events after close are silently ignored.
        session.on(new Completed(run, 1, new Result(Status.PASSED, null, Duration.ofMillis(10)), now));

        List<String> lines = buffer.toString(StandardCharsets.UTF_8).strip().lines().toList();
        assertThat(lines).hasSize(7);
        assertThat(read(lines)).hasSize(7);
        assertThat(lines.get(0)).contains("\"kind\":\"EXAMPLES\"", "\"path\":\"features/nested/a.feature\"");
        assertThat(lines.get(3))
                .contains("\"event\":\"nodeFinished\"", "\"attempt\":1")
                .contains("\"type\":\"java.lang.IllegalStateException\"")
                .doesNotContain("\"message\"");
        assertThat(lines.get(6))
                .contains("\"event\":\"nodeCompleted\"", "\"attempts\":2", "\"status\":\"PASSED\"")
                .doesNotContain("\"failure\"");

        Path nestedFile = tempDir.resolve("sub/dir/events.ndjson");
        try (InterchangeEvents fileSession = Sessions.events(nestedFile)) {
            fileSession.on(new Started(run, 1, now));
        }
        assertThat(Files.isRegularFile(nestedFile)).isTrue();
    }

    @Test
    void opensStdoutOrFileSessionBasedOnLifetimeConfiguration(@TempDir Path tempDir) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        EventsReporter reporter = new EventsReporter(new PrintStream(buffer, true, StandardCharsets.UTF_8), key -> null);
        Configuration stdoutConfig = configOf(EventsReporter.FILE_KEY, "-");
        Lifetime stdoutLifetime = lifetimeOf(stdoutConfig);
        try (InterchangeEvents session = Sessions.open(reporter, stdoutLifetime)) {
            Container run = new Container(
                    new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of());
            session.on(new Started(run, 1, Instant.parse("2026-12-19T00:00:00Z")));
        }
        assertThat(buffer.toString(StandardCharsets.UTF_8)).contains("\"event\":\"plan\"", "\"id\":\"run\"");

        Path file = tempDir.resolve("out.ndjson");
        Configuration fileConfig = configOf(EventsReporter.FILE_KEY, file.toString());
        try (InterchangeEvents session = Sessions.open(reporter, lifetimeOf(fileConfig))) {
            Container run = new Container(
                    new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null, Location.UNKNOWN, List.of()),
                    0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(), List.of());
            session.on(new Started(run, 1, Instant.parse("2026-12-19T00:00:00Z")));
        }
        assertThat(Files.readString(file, StandardCharsets.UTF_8)).contains("\"event\":\"plan\"");
    }

    @Test
    void treatsBlankConfigAsDisabledAndFallsBackToEnvironment() {
        Configuration blankConfig = configOf(EventsReporter.FILE_KEY, "   ");
        EventsReporter reporter = new EventsReporter(System.out,
                key -> EventsReporter.ENVIRONMENT.equals(key) ? "/tmp/env.ndjson" : null);
        assertThat(reporter.enabled(new ConfigurationSettings(blankConfig))).isTrue();

        EventsReporter blankEnv = new EventsReporter(System.out, key -> "  ");
        assertThat(blankEnv.enabled(new ConfigurationSettings(blankConfig))).isFalse();
    }

    private static Configuration configOf(String key, String value) {
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String candidate, Class<T> clazz) {
                if (key.equals(candidate) && clazz == String.class) {
                    return Optional.of(clazz.cast(value));
                }
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String candidate, Class<T> elementType) {
                return List.of();
            }
        };
    }

    private static Lifetime lifetimeOf(Configuration configuration) {
        return new Lifetime() {
            @Override
            public <T> T getInstance(Class<T> type) {
                if (type == Configuration.class) {
                    return type.cast(configuration);
                }
                throw new NoSuchElementException(type.getName());
            }

            @Override
            public <T> void addInstance(Class<T> type, T instance) {}

            @Override
            public void onClose(AutoCloseable resource) {}

            @Override
            public <T> Optional<T> findInstance(Class<T> type) {
                return type == Configuration.class ? Optional.of(type.cast(configuration)) : Optional.empty();
            }

            @Override
            public Lifetime open(String scope) {
                return this;
            }

            @Override
            public void close() {}
        };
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
