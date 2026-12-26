package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.Value;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.interchange.results.RunResults;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A runner in any language writes its results where the CLI says, and the run tool answers with them: what did not
 * pass in full, the rest in brief, placed as the CLI places things.
 */
class RunResultsToolTest {

    @TempDir
    Path workspace;

    private static final Instant AT = Instant.parse("2026-12-18T10:00:01Z");

    @BeforeEach
    void notOnWindows() {
        Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRunnersResultsComeBackWithFailuresInFullAndPlacesInTheWorkspace() throws IOException {
        Path features = Files.createDirectories(workspace.resolve("src/test/resources/features"));
        Files.writeString(features.resolve("cart.feature"), "Feature: Cart\n", StandardCharsets.UTF_8);
        Files.writeString(features.resolve("pay.feature"), "Feature: Pay\n", StandardCharsets.UTF_8);
        RunResults.Failure declined = new RunResults.Failure("expected paid but was declined", "AssertionError", "");
        String results = String.join("\n",
                JsonLine.write(RunResults.started("a shell script", "2026-12-18T10:00:00Z")),
                JsonLine.write(RunResults.scenario(new RunResults.Scenario("1", "Paying", "Pay",
                        features.resolve("pay.feature").toUri().toString(), 3, List.of("@web"),
                        RunResults.Status.FAILED, 9, declined,
                        List.of(new RunResults.Attempt(RunResults.Status.FAILED, 9, declined, List.of(
                                new Published("1", Published.LOG, Map.of(),
                                        new Content("text/plain", new Content.Text("paying 12.50")), AT),
                                new Published("1", Published.ATTACHMENT, Map.of("name", new Value.Text("page")),
                                        new Content("image/png", new Content.Base64("AQID")), AT)))),
                        List.of(new RunResults.Step("When the shopper pays", 4, RunResults.Status.PASSED, 2, null),
                                new RunResults.Step("Then it is paid", 5, RunResults.Status.FAILED, 7, declined))))),
                JsonLine.write(RunResults.scenario(new RunResults.Scenario("2", "Adding", "Cart",
                        "classpath:features/cart.feature", 2, List.of(), RunResults.Status.PASSED, 5, null,
                        List.of(new RunResults.Attempt(RunResults.Status.FAILED, 2, declined),
                                new RunResults.Attempt(RunResults.Status.PASSED, 3, null)), List.of()))),
                JsonLine.write(RunResults.finished(RunResults.Status.FAILED, 20, new RunResults.Counts(1, 1, 0, 0))));
        Files.writeString(workspace.resolve("results.ndjson"), results + "\n", StandardCharsets.UTF_8);
        Files.writeString(workspace.resolve("pickleflow.json"), """
                {
                  "features": ["src/test/resources/features"],
                  "runners": { "default": "echo running; cp results.ndjson \\"$PICKLEFLOW_RESULTS\\"; exit 1" }
                }
                """, StandardCharsets.UTF_8);
        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));

        Map<String, Object> run = McpTools.call(index, McpTools.TOOL_RUN_SCENARIOS, Map.of());

        assertThat(run).containsEntry("passed", false).containsEntry("output", "running\n");
        Map<String, Object> answered = (Map<String, Object>) run.get("results");
        assertThat(answered).containsEntry("status", "FAILED").containsEntry("producer", "a shell script");
        Map<String, Object> paying = ((List<Map<String, Object>>) answered.get("notPassed")).getFirst();
        assertThat(paying).containsEntry("uri", "src/test/resources/features/pay.feature")
                .containsEntry("failedStep", "Then it is paid");
        assertThat((Map<String, Object>) paying.get("failure"))
                .containsEntry("message", "expected paid but was declined");
        List<Map<String, Object>> published = (List<Map<String, Object>>)
                ((List<Map<String, Object>>) paying.get("attempts")).getFirst().get("published");
        assertThat(published.get(0)).as("a log is text an agent reads")
                .containsEntry("content", Map.of("mediaType", "text/plain", "text", "paying 12.50"));
        assertThat(published.get(1)).as("bytes are told of by their media type and size").doesNotContainKey("content")
                .containsEntry("data", Map.of("name", "page", Published.OMITTED,
                        Map.of("mediaType", "image/png", "bytes", BigDecimal.valueOf(3))));
        Map<String, Object> adding = ((List<Map<String, Object>>) answered.get("passedScenarios")).getFirst();
        assertThat(adding).as("a class-path place is the workspace's file it names")
                .containsEntry("uri", "src/test/resources/features/cart.feature")
                .containsEntry("flaky", true);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRunCutShortIsIncompleteAndOneWritingNoResultsKeepsItsOutput() throws IOException {
        // a runner dying after its first line, and after one that is not JSON
        Files.writeString(workspace.resolve("crash.sh"), "printf '%s\\nnot json\\n' '"
                + JsonLine.write(RunResults.started("x", "2026-12-18T10:00:00Z")) + "' > \"$1\"; exit 3\n",
                StandardCharsets.UTF_8);
        Files.writeString(workspace.resolve("pickleflow.json"), """
                {
                  "runners": { "crash": "sh crash.sh {results}", "plain": "echo plain output" }
                }
                """, StandardCharsets.UTF_8);
        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));

        Map<String, Object> crash = McpTools.call(index, McpTools.TOOL_RUN_SCENARIOS, Map.of("runner", "crash"));
        Map<String, Object> results = (Map<String, Object>) crash.get("results");
        assertThat(results).containsEntry("status", "INCOMPLETE");
        assertThat((List<String>) results.get("unreadable")).singleElement().asString().startsWith("line 2:");

        Map<String, Object> plain = McpTools.call(index, McpTools.TOOL_RUN_SCENARIOS, Map.of("runner", "plain"));
        assertThat(plain).doesNotContainKey("results").containsEntry("passed", true)
                .containsEntry("output", "plain output\n");
    }
}
