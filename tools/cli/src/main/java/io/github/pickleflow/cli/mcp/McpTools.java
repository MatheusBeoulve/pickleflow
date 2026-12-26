package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.JsonCodec;
import io.github.pickleflow.cli.workspace.ProducerBindings;
import io.github.pickleflow.cli.workspace.ProducerReport;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.api.GherkinSyntaxException;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QueryExpressions;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.DocumentOutline;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.gherkin.syntax.QuickFixes;
import io.github.pickleflow.gherkin.syntax.ScenarioExplanation;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TagRenames;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.gherkin.tag.TagSyntax;
import io.github.pickleflow.interchange.bindings.Bindings;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.catalog.CodeCatalogs;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import io.github.pickleflow.interchange.events.Content;
import io.github.pickleflow.interchange.events.Published;
import io.github.pickleflow.interchange.events.Value;
import io.github.pickleflow.interchange.results.RunResults;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Serial;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * MCP tool definitions and execution backed by {@link WorkspaceIndex}.
 */
final class McpTools {

    static final String TOOL_VOCABULARY_SUMMARY = "pickleflow_vocabulary_summary";
    static final String TOOL_REFRESH_VOCABULARY = "pickleflow_refresh_vocabulary";
    static final String TOOL_SEARCH_STEPS = "pickleflow_search_steps";
    static final String TOOL_LIST_TAGS = "pickleflow_list_tags";
    static final String TOOL_LIST_PARAMETER_TYPES = "pickleflow_list_parameter_types";
    static final String TOOL_VALIDATE_FEATURE = "pickleflow_validate_feature";
    static final String TOOL_QUERY_SCENARIOS = "pickleflow_query_scenarios";
    static final String TOOL_FORMAT_FEATURE = "pickleflow_format_feature";
    static final String TOOL_FIND_STEP_USAGES = "pickleflow_find_step_usages";
    static final String TOOL_AFFECTED_SCENARIOS = "pickleflow_affected_scenarios";
    static final String TOOL_FIND_UNUSED_STEPS = "pickleflow_find_unused_steps";
    static final String TOOL_FEATURE_OUTLINE = "pickleflow_feature_outline";
    static final String TOOL_RENAME_TAG = "pickleflow_rename_tag";
    static final String TOOL_RUN_SCENARIOS = "pickleflow_run_scenarios";
    static final String TOOL_PRODUCER_DIAGNOSTICS = "pickleflow_producer_diagnostics";
    static final String TOOL_PROBLEM_CODES = "pickleflow_problem_codes";
    static final String TOOL_EXPLAIN_SCENARIO = "pickleflow_explain_scenario";
    static final String TOOL_EXPLAIN_PROBLEM = "pickleflow_explain_problem";

    private McpTools() {}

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

    static Map<String, Object> call(WorkspaceIndex index, String name, Map<String, @Nullable Object> arguments)
            throws IOException {
        Objects.requireNonNull(index, "index");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(arguments, "arguments");
        Map<String, Object> result = dispatch(index, name, arguments);
        // an answer from the vocabulary says so when what its producers read changed since
        if (USES_VOCABULARY.contains(name)) {
            WorkspaceIndex.Freshness freshness = index.freshness();
            if (freshness.status() == WorkspaceIndex.Freshness.Status.STALE) {
                Map<String, Object> answer = new LinkedHashMap<>(result);
                answer.put("staleVocabulary", freshness(freshness));
                return answer;
            }
        }
        return result;
    }

    /** The tools whose answers come from the producers' vocabulary. */
    private static final Set<String> USES_VOCABULARY = Set.of(TOOL_SEARCH_STEPS, TOOL_LIST_TAGS,
            TOOL_LIST_PARAMETER_TYPES, TOOL_VALIDATE_FEATURE, TOOL_FIND_STEP_USAGES, TOOL_FIND_UNUSED_STEPS,
            TOOL_EXPLAIN_SCENARIO, TOOL_EXPLAIN_PROBLEM, TOOL_AFFECTED_SCENARIOS);

