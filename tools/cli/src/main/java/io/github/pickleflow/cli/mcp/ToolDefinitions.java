package io.github.pickleflow.cli.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.pickleflow.cli.mcp.McpTools.TOOL_AFFECTED_SCENARIOS;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_EXPLAIN_PROBLEM;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_EXPLAIN_SCENARIO;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_FEATURE_OUTLINE;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_FIND_STEP_USAGES;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_FIND_UNUSED_STEPS;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_FORMAT_FEATURE;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_LIST_PARAMETER_TYPES;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_LIST_TAGS;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_PROBLEM_CODES;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_PRODUCER_DIAGNOSTICS;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_QUERY_SCENARIOS;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_REFRESH_VOCABULARY;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_RENAME_TAG;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_RUN_SCENARIOS;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_SEARCH_STEPS;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_VALIDATE_FEATURE;
import static io.github.pickleflow.cli.mcp.McpTools.TOOL_VOCABULARY_SUMMARY;

/** The MCP tools {@link McpTools} offers, as a client lists them: name, description and input schema. */
final class ToolDefinitions {

    private ToolDefinitions() {}

    static List<Map<String, Object>> definitions() {
        return List.of(
                tool(TOOL_VOCABULARY_SUMMARY,
                        "Returns counts, loaded vocabulary JSON sources, origin, and problems.",
                        schema(Map.of(), List.of())),
                tool(TOOL_REFRESH_VOCABULARY,
                        "Runs configured vocabulary producers from pickleflow.json and reloads the merged vocabulary.",
                        schema(Map.of(
                                "producer", prop("string", "Optional producer name to run; runs all if omitted.")
                        ), List.of())),
                tool(TOOL_SEARCH_STEPS,
                        "Searches step definitions in the workspace vocabulary (patterns, parameters, argument "
                                + "expectations, @Where filters, and DataTable headers).",
                        schema(Map.of(
                                "query", prop("string", "Optional case-insensitive substring filter over pattern, id, "
                                        + "or description."),
                                "kind", propEnum("string", "Optional step keyword kind filter.",
                                        List.of("GIVEN", "WHEN", "THEN", "ANY"))
                        ), List.of())),
                tool(TOOL_LIST_TAGS,
                        "Lists known @Meta tag schemas, aliases, allowed targets, required targets, and typed "
                                + "attributes.",
                        schema(Map.of(
                                "query", prop("string", "Optional case-insensitive substring filter over tag name, "
                                        + "aliases, id, or description.")
                        ), List.of())),
                tool(TOOL_LIST_PARAMETER_TYPES,
                        "Lists registered parameter type placeholders, regexes, target types, and examples.",
                        schema(Map.of(
                                "query", prop("string", "Optional case-insensitive substring filter over placeholder, "
                                        + "type, or description.")
                        ), List.of())),
                tool(TOOL_VALIDATE_FEATURE,
                        "Validates a .feature file, inline Gherkin text, or all workspace features (when neither path "
                                + "nor content is given), including quick fixes and step snippets.",
                        schema(Map.of(
                                "path", prop("string", "Path to a .feature file relative to the workspace root."),
                                "content", prop("string", "Inline Gherkin text to validate.")
                        ), List.of())),
                tool(TOOL_QUERY_SCENARIOS,
                        "Evaluates a PickleFlow Query Language expression across workspace .feature files.",
                        schema(Map.of(
                                "query", prop("string", "PickleFlow Query Language expression, e.g. "
                                        + "\"@Smoke and not @Slow\"."),
                                "path", prop("string", "Optional file or directory relative to the workspace root.")
                        ), List.of("query"))),
                tool(TOOL_FORMAT_FEATURE,
                        "Formats a .feature file or inline Gherkin text using PickleFlow's formatter.",
                        schema(Map.of(
                                "path", prop("string", "Path to a .feature file relative to the workspace root."),
                                "content", prop("string", "Inline Gherkin text to format."),
                                "write", prop("boolean", "When true and path is set, writes the formatted text to disk.")
                        ), List.of())),
                tool(TOOL_FIND_STEP_USAGES,
                        "Finds where step definitions are used across workspace .feature files: each step line "
                                + "with the definition that runs it and the scenarios it runs that way in. A Background "
                                + "step is resolved for each scenario, so a filtered definition is used only where it "
                                + "selects the scenario.",
                        schema(Map.of(
                                "stepId", prop("string", "Optional exact StepType id to match."),
                                "query", prop("string", "Optional substring filter over matched step id or pattern."),
                                "path", prop("string", "Optional file or directory relative to the workspace root.")
                        ), List.of())),
                tool(TOOL_AFFECTED_SCENARIOS,
                        "Tells which scenarios changed lines can change the outcome of, such as those of a diff: a "
                                + "changed feature line affects its scenario, or every one under the rule or feature "
                                + "header it is in; a changed line of glue source in any language affects what the "
                                + "declaration owning it (step definition, tag type, around, policy, configurer, lock, "
                                + "pool, observer; from where it is declared to the next one in the file) applies to. "
                                + "Gives each scenario with why, what each change was attributed to, a query for "
                                + "pickleflow_run_scenarios selecting at least them (empty: all), and the changes "
                                + "nothing was found to own, such as helpers the glue calls, whose effect is unknown.",
                        schema(Map.of("changes", changesSchema()), List.of("changes"))),
                tool(TOOL_FIND_UNUSED_STEPS,
                        "Lists step definitions in the workspace vocabulary that run no step of any workspace "
                                + "scenario. Glue other projects use, such as a library's, may be used outside the "
                                + "workspace.",
                        schema(Map.of(
                                "path", prop("string", "Optional file or directory relative to the workspace root.")
                        ), List.of())),
                tool(TOOL_PRODUCER_DIAGNOSTICS,
                        "Returns what vocabulary producers (such as a build's annotation processor) found wrong in "
                                + "glue and features, in any host language: owner/NAME codes, arguments, and places "
                                + "relative to the workspace root, with whether each report is current, stale (the "
                                + "glue changed since; rebuild) or unknown.",
                        schema(Map.of(
                                "path", prop("string", "Optional workspace-relative file: only diagnostics there."),
                                "owner", prop("string", "Optional code owner, such as 'jvm' or 'gherkin'.")
                        ), List.of())),
                tool(TOOL_PROBLEM_CODES,
                        "Explains diagnostic codes (owner/NAME) from their owners' catalogs: Gherkin's, and those "
                                + "producers ship, in any host language: severity, summary, what related places are, "
                                + "and each argument, with whether it is a list.",
                        schema(Map.of(
                                "code", prop("string", "Optional code to explain, such as 'gherkin/STEP_AMBIGUOUS'."),
                                "owner", prop("string", "Optional owner whose codes to list, such as 'jvm'."),
                                "query", prop("string", "Optional case-insensitive substring of a name or summary.")
                        ), List.of())),
                tool(TOOL_EXPLAIN_SCENARIO,
                        "Explains one scenario as it runs: its tags, inherited ones included; the steps it runs, its "
                                + "Backgrounds' first, each with the step definition that runs it here (id, pattern, "
                                + "filter, source, the values it captures) or the codes of the problems that leave "
                                + "it without one, with the candidate definitions they name; its Examples; its "
                                + "problems; producers' diagnostics on it and on those definitions; and the bindings "
                                + "producers say apply to it: arounds, observers, tag policies, configurers, locks and "
                                + "pools. A Background step is resolved for this scenario alone.",
                        schema(Map.of(
                                "path", prop("string", "Feature file, relative to the workspace."),
                                "content", prop("string", "Feature text to use instead of the file's."),
                                "line", prop("integer", "Any 1-based line of the scenario, its tags included."),
                                "name", prop("string", "The scenario's name, when no line is given.")
                        ), List.of())),
                tool(TOOL_EXPLAIN_PROBLEM,
                        "Explains the problems at a line of a feature or of any producer's source: each diagnostic "
                                + "with its code's catalog entry, the quick fixes and step snippet for it, the step "
                                + "definitions it names, and, for a step, the scenarios it is a problem in, a "
                                + "Background step's resolved for each scenario alone. Producers' diagnostics there "
                                + "come with their catalog entries too.",
                        schema(Map.of(
                                "path", prop("string", "File, relative to the workspace: a feature, or a source a "
                                        + "producer reported on."),
                                "content", prop("string", "Feature text to use instead of the file's."),
                                "line", prop("integer", "The 1-based line."),
                                "code", prop("string", "Optional code (owner/NAME) to explain alone.")
                        ), List.of("line"))),
                tool(TOOL_FEATURE_OUTLINE,
                        "Returns the structural outline (features, rules, scenarios, Examples, tags, and line ranges) "
                                + "of a .feature file or inline Gherkin text.",
                        schema(Map.of(
                                "path", prop("string", "Path to a .feature file relative to the workspace root."),
                                "content", prop("string", "Inline Gherkin text to outline.")
                        ), List.of())),
                tool(TOOL_RENAME_TAG,
                        "Computes (and optionally applies) surgical cross-file edits to rename a @Meta tag or one of "
                                + "its attributes.",
                        schema(Map.of(
                                "oldName", prop("string", "Existing tag name (with or without leading @)."),
                                "newName", prop("string", "Replacement tag name (required when renaming the tag)."),
                                "oldAttribute", prop("string", "Existing attribute key to rename within oldName."),
                                "newAttribute", prop("string", "Replacement attribute key when renaming an attribute."),
                                "path", prop("string", "Optional file or directory relative to the workspace root."),
                                "write", prop("boolean", "When true, writes updated files to disk (default: false).")
                        ), List.of("oldName"))),
                tool(TOOL_RUN_SCENARIOS,
                        "Executes a configured runner command template from pickleflow.json. A runner that "
                                + "writes results ({results}, or the PICKLEFLOW_RESULTS environment variable) has them "
                                + "returned: each scenario that did not pass with its failure, failing step and "
                                + "attempts, with what each published (logs as text, attachments by media type and "
                                + "size); passing ones in brief, with retried ones marked flaky; and the counts. "
                                + "Its raw output is then cut to its end.",
                        schema(Map.of(
                                "runner", prop("string", "Optional runner name (defaults to 'default' or sole runner)."),
                                "query", prop("string", "Optional PickleFlow Query Language expression for {query}."),
                                "path", prop("string", "Optional workspace-relative path for {path}.")
                        ), List.of()))
        );
    }

