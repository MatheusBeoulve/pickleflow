package io.github.pickleflow.it.conformance;

import io.github.pickleflow.conformance.Conformance;
import io.github.pickleflow.conformance.ConformanceCase;
import io.github.pickleflow.conformance.ExpectedNode;
import io.github.pickleflow.interchange.events.RunEvents;
import io.github.pickleflow.interchange.events.Status;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.runner.PickleFlowRuntime;
import io.github.pickleflow.runner.ReportingKeys;
import jakarta.json.Json;
import jakarta.json.JsonReader;
import org.junit.jupiter.api.DynamicTest;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The kit's run cases as a test runner runs them: configured only as a user configures that runner, its events read
 * back from the events report it was asked to write, and compared with what the case expects.
 *
 * <p>A runner selecting nothing starts no run, so it writes no report: a build hands it requests that select none of
 * its tests, and a run there would run the run's arounds and replace the reports of a run that did not happen. A
 * case expecting a passing run of nothing is so met by no run, when the runner reported no failure.</p>
 */
final class RunnerCases {

    private RunnerCases() {
    }

    /**
     * One dynamic test for each run case, running it with {@code runner} given the case, its settings (parallelism,
     * query, events report) and its feature files as class path resources.
     */
    static Stream<DynamicTest> each(Path dir, Runner runner) {
        List<?> names = (List<?>) Objects.requireNonNull(CaseFiles.json(Conformance.INDEX));
        assertThat(names).isNotEmpty();
        return names.stream()
                .map(name -> ConformanceCase.read((String) name, CaseFiles.json(Conformance.CASES + name + "/case.json")))
                .filter(conformanceCase -> conformanceCase.run() != null)
                .map(conformanceCase -> DynamicTest.dynamicTest(conformanceCase.name() + ": "
                        + conformanceCase.description(), () -> check(dir, conformanceCase, runner)));
    }

    /** Runs a case its own way. */
    interface Runner {

        /**
         * @param settings the case's configuration, the events report's file included
         * @param files    the case's feature files, as class path resources
         * @return whether the runner reported no failure
         */
        boolean run(Map<String, String> settings, List<String> files);
    }

    private static void check(Path dir, ConformanceCase conformanceCase, Runner runner) throws IOException {
        Path events = dir.resolve(conformanceCase.name() + ".events.jsonl");
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put(PickleFlowRuntime.PARALLELISM_KEY, Integer.toString(conformanceCase.parallelism()));
        if (conformanceCase.query() != null) {
            settings.put(PickleFlowRuntime.QUERY_KEY, conformanceCase.query());
        }
        settings.put(ReportingKeys.EVENTS_FILE_KEY, events.toString());
        List<String> files = conformanceCase.features().stream()
                .map(feature -> conformanceCase.name() + "/" + feature)
                .toList();

        ConformanceSteps.newRun();
        boolean passed = runner.run(settings, files);

        ExpectedNode expected = Objects.requireNonNull(conformanceCase.run());
        if (!Files.exists(events) && expected.children().isEmpty() && expected.status() == Status.PASSED) {
            assertThat(passed).as("the runner reported a failure for a run of nothing").isTrue();
            return;
        }
        assertThat(events).as("the events report").exists();
        RunEvents.Reading reading = RunEvents.read(lines(events));
        assertThat(reading.problems()).as("the events report's unreadable lines").isEmpty();
        ExpectedNode observed = Conformance.observed(reading.events());
        assertThat(Conformance.differences(expected, observed))
                .as("the run was %s", JsonLine.write(Conformance.write(observed)))
                .isEmpty();
    }

    /** Each line of {@code file} as plain data. */
    private static List<Object> lines(Path file) throws IOException {
        List<Object> lines = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            try (JsonReader reader = Json.createReader(new StringReader(line))) {
                lines.add(CaseFiles.plain(reader.readValue()));
            }
        }
        return lines;
    }
}