    private static Map<String, Object> freshness(WorkspaceIndex.Freshness freshness) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("status", freshness.status().name());
        Instant writtenAt = freshness.writtenAt();
        if (writtenAt != null) {
            item.put("writtenAt", writtenAt.toString());
        }
        if (!freshness.changed().isEmpty()) {
            item.put("changedSince", freshness.changed());
            item.put("producers", freshness.producers());
            item.put("refreshWith", TOOL_REFRESH_VOCABULARY);
        }
        return item;
    }

    private static Map<String, Object> dispatch(WorkspaceIndex index, String name,
                                                Map<String, @Nullable Object> arguments) throws IOException {
        return switch (name) {
            case TOOL_VOCABULARY_SUMMARY -> vocabularySummary(index.snapshot(), index);
            case TOOL_REFRESH_VOCABULARY -> refreshVocabulary(index, arguments);
            case TOOL_SEARCH_STEPS -> searchSteps(index.snapshot(), arguments);
            case TOOL_LIST_TAGS -> listTags(index.snapshot(), arguments);
            case TOOL_LIST_PARAMETER_TYPES -> listParameterTypes(index.snapshot(), arguments);
            case TOOL_VALIDATE_FEATURE -> validateFeature(index, index.snapshot(), arguments);
            case TOOL_QUERY_SCENARIOS -> queryScenarios(index, index.snapshot(), arguments);
            case TOOL_FORMAT_FEATURE -> formatFeature(index, index.snapshot(), arguments);
            case TOOL_FIND_STEP_USAGES -> findStepUsages(index, index.snapshot(), arguments);
            case TOOL_FIND_UNUSED_STEPS -> findUnusedSteps(index, index.snapshot(), arguments);
            case TOOL_AFFECTED_SCENARIOS -> AffectedScenarios.call(index, index.snapshot(), arguments);
            case TOOL_FEATURE_OUTLINE -> featureOutline(index, index.snapshot(), arguments);
            case TOOL_RENAME_TAG -> renameTag(index, index.snapshot(), arguments);
            case TOOL_RUN_SCENARIOS -> runScenarios(index, arguments);
            case TOOL_PRODUCER_DIAGNOSTICS -> producerDiagnostics(index.snapshot(), arguments);
            case TOOL_PROBLEM_CODES -> problemCodes(index.snapshot(), arguments);
            case TOOL_EXPLAIN_SCENARIO -> explainScenario(index, index.snapshot(), arguments);
            case TOOL_EXPLAIN_PROBLEM -> explainProblem(index, index.snapshot(), arguments);
            default -> throw new UnknownToolException(name);
        };
    }

    /**
     * The problems at a line: a feature's, a step's resolved for each scenario it runs in, and producers'; each
     * explained by its code's catalog, with its fixes and the definitions it names.
     */
    private static Map<String, Object> explainProblem(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                                      Map<String, @Nullable Object> arguments) throws IOException {
        if (!(arguments.get("line") instanceof Number number)) {
            throw new IllegalArgumentException("Missing required argument: line");
        }
        int line = number.intValue();
        String code = optionalString(arguments, "code");
        String pathText = optionalString(arguments, "path");
        String uri = pathText == null ? null : InterchangeDiagnostics.uri(index.relativize(
                index.resolveWorkspacePath(pathText)));
        List<Map<String, Object>> problems = new ArrayList<>();

        if (arguments.get("content") != null || (pathText != null && pathText.endsWith(".feature"))) {
            SourceInput input = readSourceInput(index, arguments);
            GherkinLanguage language = language(index, snapshot, input.path());
            SyntaxTree tree = language.parse(input.text());
            if (line < 1 || line > tree.lineCount()) {
                throw new IllegalArgumentException("No line " + line + " in the feature");
            }
            for (Located located : problemsAt(language, tree, line)) {
                Diagnostic diagnostic = located.diagnostic();
                String full = InterchangeDiagnostics.OWNER + "/" + diagnostic.problem().name();
                if (code != null && !code.equals(full)) {
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("diagnostic", DiagnosticReports.write(InterchangeDiagnostics.of(diagnostic, tree, uri,
                        snapshot.vocabulary())));
                snapshot.code(full).ifPresent(entry -> item.put("explanation", CodeCatalogs.write(entry)));
                if (!located.scenarios().isEmpty()) {
                    item.put("scenarios", located.scenarios());
                }
                Set<String> named = new LinkedHashSet<>(diagnostic.list("definitions"));
                if (!named.isEmpty()) {
                    item.put("definitions", definitions(snapshot, named));
                }
                List<QuickFixes.Fix> fixes = language.quickFixes(tree, diagnostic);
                if (!fixes.isEmpty()) {
                    item.put("quickFixes", serializeQuickFixes(tree, fixes));
                }
                // only a step no definition takes needs a new one
                if (diagnostic.problem() == Problem.STEP_UNIMPLEMENTED
                        || diagnostic.problem() == Problem.STEP_ARGUMENT_INVALID) {
                    language.stepSnippetAt(tree, diagnostic.offset()).ifPresent(skeleton ->
                            item.put("stepSnippet", serializeSkeleton(line, skeleton)));
                }
                problems.add(item);
            }
        }

        // what producers said of the line, in whatever language the file is
        if (uri != null) {
            for (ProducerReport report : snapshot.reports()) {
                for (DiagnosticReport.Diagnostic diagnostic : report.diagnostics()) {
                    DiagnosticReport.Location location = diagnostic.location();
                    DiagnosticReport.Region region = location == null ? null : location.region();
                    if (location == null || !uri.equals(location.uri()) || region == null
                            || line < region.startLine() || line > region.endLine()
                            || (code != null && !code.equals(diagnostic.code()))) {
                        continue;
                    }
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("diagnostic", DiagnosticReports.write(diagnostic));
                    item.put("producer", report.producer());
                    item.put("freshness", report.freshness().name());
                    snapshot.code(diagnostic.code()).ifPresent(entry -> item.put("explanation",
                            CodeCatalogs.write(entry)));
                    problems.add(item);
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        if (pathText != null) {
            result.put("path", index.relativize(index.resolveWorkspacePath(pathText)));
        }
        result.put("line", line);
        result.put("problems", problems);
        return result;
    }

    /**
     * A problem at a line, and the scenarios it is one in: those of a step's, as each scenario it runs in resolves it.
     */
    private record Located(Diagnostic diagnostic, List<String> scenarios) {}

    /**
     * The feature's problems on {@code line}: its own but its steps', then those of a step there as each scenario it
     * runs in resolves it, one per problem, naming the scenarios it is one in.
     */
    private static List<Located> problemsAt(GherkinLanguage language, SyntaxTree tree, int line) {
        List<Located> located = new ArrayList<>();
        for (Diagnostic diagnostic : language.diagnostics(tree)) {
            if (diagnostic.problem().group() != Problem.Group.STEP && covers(tree, diagnostic, line)) {
                located.add(new Located(diagnostic, List.of()));
            }
        }
        Map<Diagnostic, List<String>> byScenario = new LinkedHashMap<>();
        for (SyntaxNode scenario : scenariosOf(tree.root())) {
            ScenarioExplanation explanation = language.explainScenario(tree, scenario.offset()).orElse(null);
            if (explanation == null) {
                continue;
            }
            for (ScenarioExplanation.Step step : explanation.steps()) {
                if (tree.line(step.offset()) <= line && line <= tree.line(Math.max(step.offset(), step.end() - 1))) {
                    for (Diagnostic diagnostic : step.diagnostics()) {
                        if (covers(tree, diagnostic, line)) {
                            byScenario.computeIfAbsent(diagnostic, key -> new ArrayList<>())
                                    .add(explanation.name());
                        }
                    }
                }
            }
        }
        byScenario.forEach((diagnostic, scenarios) -> located.add(new Located(diagnostic, scenarios)));
        return located;
    }

    private static boolean covers(SyntaxTree tree, Diagnostic diagnostic, int line) {
        return tree.line(diagnostic.offset()) <= line
                && line <= tree.line(Math.max(diagnostic.offset(), diagnostic.end() - 1));
    }

    private static List<SyntaxNode> scenariosOf(SyntaxNode node) {
        List<SyntaxNode> scenarios = new ArrayList<>();
        for (SyntaxNode child : node.nodes()) {
            if (child.kind() == NodeKind.SCENARIO) {
                scenarios.add(child);
            } else if (child.kind() == NodeKind.FILE || child.kind() == NodeKind.FEATURE
                    || child.kind() == NodeKind.RULE) {
                scenarios.addAll(scenariosOf(child));
            }
        }
        return scenarios;
    }

    /** The values a matched step passes its definition, each with its parameter's name and type. */
    private static List<Map<String, Object>> argumentValues(SyntaxTree tree, StepMatcher.Match match) {
        List<Map<String, Object>> values = new ArrayList<>();
        for (StepMatcher.Argument argument : match.arguments()) {
            StepMatcher.Span span = argument.value() != null ? argument.value() : argument.text();
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("name", argument.name());
            value.put("type", argument.type());
            if (span != null) {
                value.put("value", tree.text().substring(span.offset(), span.end()));
            }
            values.add(value);
        }
        return values;
    }

    /** One scenario as it runs, its Background steps resolved for it alone. */
    private static Map<String, Object> explainScenario(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                                       Map<String, @Nullable Object> arguments) throws IOException {
        SourceInput input = readSourceInput(index, arguments);
        GherkinLanguage language = language(index, snapshot, input.path());
        SyntaxTree tree = language.parse(input.text());
        ScenarioExplanation explanation = language.explainScenario(tree, scenarioOffset(tree, arguments))
                .orElseThrow(() -> new IllegalArgumentException("No scenario is there"));
        String uri = input.path() == null ? null : InterchangeDiagnostics.uri(index.relativize(input.path()));
        GherkinVocabulary vocabulary = snapshot.vocabulary();

        Map<String, Object> result = new LinkedHashMap<>();
        if (input.path() != null) {
            result.put("path", index.relativize(input.path()));
        }
        result.put("feature", explanation.feature());
        if (!explanation.rule().isEmpty()) {
            result.put("rule", explanation.rule());
        }
        result.put("scenario", explanation.name());
        result.put("keyword", explanation.keyword());
        result.put("outline", explanation.outline());
        result.put("line", tree.line(explanation.offset()));
        result.put("tags", explanation.tags().stream().map(tag -> tag(tree, tag)).toList());

        List<Map<String, Object>> steps = new ArrayList<>();
        Set<String> used = new LinkedHashSet<>();
        for (ScenarioExplanation.Step step : explanation.steps()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("in", step.origin() == ScenarioExplanation.Origin.SCENARIO ? "scenario"
                    : step.origin().name().toLowerCase(Locale.ROOT) + " background");
            item.put("line", tree.line(step.offset()));
            item.put("keyword", step.keyword());
            item.put("text", step.text());
            if (!step.argument().equals("none")) {
                item.put("argument", step.argument());
            }
            StepMatcher.Match match = step.match();
            if (match != null) {
                item.put("definition", match.stepType().id());
                used.add(match.stepType().id());
                List<Map<String, Object>> values = argumentValues(tree, match);
                if (!values.isEmpty()) {
                    item.put("values", values);
                }
            }
            // the definitions an ambiguous or filtered-out step names, which are where it is fixed
            List<String> candidates = step.diagnostics().stream()
                    .flatMap(diagnostic -> diagnostic.list("definitions").stream()).distinct().toList();
            if (!candidates.isEmpty()) {
                item.put("candidates", candidates);
                used.addAll(candidates);
            }
            if (!step.diagnostics().isEmpty()) {
                item.put("problems", step.diagnostics().stream()
                        .map(diagnostic -> InterchangeDiagnostics.OWNER + "/" + diagnostic.problem().name())
                        .toList());
            }
            steps.add(item);
        }
        result.put("steps", steps);
        result.put("definitions", definitions(snapshot, used));

        if (!explanation.examples().isEmpty()) {
            List<Map<String, Object>> examples = new ArrayList<>();
            for (ScenarioExplanation.Examples block : explanation.examples()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", block.name());
                item.put("line", tree.line(block.offset()));
                item.put("tags", block.tags().stream().map(tag -> tag(tree, tag)).toList());
                item.put("columns", block.columns());
                item.put("rows", block.rows().stream().map(row -> {
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("line", tree.line(row.offset()));
                    entry.put("values", row.values());
                    return entry;
                }).toList());
                examples.add(item);
            }
            result.put("examples", examples);
        }
        result.put("diagnostics", explanation.diagnostics().stream()
                .map(diagnostic -> DiagnosticReports.write(InterchangeDiagnostics.of(diagnostic, tree, uri,
                        vocabulary)))
                .toList());

        // what producers said of the scenario's lines
        int first = explanation.tags().stream().filter(tag -> tag.origin() == ScenarioExplanation.Origin.SCENARIO)
                .mapToInt(tag -> tree.line(tag.offset())).min().orElse(tree.line(explanation.offset()));
        int last = tree.line(Math.max(explanation.offset(), explanation.end() - 1));
        List<Map<String, Object>> reported = new ArrayList<>();
        if (uri != null) {
            for (ProducerReport report : snapshot.reports()) {
                for (DiagnosticReport.Diagnostic diagnostic : report.diagnostics()) {
                    DiagnosticReport.Location location = diagnostic.location();
                    DiagnosticReport.Region region = location == null ? null : location.region();
                    if (location != null && uri.equals(location.uri()) && region != null
                            && region.startLine() >= first && region.startLine() <= last) {
                        reported.add(producerDiagnostic(report, diagnostic));
                    }
                }
            }
        }
        result.put("producerDiagnostics", reported);
        result.put("bindings", bindings(snapshot, explanation.targets(),
                input.path() == null ? null : index.relativize(input.path())));
        return result;
    }

    /**
     * What producers say wraps or constrains the scenario besides its steps, outermost first within each kind, as
     * {@link BindingMatch} tells which apply.
     */
    private static List<Map<String, Object>> bindings(WorkspaceIndex.Snapshot snapshot,
                                                      ScenarioExplanation.Targets targets, @Nullable String path) {
        record Found(Bindings.Binding binding, Map<String, Object> item) {}

        List<Found> found = new ArrayList<>();
        for (ProducerBindings document : snapshot.bindings()) {
            if (!snapshot.applies(document, path)) {
                continue;
            }
            for (Bindings.Binding binding : document.bindings()) {
                BindingMatch match = BindingMatch.of(binding, targets, path);
                if (!match.applies()) {
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>(Bindings.write(binding));
                if (match.invalidQuery() != null) {
                    item.put("invalidQuery", match.invalidQuery());
                }
                item.put("producer", document.producer());
                if (document.freshness() == ProducerReport.Freshness.STALE) {
                    item.put("stale", true);
                }
                if (!match.placed()) {
                    item.put("onlyIfFeatureIn", binding.featureDirectories());
                }
                found.add(new Found(binding, item));
            }
        }
        found.sort(Comparator.<Found, Bindings.Kind>comparing(entry -> entry.binding().kind())
                .thenComparingInt(entry -> entry.binding().order()));
        return found.stream().map(Found::item).toList();
    }

    /**
     * The step definitions of {@code ids}: kind, pattern, filter, source, and the diagnostics producers reported in
     * their source, from the line it is declared at to the next definition declared in the same file.
     */
    private static List<Map<String, Object>> definitions(WorkspaceIndex.Snapshot snapshot, Set<String> ids) {
        List<StepType> all = snapshot.vocabulary().stepTypes();
        List<Map<String, Object>> definitions = new ArrayList<>();
        for (String id : ids) {
            StepType stepType = all.stream().filter(candidate -> candidate.id().equals(id)).findFirst().orElse(null);
            if (stepType == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", stepType.id());
            item.put("kind", stepType.kind().name());
            item.put("pattern", stepType.pattern());
            if (!stepType.where().isEmpty()) {
                item.put("where", stepType.where());
            }
            if (!stepType.featureDirectories().isEmpty()) {
                item.put("featureDirectories", stepType.featureDirectories());
            }
            SourceLocation source = stepType.source();
            if (source != null) {
                Map<String, Object> place = new LinkedHashMap<>();
                place.put("uri", source.uri());
                if (source.at().line() > 0) {
                    place.put("line", source.at().line());
                }
                if (!source.symbol().isEmpty()) {
                    place.put("symbol", source.symbol());
                }
                item.put("source", place);
                List<Map<String, Object>> reported = new ArrayList<>();
                for (ProducerReport report : snapshot.reports()) {
                    for (DiagnosticReport.Diagnostic diagnostic : report.diagnostics()) {
                        if (declaredNear(all, source, diagnostic.location())) {
                            reported.add(producerDiagnostic(report, diagnostic));
                        }
                    }
                }
                if (!reported.isEmpty()) {
                    item.put("producerDiagnostics", reported);
                }
            }
            definitions.add(item);
        }
        return definitions;
    }

    /** Whether {@code location} is in {@code source}'s file, at its line or after, before the next definition's. */
    private static boolean declaredNear(List<StepType> all, SourceLocation source,
                                        DiagnosticReport.@Nullable Location location) {
        DiagnosticReport.Region region = location == null ? null : location.region();
        if (location == null || region == null || !source.uri().equals(location.uri()) || source.at().line() <= 0
                || region.startLine() < source.at().line()) {
            return false;
        }
        for (StepType other : all) {
            SourceLocation next = other.source();
            if (next != null && next.uri().equals(source.uri()) && next.at().line() > source.at().line()
                    && next.at().line() <= region.startLine()) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, Object> producerDiagnostic(ProducerReport report,
                                                          DiagnosticReport.Diagnostic diagnostic) {
        Map<String, Object> item = new LinkedHashMap<>(DiagnosticReports.write(diagnostic));
        item.put("producer", report.producer());
        item.put("freshness", report.freshness().name());
        return item;
    }

    private static Map<String, Object> tag(SyntaxTree tree, ScenarioExplanation.Tag tag) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("tag", tag.text());
        item.put("on", tag.origin().name().toLowerCase(Locale.ROOT));
        item.put("line", tree.line(tag.offset()));
        return item;
    }

    /** Where the scenario asked for is: at the given line, else the one of the given name. */
    private static int scenarioOffset(SyntaxTree tree, Map<String, @Nullable Object> arguments) {
        if (arguments.get("line") instanceof Number number) {
            int line = number.intValue();
            if (line < 1 || line > tree.lineCount()) {
                throw new IllegalArgumentException("No line " + line + " in the feature");
            }
            int start = tree.lineStart(line);
            String text = tree.text();
            int at = start;
            while (at < text.length() && text.charAt(at) != '\n' && Character.isWhitespace(text.charAt(at))) {
                at++;
            }
            return at < text.length() && text.charAt(at) != '\n' ? at : start;
        }
        String name = optionalString(arguments, "name");
        if (name == null) {
            throw new IllegalArgumentException("Give the scenario's line or its name");
        }
        return scenarioNamed(DocumentOutline.symbols(tree), name.strip())
                .orElseThrow(() -> new IllegalArgumentException("No scenario is named '" + name.strip() + "'"));
    }

    private static Optional<Integer> scenarioNamed(List<DocumentOutline.Symbol> symbols, String name) {
        for (DocumentOutline.Symbol symbol : symbols) {
            if (symbol.kind() == NodeKind.SCENARIO && symbol.name().strip().equals(name)) {
                return Optional.of(symbol.nameOffset());
            }
            Optional<Integer> inner = scenarioNamed(symbol.children(), name);
            if (inner.isPresent()) {
                return inner;
            }
        }
        return Optional.empty();
    }

    /** The codes of the loaded catalogs, as their catalogs write them, filtered by code, owner and text. */
    private static Map<String, Object> problemCodes(WorkspaceIndex.Snapshot snapshot,
                                                    Map<String, @Nullable Object> arguments) {
        String code = arguments.get("code") instanceof String text && !text.isBlank() ? text.strip() : null;
        String owner = arguments.get("owner") instanceof String text && !text.isBlank() ? text.strip() : null;
        String query = arguments.get("query") instanceof String text && !text.isBlank()
                ? text.strip().toLowerCase(Locale.ROOT) : null;
        List<Map<String, Object>> codes = new ArrayList<>();
        for (CodeCatalog catalog : snapshot.catalogs()) {
            if (owner != null && !catalog.owner().equals(owner)) {
                continue;
            }
            for (CodeCatalog.Code entry : catalog.codes()) {
                String full = catalog.owner() + "/" + entry.name();
                if ((code == null || code.equals(full)) && (query == null
                        || full.toLowerCase(Locale.ROOT).contains(query)
                        || entry.summary().toLowerCase(Locale.ROOT).contains(query))) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("code", full);
                    item.putAll(CodeCatalogs.write(entry));
                    item.remove("name");
                    codes.add(item);
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("owners", snapshot.catalogs().stream().map(CodeCatalog::owner).toList());
        result.put("codes", codes);
        return result;
    }

    /** The producers' reports, their diagnostics in the interchange shape, filtered by file and owner. */
    private static Map<String, Object> producerDiagnostics(WorkspaceIndex.Snapshot snapshot,
                                                           Map<String, @Nullable Object> arguments) {
        String path = arguments.get("path") instanceof String text && !text.isBlank()
                ? InterchangeDiagnostics.uri(text.strip().replace('\\', '/')) : null;
        String owner = arguments.get("owner") instanceof String text && !text.isBlank() ? text.strip() : null;
        List<Map<String, Object>> reports = new ArrayList<>();
        for (ProducerReport report : snapshot.reports()) {
            List<Map<String, Object>> diagnostics = new ArrayList<>();
            for (DiagnosticReport.Diagnostic diagnostic : report.diagnostics()) {
                DiagnosticReport.Location location = diagnostic.location();
                if ((owner == null || diagnostic.owner().equals(owner))
                        && (path == null || (location != null && path.equals(location.uri())))) {
                    diagnostics.add(DiagnosticReports.write(diagnostic));
                }
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("producer", report.producer());
            item.put("freshness", report.freshness().name());
            item.put("diagnostics", diagnostics);
            if (!report.problems().isEmpty()) {
                item.put("problems", report.problems());
            }
            reports.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reports", reports);
        return result;
    }

    private static Map<String, Object> vocabularySummary(WorkspaceIndex.Snapshot snapshot, WorkspaceIndex index) {
        GherkinVocabulary vocabulary = snapshot.vocabulary();
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("dialects", vocabulary.dialects().dialects().size());
        counts.put("tagTypes", vocabulary.tagTypes().size());
        counts.put("stepTypes", vocabulary.stepTypes().size());
        counts.put("parameterTypes", vocabulary.parameterTypes().size());
        counts.put("docStringTypes", vocabulary.docStringTypes().size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("counts", counts);
        result.put("dialects", vocabulary.dialects().dialects().stream()
                .map(GherkinDialect::languageCode)
                .toList());
        result.put("docStringTypes", vocabulary.docStringTypes());
        result.put("vocabularySources", snapshot.vocabularySources().stream().map(index::relativize).toList());
        GherkinVocabulary.Origin origin = vocabulary.origin();
        if (origin != null) {
            Map<String, Object> originMap = new LinkedHashMap<>();
            originMap.put("producer", origin.producer());
            originMap.put("exportedAt", origin.exportedAt());
            originMap.put("fingerprint", origin.fingerprint());
            result.put("origin", originMap);
        }
        result.put("problems", snapshot.problems().stream().map(McpTools::problemMap).toList());
        result.put("freshness", freshness(index.freshness()));
        return result;
    }

    private static Map<String, Object> refreshVocabulary(WorkspaceIndex index,
                                                           Map<String, @Nullable Object> arguments) {
        String producer = optionalString(arguments, "producer");
        List<WorkspaceIndex.ProducerResult> producerResults = index.runProducers(
                producer, new PrintWriter(new StringWriter()));
        WorkspaceIndex.Snapshot snapshot = index.snapshot();
        Map<String, Object> result = vocabularySummary(snapshot, index);
        List<Map<String, Object>> serializedProducers = new ArrayList<>(producerResults.size());
        for (WorkspaceIndex.ProducerResult entry : producerResults) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", entry.name());
            item.put("exitCode", entry.exitCode());
            item.put("output", entry.output());
            serializedProducers.add(item);
        }
        result.put("producers", serializedProducers);
        return result;
    }

    private static Map<String, Object> searchSteps(WorkspaceIndex.Snapshot snapshot,
                                                     Map<String, @Nullable Object> arguments) {
        String query = optionalString(arguments, "query");
        String kindText = optionalString(arguments, "kind");
        StepType.Kind kind = kindText == null ? null : parseStepKind(kindText);

        List<StepType> matched = new ArrayList<>();
        for (StepType step : snapshot.vocabulary().stepTypes()) {
            if (kind != null && step.kind() != kind) {
                continue;
            }
            if (query != null && !matchesAny(query, step.pattern(), step.id(), step.description(), step.where())) {
                continue;
            }
            matched.add(step);
        }
        Object serialized = Vocabularies.write(GherkinVocabulary.builder().stepTypes(matched).build()).get("stepTypes");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", matched.size());
        result.put("steps", serialized != null ? serialized : List.of());
        return result;
    }

    private static Map<String, Object> listTags(WorkspaceIndex.Snapshot snapshot,
                                                  Map<String, @Nullable Object> arguments) {
        String query = optionalString(arguments, "query");
        List<TagType> matched = new ArrayList<>();
        for (TagType tag : snapshot.vocabulary().tagTypes()) {
            if (query == null
                    || matchesAny(query, tag.name(), tag.id(), tag.description())
                    || tag.aliases().stream().anyMatch(alias -> containsIgnoreCase(alias, query))) {
                matched.add(tag);
            }
        }
        Object serialized = Vocabularies.write(GherkinVocabulary.builder().tagTypes(matched).build()).get("tagTypes");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", matched.size());
        result.put("tags", serialized != null ? serialized : List.of());
        return result;
    }

    private static Map<String, Object> listParameterTypes(WorkspaceIndex.Snapshot snapshot,
                                                            Map<String, @Nullable Object> arguments) {
        String query = optionalString(arguments, "query");
        List<ParameterTypeSchema> matched = new ArrayList<>();
        for (ParameterTypeSchema param : snapshot.vocabulary().parameterTypes()) {
            if (query == null || matchesAny(query, param.placeholder(), param.type(), param.description())) {
                matched.add(param);
            }
        }
        Object serialized = Vocabularies.write(GherkinVocabulary.builder()
                        .replaceParameterTypes(matched)
                        .build())
                .get("parameterTypes");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", matched.size());
        result.put("parameterTypes", serialized != null ? serialized : List.of());
        return result;
    }

    private static Map<String, Object> validateFeature(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                                         Map<String, @Nullable Object> arguments) throws IOException {
        if (optionalString(arguments, "path") == null && arguments.get("content") == null) {
            return validateWorkspaceFeatures(index, snapshot);
        }
        SourceInput input = readSourceInput(index, arguments);
        return validateSingle(index, snapshot, input.path(), input.text(), true);
    }

    private static Map<String, Object> validateWorkspaceFeatures(WorkspaceIndex index,
                                                                   WorkspaceIndex.Snapshot snapshot)
            throws IOException {
        List<Path> files = index.discoverFeatureFiles((List<String>) null);
        int totalErrors = 0;
        int totalWarnings = 0;
        List<Map<String, Object>> validatedFiles = new ArrayList<>(files.size());
        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, Object> report = validateSingle(index, snapshot, file, text, false);
            totalErrors += ((Number) Objects.requireNonNull(report.get("errorCount"))).intValue();
            totalWarnings += ((Number) Objects.requireNonNull(report.get("warningCount"))).intValue();
            validatedFiles.add(report);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", totalErrors == 0);
        result.put("fileCount", files.size());
        result.put("errorCount", totalErrors);
        result.put("warningCount", totalWarnings);
        result.put("files", validatedFiles);
        return result;
    }

    private static Map<String, Object> validateSingle(WorkspaceIndex index,
                                                      WorkspaceIndex.Snapshot snapshot,
                                                      @Nullable Path path,
                                                      String text,
                                                      boolean includeSuggestions) {
        GherkinLanguage language = language(index, snapshot, path);
        SyntaxTree tree = language.parse(text);
        List<Diagnostic> diagnostics = language.diagnostics(tree);

        int errorCount = 0;
        int warningCount = 0;
        List<Map<String, Object>> items = new ArrayList<>(diagnostics.size());
        List<Map<String, Object>> snippets = new ArrayList<>();
        Set<Integer> snippetLines = new LinkedHashSet<>();

        for (Diagnostic diagnostic : diagnostics) {
            if (diagnostic.severity() == Diagnostic.Severity.ERROR) {
                errorCount++;
            } else {
                warningCount++;
            }
            int line = tree.line(diagnostic.offset());
            items.add(DiagnosticReports.write(InterchangeDiagnostics.of(diagnostic, tree,
                    path == null ? null : InterchangeDiagnostics.uri(index.relativize(path)),
                    snapshot.vocabulary())));

            // only a step no definition takes needs a new one: an ambiguous or filtered-out step has too many, or
            // ones narrowed away, and is fixed in them or in the tags
            if (includeSuggestions && (diagnostic.problem() == Problem.STEP_UNIMPLEMENTED
                    || diagnostic.problem() == Problem.STEP_ARGUMENT_INVALID)) {
                Optional<StepSnippets.Skeleton> skeleton = language.stepSnippetAt(tree, diagnostic.offset());
                if (skeleton.isPresent() && snippetLines.add(line)) {
                    snippets.add(serializeSkeleton(line, skeleton.get()));
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        if (path != null) {
            result.put("path", index.relativize(path));
        }
        result.put("valid", errorCount == 0);
        result.put("errorCount", errorCount);
        result.put("warningCount", warningCount);
        result.put("diagnostics", items);
        if (includeSuggestions) {
            result.put("quickFixes", serializeQuickFixes(tree, language.quickFixes(tree)));
            result.put("stepSnippets", snippets);
        }
        return result;
    }

    private static List<Map<String, Object>> serializeQuickFixes(SyntaxTree tree, List<QuickFixes.Fix> fixes) {
        List<Map<String, Object>> serialized = new ArrayList<>(fixes.size());
        for (QuickFixes.Fix fix : fixes) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("kind", fix.kind().name());
            entry.put("title", fix.title());
            entry.put("preferred", fix.preferred());
            entry.put("edits", serializeEdits(tree, fix.edits()));
            serialized.add(entry);
        }
        return serialized;
    }

    private static Map<String, Object> serializeSkeleton(int line, StepSnippets.Skeleton skeleton) {
        List<Map<String, Object>> params = new ArrayList<>(skeleton.parameters().size());
        for (StepSnippets.Parameter parameter : skeleton.parameters()) {
            Map<String, Object> param = new LinkedHashMap<>();
            param.put("name", parameter.name());
            param.put("kind", parameter.kind().name());
            params.add(param);
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("line", line);
        entry.put("kind", skeleton.kind().name());
        entry.put("pattern", skeleton.pattern());
        entry.put("words", skeleton.words());
        entry.put("parameters", params);
        return entry;
    }

    private static Map<String, Object> queryScenarios(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                                        Map<String, @Nullable Object> arguments) throws IOException {
        String queryText = optionalString(arguments, "query");
        if (queryText == null) {
            throw new IllegalArgumentException("Missing required argument: query");
        }
        String scopePath = optionalString(arguments, "path");
        QueryExpression expression = QueryExpressions.withTagAliases(
                Queries.parse(queryText), snapshot.language().tagTypes());
        List<Path> files = index.discoverFeatureFiles(scopePath);

        List<Map<String, @Nullable Object>> matches = new ArrayList<>();
        List<Map<String, Object>> parseErrors = new ArrayList<>();

        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            SyntaxTree tree = language(index, snapshot, file).parse(text);
            List<Feature> features;
            try {
                features = GherkinParser.features(tree, file.toUri());
            } catch (GherkinSyntaxException e) {
                Map<String, Object> error = new LinkedHashMap<>();
                error.put("file", index.relativize(file));
                error.put("message", e.getMessage());
                parseErrors.add(error);
                continue;
            }
            for (Feature feature : features) {
                for (ModelQueryTarget target : ModelQueryTarget.scenariosOf(feature)) {
                    if (expression.matches(target)) {
                        Scenario scenario = target.scenario().orElseThrow();
                        Map<String, @Nullable Object> match = new LinkedHashMap<>();
                        match.put("file", index.relativize(file));
                        match.put("feature", feature.name());
                        match.put("rule", target.rule().map(Rule::name).orElse(null));
                        match.put("scenario", scenario.name());
                        match.put("line", scenario.line());
                        match.put("tags", target.tags().stream().map(TagSyntax::print).toList());
                        matches.add(match);
                    }
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("query", queryText);
        result.put("count", matches.size());
        result.put("matches", matches);
        if (!parseErrors.isEmpty()) {
            result.put("parseErrors", parseErrors);
        }
        return result;
    }

    private static Map<String, Object> formatFeature(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                                       Map<String, @Nullable Object> arguments) throws IOException {
        SourceInput input = readSourceInput(index, arguments);
        boolean write = optionalBoolean(arguments, "write");
        Path target = null;
        if (write) {
            target = input.path();
            if (target == null) {
                throw new IllegalArgumentException("write=true requires 'path'");
            }
            if (!target.getFileName().toString().endsWith(".feature")) {
                throw new IllegalArgumentException("write=true only accepts a .feature file: " + target);
            }
        }
        GherkinLanguage language = language(index, snapshot, input.path());
        SyntaxTree tree = language.parse(input.text());
        String formatted = language.format(tree);
        boolean changed = !formatted.equals(input.text());
        boolean written = false;
        if (target != null) {
            if (changed) {
                Files.writeString(target, formatted, StandardCharsets.UTF_8);
            }
            written = true;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        if (input.path() != null) {
            result.put("path", index.relativize(input.path()));
        }
        result.put("changed", changed);
        result.put("written", written);
        result.put("text", formatted);
        return result;
    }

    private static Map<String, Object> findStepUsages(WorkspaceIndex index,
                                                      WorkspaceIndex.Snapshot snapshot,
                                                      Map<String, @Nullable Object> arguments) throws IOException {
        String stepId = optionalString(arguments, "stepId");
        String query = optionalString(arguments, "query");
        String scopePath = optionalString(arguments, "path");

        // a step line and the definition that runs it, with the scenarios it runs that way in
        record Group(Map<String, Object> item, List<Map<String, Object>> scenarios) {}

        Map<String, Group> grouped = new LinkedHashMap<>();
        int scenarioCount = 0;
        List<WorkspaceScenarios.Scenario> scenarios = WorkspaceScenarios.of(index, snapshot, scopePath);
        for (WorkspaceScenarios.Usage usage : WorkspaceScenarios.usages(scenarios)) {
            StepType stepType = usage.match().stepType();
            if (stepId != null && !stepType.id().equals(stepId)) {
                continue;
            }
            if (query != null && !matchesAny(query, stepType.id(), stepType.pattern(), usage.step().text())) {
                continue;
            }
            String path = usage.scenario().path();
            Group group = grouped.computeIfAbsent(path + ":" + usage.line() + ":" + stepType.id(), key -> {
                Map<String, Object> created = new LinkedHashMap<>();
                created.put("file", path);
                created.put("line", usage.line());
                created.put("in", usage.step().origin() == ScenarioExplanation.Origin.SCENARIO ? "scenario"
                        : usage.step().origin().name().toLowerCase(Locale.ROOT) + " background");
                created.put("text", usage.step().text());
                created.put("stepId", stepType.id());
                created.put("pattern", stepType.pattern());
                List<Map<String, Object>> inScenarios = new ArrayList<>();
                created.put("scenarios", inScenarios);
                return new Group(created, inScenarios);
            });
            group.scenarios().add(Map.of("name", usage.scenario().explanation().name(), "line", usage.scenario().line()));
            scenarioCount++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", grouped.size());
        result.put("scenarioCount", scenarioCount);
        result.put("usages", grouped.values().stream().map(Group::item).toList());
        return result;
    }

    private static Map<String, Object> findUnusedSteps(WorkspaceIndex index,
                                                       WorkspaceIndex.Snapshot snapshot,
                                                       Map<String, @Nullable Object> arguments) throws IOException {
        String scopePath = optionalString(arguments, "path");
        Set<String> usedIds = new LinkedHashSet<>();
        for (WorkspaceScenarios.Usage usage : WorkspaceScenarios.usages(
                WorkspaceScenarios.of(index, snapshot, scopePath))) {
            usedIds.add(usage.match().stepType().id());
        }
        List<StepType> unused = new ArrayList<>();
        for (StepType step : snapshot.vocabulary().stepTypes()) {
            if (!usedIds.contains(step.id())) {
                unused.add(step);
            }
        }
        Object serialized = Vocabularies.write(GherkinVocabulary.builder().stepTypes(unused).build()).get("stepTypes");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", unused.size());
        result.put("unusedSteps", serialized != null ? serialized : List.of());
        return result;
    }

    private static Map<String, Object> featureOutline(WorkspaceIndex index,
                                                      WorkspaceIndex.Snapshot snapshot,
                                                      Map<String, @Nullable Object> arguments) throws IOException {
        SourceInput input = readSourceInput(index, arguments);
        SyntaxTree tree = language(index, snapshot, input.path()).parse(input.text());
        List<DocumentOutline.Symbol> symbols = DocumentOutline.symbols(tree);
        Map<String, Object> result = new LinkedHashMap<>();
        if (input.path() != null) {
            result.put("path", index.relativize(input.path()));
        }
        result.put("symbols", serializeSymbols(tree, symbols));
        return result;
    }

    private static List<Map<String, Object>> serializeSymbols(SyntaxTree tree, List<DocumentOutline.Symbol> symbols) {
        List<Map<String, Object>> serialized = new ArrayList<>(symbols.size());
        int maxOffset = tree.text().length();
        for (DocumentOutline.Symbol symbol : symbols) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", symbol.kind().name());
            item.put("keyword", symbol.keyword());
            item.put("name", symbol.name());
            item.put("line", tree.line(Math.min(symbol.offset(), maxOffset)));
            item.put("endLine", tree.line(Math.min(symbol.end(), maxOffset)));
            item.put("children", serializeSymbols(tree, symbol.children()));
            serialized.add(item);
        }
        return serialized;
    }

    private static Map<String, Object> renameTag(WorkspaceIndex index,
                                                 WorkspaceIndex.Snapshot snapshot,
                                                 Map<String, @Nullable Object> arguments) throws IOException {
        String oldName = optionalString(arguments, "oldName");
        if (oldName == null) {
            throw new IllegalArgumentException("Missing required argument: oldName");
        }
        String newName = optionalString(arguments, "newName");
        String oldAttribute = optionalString(arguments, "oldAttribute");
        String newAttribute = optionalString(arguments, "newAttribute");
        if ((oldAttribute == null) != (newAttribute == null)) {
            throw new IllegalArgumentException("Provide both 'oldAttribute' and 'newAttribute', or neither");
        }
        boolean renameAttr = oldAttribute != null;
        if (!renameAttr && newName == null) {
            throw new IllegalArgumentException("Missing required argument: newName");
        }
        String scopePath = optionalString(arguments, "path");
        boolean write = optionalBoolean(arguments, "write");

        List<Path> files = index.discoverFeatureFiles(scopePath);
        List<Map<String, Object>> changes = new ArrayList<>();
        int totalEdits = 0;

        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            SyntaxTree tree = language(index, snapshot, file).parse(text);
            List<TextEdit> edits = renameAttr
                    ? TagRenames.renameAttribute(tree, oldName, Objects.requireNonNull(oldAttribute),
                            Objects.requireNonNull(newAttribute))
                    : TagRenames.renameTag(tree, oldName, Objects.requireNonNull(newName));
            if (edits.isEmpty()) {
                continue;
            }
            totalEdits += edits.size();
            if (write) {
                String updated = TextEdit.apply(text, edits);
                Files.writeString(file, updated, StandardCharsets.UTF_8);
            }
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("file", index.relativize(file));
            change.put("editCount", edits.size());
            change.put("edits", serializeEdits(tree, edits));
            changes.add(change);
        }

        if (write && !changes.isEmpty()) {
            index.markDirty();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("filesChanged", changes.size());
        result.put("editCount", totalEdits);
        result.put("written", write && !changes.isEmpty());
        result.put("changes", changes);
        return result;
    }

    private static Map<String, Object> runScenarios(WorkspaceIndex index, Map<String, @Nullable Object> arguments) {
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
                attempt.published().stream().map(McpTools::withoutBytes).toList())).toList();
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

    private static List<Map<String, Object>> serializeEdits(SyntaxTree tree, List<TextEdit> edits) {
        List<Map<String, Object>> items = new ArrayList<>(edits.size());
        int maxOffset = tree.text().length();
        for (TextEdit edit : edits) {
            int clamped = Math.min(edit.offset(), maxOffset);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("line", tree.line(clamped));
            item.put("column", tree.column(clamped));
            item.put("offset", edit.offset());
            item.put("end", edit.end());
            item.put("replacement", edit.replacement());
            items.add(item);
        }
        return items;
    }

    /** The language {@code file} is read with: the steps and parameter types that apply to its directory. */
    private static GherkinLanguage language(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                            @Nullable Path file) {
        return snapshot.language(file == null ? null : index.relativize(file));
    }

    private static SourceInput readSourceInput(WorkspaceIndex index, Map<String, @Nullable Object> arguments)
            throws IOException {
        String pathText = optionalString(arguments, "path");
        Object rawContent = arguments.get("content");
        String content = rawContent instanceof String str ? str : null;
        if (rawContent != null && content == null) {
            throw new IllegalArgumentException("Argument 'content' must be a string");
        }
        Path resolved = pathText != null ? index.resolveWorkspacePath(pathText) : null;
        if (content != null) {
            return new SourceInput(resolved, content);
        }
        if (resolved == null) {
            throw new IllegalArgumentException("Provide either 'path' or 'content'");
        }
        if (!resolved.getFileName().toString().endsWith(".feature")) {
            throw new IllegalArgumentException("Not a .feature file: " + pathText);
        }
        if (!Files.isRegularFile(resolved)) {
            throw new IllegalArgumentException("File does not exist: " + pathText);
        }
        return new SourceInput(resolved, Files.readString(resolved, StandardCharsets.UTF_8));
    }

    private static StepType.Kind parseStepKind(String raw) {
        try {
            return StepType.Kind.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown step kind '" + raw + "'; expected GIVEN, WHEN, THEN, or ANY", e);
        }
    }

    private static @Nullable String optionalString(Map<String, @Nullable Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("Argument '" + key + "' must be a string");
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean optionalBoolean(Map<String, @Nullable Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null) {
            return false;
        }
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException("Argument '" + key + "' must be a boolean");
        }
        return flag;
    }

    private static boolean matchesAny(String query, String... candidates) {
        for (String candidate : candidates) {
            if (containsIgnoreCase(candidate, query)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsIgnoreCase(String text, String query) {
        return text.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    private static Map<String, Object> problemMap(VocabularyProblem problem) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", problem.code().name());
        map.put("path", problem.path());
        map.put("message", problem.message());
        return map;
    }

    /** The {@code changes} argument of {@value #TOOL_AFFECTED_SCENARIOS}: files, each with its changed lines. */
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

    private record SourceInput(@Nullable Path path, String text) {}

    /** Raised when a client invokes an unregistered MCP tool name. */
    static final class UnknownToolException extends IllegalArgumentException {

        @Serial
        private static final long serialVersionUID = 1L;

        UnknownToolException(String name) {
            super("Unknown tool: " + name);
        }
    }

    static String serialize(Map<String, Object> data) {
        return JsonCodec.toJson(data);
    }
}
