package io.pickleflow.cli.mcp;

import io.pickleflow.cli.workspace.JsonCodec;
import io.pickleflow.cli.workspace.ProducerReport;
import io.pickleflow.cli.workspace.WorkspaceIndex;
import io.pickleflow.gherkin.api.GherkinSyntaxException;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.query.QueryExpressions;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.pickleflow.gherkin.parser.GherkinParser;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.Problem;
import io.pickleflow.gherkin.syntax.QuickFixes;
import io.pickleflow.gherkin.syntax.StepSnippets;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxToken;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TagRenames;
import io.pickleflow.gherkin.syntax.TextEdit;
import io.pickleflow.gherkin.syntax.TokenKind;
import io.pickleflow.gherkin.syntax.interchange.InterchangeDiagnostics;
import io.pickleflow.gherkin.tag.TagSyntax;
import io.pickleflow.interchange.catalog.CodeCatalog;
import io.pickleflow.interchange.catalog.CodeCatalogs;
import io.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.Serial;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
    static final String TOOL_FIND_UNUSED_STEPS = "pickleflow_find_unused_steps";
    static final String TOOL_FEATURE_OUTLINE = "pickleflow_feature_outline";
    static final String TOOL_RENAME_TAG = "pickleflow_rename_tag";
    static final String TOOL_RUN_SCENARIOS = "pickleflow_run_scenarios";
    static final String TOOL_PRODUCER_DIAGNOSTICS = "pickleflow_producer_diagnostics";
    static final String TOOL_PROBLEM_CODES = "pickleflow_problem_codes";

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
                        "Finds where step definitions are used across workspace .feature files.",
                        schema(Map.of(
                                "stepId", prop("string", "Optional exact StepType id to match."),
                                "query", prop("string", "Optional substring filter over matched step id or pattern."),
                                "path", prop("string", "Optional file or directory relative to the workspace root.")
                        ), List.of())),
                tool(TOOL_FIND_UNUSED_STEPS,
                        "Lists step definitions in the workspace vocabulary that are not matched by any .feature step.",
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
                        "Executes a configured runner command template from pickleflow.json.",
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
            case TOOL_FEATURE_OUTLINE -> featureOutline(index, index.snapshot(), arguments);
            case TOOL_RENAME_TAG -> renameTag(index, index.snapshot(), arguments);
            case TOOL_RUN_SCENARIOS -> runScenarios(index, arguments);
            case TOOL_PRODUCER_DIAGNOSTICS -> producerDiagnostics(index.snapshot(), arguments);
            case TOOL_PROBLEM_CODES -> problemCodes(index.snapshot(), arguments);
            default -> throw new UnknownToolException(name);
        };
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
        counts.put("variables", vocabulary.variables().size());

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
        GherkinLanguage language = snapshot.language();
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
        entry.put("methodName", skeleton.methodName());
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
        GherkinLanguage language = snapshot.language();

        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            SyntaxTree tree = language.parse(text);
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
        SyntaxTree tree = snapshot.language().parse(input.text());
        String formatted = snapshot.language().format(tree);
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

        List<StepUsage> usages = collectMatchedSteps(index, snapshot, scopePath);
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (StepUsage usage : usages) {
            if (stepId != null && !usage.stepType().id().equals(stepId)) {
                continue;
            }
            if (query != null && !matchesAny(query, usage.stepType().id(), usage.stepType().pattern(), usage.text())) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("file", index.relativize(usage.file()));
            item.put("line", usage.line());
            item.put("text", usage.text());
            item.put("stepId", usage.stepType().id());
            item.put("pattern", usage.stepType().pattern());
            filtered.add(item);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("count", filtered.size());
        result.put("usages", filtered);
        return result;
    }

    private static Map<String, Object> findUnusedSteps(WorkspaceIndex index,
                                                       WorkspaceIndex.Snapshot snapshot,
                                                       Map<String, @Nullable Object> arguments) throws IOException {
        String scopePath = optionalString(arguments, "path");
        Set<String> usedIds = new LinkedHashSet<>();
        for (StepUsage usage : collectMatchedSteps(index, snapshot, scopePath)) {
            usedIds.add(usage.stepType().id());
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
        SyntaxTree tree = snapshot.language().parse(input.text());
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

        GherkinLanguage language = snapshot.language();
        List<Path> files = index.discoverFeatureFiles(scopePath);
        List<Map<String, Object>> changes = new ArrayList<>();
        int totalEdits = 0;

        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            SyntaxTree tree = language.parse(text);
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
        payload.put("passed", result.exitCode() == 0);
        payload.put("output", result.output());
        return payload;
    }

    private static List<StepUsage> collectMatchedSteps(WorkspaceIndex index,
                                                         WorkspaceIndex.Snapshot snapshot,
                                                         @Nullable String scopePath) throws IOException {
        GherkinLanguage language = snapshot.language();
        List<Path> files = index.discoverFeatureFiles(scopePath);
        List<StepUsage> usages = new ArrayList<>();
        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            SyntaxTree tree = language.parse(text);
            List<SyntaxNode> stepNodes = new ArrayList<>();
            collectStepNodes(tree.root(), stepNodes);
            for (SyntaxNode stepNode : stepNodes) {
                SyntaxToken stepText = stepNode.token(TokenKind.STEP_TEXT);
                int offset = stepText != null ? stepText.offset() : stepNode.offset();
                Optional<StepMatcher.Match> match = language.matchedStepAt(tree, offset);
                match.ifPresent(found -> usages.add(new StepUsage(
                        file,
                        tree.line(stepNode.offset()),
                        stepText != null ? stepText.text() : "",
                        found.stepType())));
            }
        }
        return usages;
    }

    private static void collectStepNodes(SyntaxNode node, List<SyntaxNode> sink) {
        if (node.kind() == NodeKind.STEP) {
            sink.add(node);
            return;
        }
        for (SyntaxNode inner : node.nodes()) {
            collectStepNodes(inner, sink);
        }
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

    private record StepUsage(Path file, int line, String text, StepType stepType) {}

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
