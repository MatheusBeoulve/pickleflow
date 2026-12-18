package io.pickleflow.cli.mcp;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import io.pickleflow.cli.workspace.JsonCodec;
import io.pickleflow.cli.workspace.ProducerConfig;
import io.pickleflow.cli.workspace.WorkspaceConfig;
import io.pickleflow.cli.workspace.WorkspaceIndex;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in MCP resources and prompts exposed by {@link PickleFlowMcpServer}.
 */
final class McpContent {

    static final String VOCABULARY_URI = "pickleflow://vocabulary";
    static final String CONFIG_URI = "pickleflow://config";
    static final String GUIDE_URI = "pickleflow://guide/extended-gherkin";

    private static final String EXTENDED_GHERKIN_GUIDE = """
            # PickleFlow Extended Gherkin Reference

            ## 1. File Header
            Opt into Extended Gherkin per feature (or switch per feature in multi-feature files):
            ```gherkin
            # extended: true
            # language: en
            Feature: Checkout
            ```

            ## 2. Typed `@Meta` Tags
            Tags can carry typed attributes, nested `{ ... }` objects, and arrays `[...]`:
            - Flag: `@Smoke`
            - Single positional value: `@Retry(3)`, `@Epic("Payments")`
            - Named attributes: `@Retry(maxAttempts = 3, delayMs = 250)`
            - Arrays: `@Environments(["staging", "prod"])`
            - Nested objects: `@Audit(by = { id = "U100", role = ADMIN })`
            - Never write `null` in feature tags; omit optional attributes to keep defaults.

            ## 3. Placeholders, Expressions & Outline Parameters
            1. Scenario Outline `<column>` placeholders expand per `Examples` row.
            2. Config placeholders: `${key}` or `${key:default}` (syntax configurable in vocabulary `valueSyntax`).
            3. Runtime expressions: `#{...}` (e.g. `#{#scenario.name}`).

            ## 4. DataTables & DocStrings
            - Steps expecting `DATA_TABLE` may declare expected column headers in `table.names` (`table.transposed`).
            - DocStrings can declare a content type after the opening fence (e.g. ```` ```json ```` or `\"""json`).

            ## 5. PickleFlow Query Language
            Boolean expressions over tags and attributes, e.g.:
            - `@Smoke and not @Slow`
            - `@Retry(max >= 2)`
            - `(@Checkout or @Billing) and not @Flaky`
            """;

    private McpContent() {}

    static List<McpServerFeatures.SyncResourceSpecification> resources(WorkspaceIndex index) {
        return List.of(
                new McpServerFeatures.SyncResourceSpecification(
                        McpSchema.Resource.builder(VOCABULARY_URI, "PickleFlow Vocabulary")
                                .description("Live merged GherkinVocabulary (Vocabularies format 1)")
                                .mimeType("application/json")
                                .build(),
                        (exchange, request) -> {
                            WorkspaceIndex.Snapshot snapshot = index.snapshot();
                            String json = JsonCodec.toJson(Vocabularies.write(snapshot.vocabulary()));
                            return textResource(request.uri(), "application/json", json);
                        }),
                new McpServerFeatures.SyncResourceSpecification(
                        McpSchema.Resource.builder(CONFIG_URI, "PickleFlow Workspace Config")
                                .description("Active pickleflow.json configuration (features, vocabularies, "
                                        + "producers, runners, strictTags)")
                                .mimeType("application/json")
                                .build(),
                        (exchange, request) -> textResource(request.uri(), "application/json",
                                serializeConfig(index.config()))),
                new McpServerFeatures.SyncResourceSpecification(
                        McpSchema.Resource.builder(GUIDE_URI, "Extended Gherkin Guide")
                                .description("Compact reference of PickleFlow Extended Gherkin, @Meta tags, "
                                        + "placeholders/expressions, and Query Language")
                                .mimeType("text/markdown")
                                .build(),
                        (exchange, request) -> textResource(request.uri(), "text/markdown", EXTENDED_GHERKIN_GUIDE))
        );
    }

