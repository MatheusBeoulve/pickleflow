package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.model.query.Queries;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * Changed lines map to the scenarios they can change, from a workspace whose glue is in a language the CLI does not
 * know: only the places its producer gives are read.
 */
class AffectedScenariosTest {

    @TempDir
    Path workspace;

    private WorkspaceIndex index;

    @BeforeEach
    void setUp() throws IOException {
        write(".pickleflow/vocabulary.json", """
                { "format": 1,
                  "tagTypes": [ { "id": "tags.Retry", "name": "Retry", "targets": ["FEATURE", "RULE", "SCENARIO"],
                                  "source": { "uri": "../glue/tags.py", "line": 3 } } ],
                  "stepTypes": [
                    { "id": "steps.open_web", "kind": "GIVEN", "pattern": "the shop is open", "where": "@web",
                      "source": { "uri": "../glue/steps.py", "line": 3 } },
                    { "id": "steps.open_desktop", "kind": "GIVEN", "pattern": "the shop is open", "where": "not @web",
                      "source": { "uri": "../glue/steps.py", "line": 8 } },
                    { "id": "steps.pay", "kind": "WHEN", "pattern": "the shopper pays",
                      "source": { "uri": "../glue/steps.py", "line": 12 } },
                    { "id": "steps.refund", "kind": "WHEN", "pattern": "the shopper is refunded",
                      "source": { "uri": "../glue/steps.py", "line": 12 } }
                  ] }
                """);
        write(".pickleflow/bindings.json", """
                { "format": 1, "producer": "a Python collector", "bindings": [
                  { "kind": "around", "id": "hooks.browser", "scope": "scenario", "phase": "around", "where": "@web",
                    "source": { "uri": "../glue/hooks.py", "line": 2 } },
                  { "kind": "observer", "id": "hooks.log", "observes": "Finished",
                    "source": { "uri": "../glue/hooks.py", "line": 9 } } ] }
                """);
        write("features/shop.feature", """
                # extended: true
                Feature: Shop
                  Background:
                    Given the shop is open

                  @web
                  Scenario: In the browser
                    When the shopper pays

                  # how it was before
                  Scenario: On the desktop
                    When the shopper pays
                """);
        write("features/refunds.feature", """
                # extended: true
                Feature: Refunds

                  Scenario: Refunded at once
                    When the shopper is refunded

                  Rule: Late
                    @Retry
                    Scenario: Refunded late
                      When the shopper is refunded

                    Scenario: Paid late
                      When the shopper pays
                """);
        write("pickleflow.json", "{ \"features\": [\"features\"] }");
        index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));
    }

    private void write(String path, String text) throws IOException {
        Path file = workspace.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private Map<String, Object> affected(Object... changes) throws IOException {
        return McpTools.call(index, McpTools.TOOL_AFFECTED_SCENARIOS, Map.of("changes", List.of(changes)));
    }

    @SuppressWarnings("unchecked")
    private static List<String> names(Map<String, Object> result) {
        return ((List<Map<String, Object>>) result.get("scenarios")).stream()
                .map(scenario -> (String) scenario.get("name")).toList();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aChangedStepDefinitionAffectsTheScenariosItRunsAStepOfWhereItRuns() throws IOException {
        // line 9 of steps.py is in the body of the definition declared at 8, which only the desktop resolves to
        Map<String, Object> result = affected(Map.of("path", "glue/steps.py", "lines", List.of(9)));

        assertThat(names(result)).containsExactly("On the desktop");
        assertThat((List<Map<String, Object>>) result.get("attributedTo")).singleElement().satisfies(owner ->
                assertThat(owner).containsEntry("kind", "step").containsEntry("id", "steps.open_desktop")
                        .containsEntry("file", "glue/steps.py").containsEntry("line", 8)
                        .containsEntry("scenarioCount", 1));
        assertThat(result.get("query")).isEqualTo("file:\"shop.feature\" and (scenario:\"On the desktop\")");
        Queries.parse((String) result.get("query"));
    }

    @Test
    void declarationsOfOneLineOwnItTogetherAndAFilesHeaderOwnsAll() throws IOException {
        assertThat(names(affected(Map.of("path", "glue/steps.py", "lines", List.of(Map.of("start", 12, "end", 14))))))
                .containsExactly("Refunded at once", "Refunded late", "Paid late", "In the browser", "On the desktop");
        assertThat(names(affected(Map.of("path", "glue/steps.py", "lines", List.of(1)))))
                .as("an import may change every definition of the file").hasSize(5);
    }

    @Test
    void parameterTypesAndConvertersAffectTheScenariosRunningTheStepsTheyServe() throws IOException {
        Path vocabulary = workspace.resolve(".pickleflow/vocabulary.json");
        write(".pickleflow/vocabulary.json", Files.readString(vocabulary)
                .replace("\"pattern\": \"the shopper pays\"", "\"pattern\": \"the shopper {payment}\"")
                .replace("\"stepTypes\": [", """
                        "parameterTypes": [ { "placeholder": "{payment}", "regexps": ["pays"],
                                              "source": { "uri": "../glue/types.py", "line": 2 } } ],
                        "converters": [ { "kind": "DATA_TABLE", "type": "Refund", "steps": ["steps.refund"],
                                          "source": { "uri": "../glue/types.py", "line": 6 } } ],
                        "stepTypes": ["""));
        index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));

        assertThat(names(affected(Map.of("path", "glue/types.py", "lines", List.of(3)))))
                .containsExactly("Paid late", "In the browser", "On the desktop");
        assertThat(names(affected(Map.of("path", "glue/types.py", "lines", List.of(7)))))
                .containsExactly("Refunded at once", "Refunded late");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tagsAndBindingsAffectWhatTheyApplyTo() throws IOException {
        assertThat(names(affected(Map.of("path", "glue/tags.py")))).containsExactly("Refunded late");
        assertThat(names(affected(Map.of("path", "glue/hooks.py", "lines", List.of(3)))))
                .containsExactly("In the browser");
        // an observer sees every scenario: all are affected, and an empty query runs them all
        Map<String, Object> observed = affected(Map.of("path", "glue/hooks.py", "lines", List.of(10)));
        assertThat(observed).containsEntry("count", 5).containsEntry("of", 5).containsEntry("query", "");
        assertThat((List<Map<String, Object>>) observed.get("scenarios")).first().satisfies(scenario ->
                assertThat((List<Map<String, Object>>) scenario.get("because")).singleElement().satisfies(reason ->
                        assertThat(reason).containsEntry("kind", "observer").containsEntry("id", "hooks.log")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void featureLinesAffectTheirScenarioOrEverythingUnderTheHeaderTheyAreIn() throws IOException {
        assertThat(names(affected(Map.of("path", "features/shop.feature", "lines", List.of(8)))))
                .containsExactly("In the browser");
        assertThat(names(affected(Map.of("path", "features/shop.feature", "lines", List.of(6)))))
                .as("its tag").containsExactly("In the browser");
        assertThat(names(affected(Map.of("path", "features/shop.feature", "lines", List.of(4)))))
                .as("the Background").containsExactly("In the browser", "On the desktop");
        assertThat(names(affected(Map.of("path", "features/shop.feature", "lines", List.of(5, 10)))))
                .as("a blank line and a comment change nothing").isEmpty();
        assertThat(names(affected(Map.of("path", "features/refunds.feature", "lines", List.of(7)))))
                .as("the rule's header").containsExactly("Refunded late", "Paid late");

        Map<String, Object> both = affected(Map.of("path", "features/refunds.feature", "lines", List.of(10)),
                Map.of("path", "features/shop.feature"));
        assertThat(names(both)).containsExactly("Refunded late", "In the browser", "On the desktop");
        assertThat((String) both.get("query")).isEqualTo(
                "(file:\"refunds.feature\" and (scenario:\"Refunded late\")) or (file:\"shop.feature\")");
        Queries.parse((String) both.get("query"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void aChangeNoDeclarationOwnsIsToldOfAsUnmapped() throws IOException {
        Map<String, Object> result = affected(Map.of("path", "glue/helpers.py", "lines", List.of(Map.of("start", 2,
                "end", 4))));
        assertThat(result).containsEntry("count", 0).doesNotContainKey("query");
        assertThat((List<Map<String, Object>>) result.get("unmapped")).containsExactly(Map.of("path",
                "glue/helpers.py", "lines", List.of(Map.of("start", 2, "end", 4))));

        assertThatIllegalArgumentException().isThrownBy(() -> affected(Map.of("path", "glue/steps.py", "lines",
                List.of(Map.of("start", 4, "end", 2)))));
    }

    @Test
    void rejectsLinesThatAreNoLineNumbers() {
        for (Object line : List.of(0, -3, 2.5, 3_000_000_000L)) {
            assertThatIllegalArgumentException().as("line %s", line).isThrownBy(() -> affected(Map.of(
                    "path", "features/shop.feature", "lines", List.of(line))));
            assertThatIllegalArgumentException().as("start %s", line).isThrownBy(() -> affected(Map.of(
                    "path", "features/shop.feature", "lines", List.of(Map.of("start", line)))));
        }
        assertThatIllegalArgumentException().isThrownBy(() -> affected(Map.of(
                "path", "features/shop.feature", "lines", List.of(Map.of("start", 1, "end", 0)))));
    }

    @Test
    @Timeout(10)
    void readsARangeToTheLastLineInOnlyTheLinesTheFileHas() throws IOException {
        assertThat(names(affected(Map.of("path", "features/shop.feature", "lines",
                List.of(Map.of("start", 11, "end", Integer.MAX_VALUE))))))
                .containsExactly("On the desktop");
    }
}
