package io.github.pickleflow.cli.workspace;

import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.interchange.results.RunResults;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads the results a runner wrote, in the interchange format, naming places as the CLI does. */
final class RunResultFiles {

    private RunResultFiles() {}

    /**
     * The results the runner wrote to {@code file}, each scenario's and failure's place rebased as the CLI names
     * places; a place on the class path is the feature file of the workspace it names, when one alone does.
     *
     * @return them, or {@code null} when the runner wrote none
     */
    static RunResults.@Nullable Reading read(Path file, Path root, WorkspaceFiles files) {
        List<String> lines;
        try {
            if (!Files.isRegularFile(file)) {
                return null;
            }
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed reading the run's results", e);
        }
        List<@Nullable Object> parsed = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            Object data;
            try {
                data = JsonCodec.parse(line);
            } catch (RuntimeException e) {
                data = null;
            }
            parsed.add(data);
        }
        if (parsed.isEmpty()) {
            return null;
        }
        RunResults.Reading reading = RunResults.read(parsed);
        URI base = file.toAbsolutePath().normalize().toUri();
        List<RunResults.Scenario> scenarios = new ArrayList<>();
        for (RunResults.Scenario scenario : reading.scenarios()) {
            scenarios.add(new RunResults.Scenario(scenario.id(), scenario.name(), scenario.feature(),
                    resultUri(scenario.uri(), base, root, files), scenario.line(), scenario.tags(), scenario.status(),
                    scenario.durationMs(), scenario.failure(), scenario.attempts(), scenario.steps()));
        }
        List<Map<?, ?>> failures = new ArrayList<>();
        for (Map<?, ?> failure : reading.failures()) {
            Map<Object, @Nullable Object> copy = new LinkedHashMap<>(failure);
            if (failure.get("uri") instanceof String uri) {
                copy.put("uri", resultUri(uri, base, root, files));
            }
            failures.add(copy);
        }
        return new RunResults.Reading(reading.producer(), scenarios, failures, reading.finished(), reading.problems());
    }

    private static String resultUri(String uri, URI base, Path root, WorkspaceFiles files) {
        if (uri.isEmpty()) {
            return uri;
        }
        try {
            if (uri.startsWith("classpath:")) {
                String resource = uri.substring("classpath:".length()).replaceFirst("^/+", "");
                List<String> matches = files.discoverFeatureFiles((List<String>) null).stream().map(files::relativize)
                        .filter(path -> path.equals(resource) || path.endsWith("/" + resource)).toList();
                return matches.size() == 1 ? InterchangeDiagnostics.uri(matches.getFirst()) : uri;
            }
            return ProducerFiles.rebased(uri, base, root);
        } catch (IllegalArgumentException e) {
            return uri;
        }
    }
}