    static List<McpServerFeatures.SyncPromptSpecification> prompts() {
        McpSchema.Prompt writeScenarioPrompt = McpSchema.Prompt.builder("write_scenario")
                .description("Draft or update an Extended Gherkin scenario using live workspace steps and @Meta tags.")
                .arguments(List.of(
                        McpSchema.PromptArgument.builder("goal")
                                .description("Behavior or test case to describe as a Gherkin scenario.")
                                .required(true)
                                .build(),
                        McpSchema.PromptArgument.builder("featurePath")
                                .description("Optional workspace-relative path to the target .feature file.")
                                .required(false)
                                .build()
                ))
                .build();

        McpServerFeatures.SyncPromptSpecification writeScenario = new McpServerFeatures.SyncPromptSpecification(
                writeScenarioPrompt,
                (exchange, request) -> {
                    Map<String, Object> args = request.arguments();
                    String goal = args != null && args.get("goal") instanceof String str && !str.isBlank()
                            ? str.trim()
                            : "the requested behavior";
                    String featurePath = args != null && args.get("featurePath") instanceof String path
                            && !path.isBlank()
                            ? " Target file: `" + path.trim() + "`."
                            : "";
                    String instructions = """
                            Write a PickleFlow Extended Gherkin scenario for: %s.%s

                            Follow this workflow:
                            1. Read `pickleflow://guide/extended-gherkin` if unsure about `# extended: true`, \
                            `@Meta` tag syntax, or `${...}` / `#{...}` values.
                            2. Call `pickleflow_search_steps` and `pickleflow_list_tags` (and \
                            `pickleflow_list_parameter_types` if needed) so you reuse existing steps, table headers, \
                            and `@Meta` tag schemas instead of inventing new ones.
                            3. If glue was recently added, call `pickleflow_refresh_vocabulary` first.
                            4. Draft the scenario and validate it with `pickleflow_validate_feature` (apply any \
                            suggested `quickFixes` or report needed `stepSnippets`).
                            5. Format the result with `pickleflow_format_feature`.
                            """.formatted(goal, featurePath);
                    return McpSchema.GetPromptResult.builder(List.of(
                                    McpSchema.PromptMessage.builder(
                                                    McpSchema.Role.USER,
                                                    McpSchema.TextContent.builder(instructions).build())
                                            .build()))
                            .description("Guided workflow for authoring a valid PickleFlow scenario.")
                            .build();
                });

        McpSchema.Prompt auditPrompt = McpSchema.Prompt.builder("audit_workspace")
                .description("Audit vocabulary health, feature diagnostics, and unused step definitions.")
                .arguments(List.of())
                .build();

        McpServerFeatures.SyncPromptSpecification auditWorkspace = new McpServerFeatures.SyncPromptSpecification(
                auditPrompt,
                (exchange, request) -> {
                    String instructions = """
                            Audit this PickleFlow workspace:
                            1. Call `pickleflow_vocabulary_summary` and report any vocabulary problems or missing \
                            sources.
                            2. Call `pickleflow_validate_feature` with no arguments to validate all workspace \
                            `.feature` files and summarize errors, warnings, and undefined steps.
                            3. Call `pickleflow_find_unused_steps` to identify step definitions that are no longer \
                            referenced by any feature.
                            4. Call `pickleflow_producer_diagnostics` for what the build found wrong in the glue; \
                            say when a report is stale and needs a rebuild.
                            5. For each problem, call `pickleflow_explain_problem` at its file and line for what \
                            its code means, its fixes, the definitions it names and the scenarios it is one in; call \
                            `pickleflow_explain_scenario` to see a scenario's steps as it runs them, and the \
                            arounds, policies, locks and pools that wrap it.
                            6. Summarize findings grouped by severity with concrete remediation steps.
                            """;
                    return McpSchema.GetPromptResult.builder(List.of(
                                    McpSchema.PromptMessage.builder(
                                                    McpSchema.Role.USER,
                                                    McpSchema.TextContent.builder(instructions).build())
                                            .build()))
                            .description("Workspace-wide PickleFlow audit.")
                            .build();
                });

        return List.of(writeScenario, auditWorkspace);
    }

    private static McpSchema.ReadResourceResult textResource(String uri, String mimeType, String text) {
        return McpSchema.ReadResourceResult.builder(List.of(
                        McpSchema.TextResourceContents.builder(uri, text)
                                .mimeType(mimeType)
                                .build()))
                .build();
    }

    private static String serializeConfig(WorkspaceConfig config) {
        List<Map<String, Object>> producers = new ArrayList<>(config.producers().size());
        for (ProducerConfig producer : config.producers()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", producer.name());
            item.put("run", producer.run());
            item.put("watch", producer.watch());
            producers.add(item);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("workspaceRoot", config.workspaceRoot().toString());
        payload.put("features", config.features());
        payload.put("vocabularies", config.vocabularies());
        payload.put("producers", producers);
        payload.put("runners", config.runners());
        payload.put("strictTags", config.strictTags());
        payload.put("watch", config.watch());
        return JsonCodec.toJson(payload);
    }
}