    /** The {@code changes} argument of {@value McpTools#TOOL_AFFECTED_SCENARIOS}: files, each with its changed lines. */
    private static Map<String, Object> changesSchema() {
        Map<String, Object> line = Map.of("type", "integer", "minimum", 1);
        Map<String, Object> range = Map.of("type", "object", "properties", Map.of("start", line, "end", line),
                "required", List.of("start"));
        Map<String, Object> lines = Map.of("type", "array",
                "description", "1-based lines changed: a number, or {start, end} inclusive.",
                "items", Map.of("oneOf", List.of(line, range)));
        Map<String, Object> change = Map.of("type", "object",
                "properties", Map.of("path", prop("string", "File, relative to the workspace."), "lines", lines),
                "required", List.of("path"));
        return Map.of("type", "array", "items", change,
                "description", "Changed workspace files, each with the lines changed in it as it is now; a change "
                        + "with no lines is the whole file.");
    }

    private static Map<String, Object> tool(String name, String description, Map<String, Object> inputSchema) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", name);
        map.put("description", description);
        map.put("inputSchema", inputSchema);
        return map;
    }

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", "object");
        map.put("properties", properties);
        if (!required.isEmpty()) {
            map.put("required", required);
        }
        return map;
    }

    private static Map<String, Object> prop(String type, String description) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", type);
        map.put("description", description);
        return map;
    }

    private static Map<String, Object> propEnum(String type, String description, List<String> values) {
        Map<String, Object> map = prop(type, description);
        map.put("enum", values);
        return map;
    }
}
