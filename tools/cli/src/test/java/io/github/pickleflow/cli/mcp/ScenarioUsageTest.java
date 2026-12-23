package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** A step's usage is where it runs: a Background step is resolved for each scenario it runs in. */
class ScenarioUsageTest {

    @TempDir
    Path workspace;

    @Test
    @SuppressWarnings("unchecked")
    void aBackgroundStepIsUsedByEachDefinitionWhereItSelectsTheScenario() throws IOException {
        Files.createDirectories(workspace.resolve(".pickleflow"));
        Files.writeString(workspace.resolve(".pickleflow/vocabulary.json"), """
                { "format": 1, "stepTypes": [
                  { "id": "open.web", "kind": "GIVEN", "pattern": "the shop is open", "where": "@web" },
                  { "id": "open.desktop", "kind": "GIVEN", "pattern": "the shop is open", "where": "not @web" },
                  { "id": "pay", "kind": "WHEN", "pattern": "the shopper pays" },
                  { "id": "never", "kind": "THEN", "pattern": "nothing happens" }
                ] }
                """, StandardCharsets.UTF_8);
        Files.createDirectories(workspace.resolve("features"));
        Files.writeString(workspace.resolve("features/shop.feature"), """
                # extended: true
                Feature: Shop
                  Background:
                    Given the shop is open

                  @web
                  Scenario: In the browser
                    When the shopper pays

                  Scenario: On the desktop
                    When the shopper pays
                """, StandardCharsets.UTF_8);
        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));

        Map<String, Object> usages = McpTools.call(index, McpTools.TOOL_FIND_STEP_USAGES, Map.of());

        assertThat((List<Map<String, Object>>) usages.get("usages"))
                .extracting(usage -> usage.get("line"), usage -> usage.get("stepId"), usage -> usage.get("in"),
                        usage -> ((List<Map<String, Object>>) usage.get("scenarios")).stream()
                                .map(scenario -> scenario.get("name")).toList())
                .containsExactly(
                        tuple(4, "open.web", "feature background", List.of("In the browser")),
                        tuple(8, "pay", "scenario", List.of("In the browser")),
                        tuple(4, "open.desktop", "feature background", List.of("On the desktop")),
                        tuple(11, "pay", "scenario", List.of("On the desktop")));
        assertThat(usages).containsEntry("count", 4).containsEntry("scenarioCount", 4);
        // both filtered definitions are used, each where it selects the scenario
        assertThat((List<Map<String, Object>>) McpTools.call(index, McpTools.TOOL_FIND_UNUSED_STEPS, Map.of())
                .get("unusedSteps")).extracting(step -> step.get("id")).containsExactly("never");
    }
}
