package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.Value;
import io.github.pickleflow.interchange.results.RunResults;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.pickleflow.cli.mcp.ToolArguments.optionalString;

/** The tool that runs scenarios with a configured runner, and what it returns of their results. */
final class RunTool {

    private RunTool() {}

    static Map<String, Object> runScenarios(WorkspaceIndex index, Map<String, @Nullable Object> arguments) {
        String runner = optionalString(arguments, "runner");
        String query = optionalString(arguments, "query");
        String path = optionalString(arguments, "path");
        WorkspaceIndex.RunnerResult result = index.runScenarios(runner, query, path);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runner", result.runner());
        payload.put("command", result.command());
        payload.put("exitCode", result.exitCode());
        RunResults.Reading results = result.results();
        if (results == null) {
            payload.put("passed", result.exitCode() == 0);
            payload.put("output", result.output());
            return payload;
        }
        Map<?, ?> finished = results.finished();
        payload.put("passed", result.exitCode() == 0 && finished != null && "PASSED".equals(finished.get("status")));
        payload.put("results", runResults(results));
        // the results say what happened; the output's end says what a crash or the build said last
        String output = result.output();
        if (output.length() > RESULT_OUTPUT_TAIL) {
            payload.put("output", output.substring(output.length() - RESULT_OUTPUT_TAIL));
            payload.put("outputTruncated", true);
        } else {
            payload.put("output", output);
        }
        return payload;
    }

    /** How much of a runner's output is kept when it wrote results. */
    private static final int RESULT_OUTPUT_TAIL = 4000;

    /** A run's results: those that did not pass in full, the others in brief, then what failed outside them. */
    private static Map<String, Object> runResults(RunResults.Reading results) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("producer", results.producer());
        Map<?, ?> finished = results.finished();
        if (finished != null) {
            payload.put("status", finished.get("status"));
            payload.put("durationMs", finished.get("durationMs"));
            payload.put("counts", finished.get("counts"));
        } else {
            // cut short: what it did before it stopped
            payload.put("status", "INCOMPLETE");
        }
        List<Map<String, Object>> problems = new ArrayList<>();
        List<Map<String, Object>> passed = new ArrayList<>();
        for (RunResults.Scenario read : results.scenarios()) {
            RunResults.Scenario scenario = withoutBytes(read);
            if (scenario.status() != RunResults.Status.PASSED) {
                Map<String, Object> item = RunResults.scenario(scenario);
                item.remove("event");
                scenario.steps().stream().filter(step -> step.status() != RunResults.Status.PASSED).findFirst()
                        .ifPresent(step -> item.put("failedStep", step.name()));
                problems.add(item);
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", scenario.name());
            if (!scenario.uri().isEmpty()) {
                item.put("uri", scenario.uri());
            }
            if (scenario.line() > 0) {
                item.put("line", scenario.line());
            }
            item.put("durationMs", scenario.durationMs());
            if (scenario.attempts().size() > 1) {
                item.put("flaky", true);
                item.put("attempts", RunResults.scenario(scenario).get("attempts"));
            }
            passed.add(item);
        }
        payload.put("notPassed", problems);
        payload.put("passedScenarios", passed);
        if (!results.failures().isEmpty()) {
            payload.put("failures", results.failures());
        }
        if (!results.problems().isEmpty()) {
            payload.put("unreadable", results.problems());
        }
        return payload;
    }

    /**
     * {@code scenario} with the bytes its attempts published left out, as content over a size is: an agent reads text,
     * and is told of bytes by their media type and size.
     */
    private static RunResults.Scenario withoutBytes(RunResults.Scenario scenario) {
        List<RunResults.Attempt> attempts = scenario.attempts().stream().map(attempt -> new RunResults.Attempt(
                attempt.status(), attempt.durationMs(), attempt.failure(),
                attempt.published().stream().map(RunTool::withoutBytes).toList())).toList();
        return new RunResults.Scenario(scenario.id(), scenario.name(), scenario.feature(), scenario.uri(),
                scenario.line(), scenario.tags(), scenario.status(), scenario.durationMs(), scenario.failure(),
                attempts, scenario.steps());
    }

    private static Published withoutBytes(Published published) {
        Content content = published.content();
        if (content == null || !(content.body() instanceof Content.Base64(String base64))) {
            return published;
        }
        int padding = base64.endsWith("==") ? 2 : base64.endsWith("=") ? 1 : 0;
        long bytes = (long) base64.length() / 4 * 3 - padding;
        Map<String, Value> data = new LinkedHashMap<>(published.data());
        data.put(Published.OMITTED, new Value.Fields(Map.of("mediaType", new Value.Text(content.mediaType()),
                "bytes", new Value.Decimal(BigDecimal.valueOf(bytes)))));
        return new Published(published.node(), published.type(), data, null, published.at());
    }
}
