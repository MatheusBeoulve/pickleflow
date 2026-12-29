package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.JsonCodec;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.Serial;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
        return ToolDefinitions.definitions();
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

    static Map<String, Object> freshness(WorkspaceIndex.Freshness freshness) {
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
            case TOOL_VOCABULARY_SUMMARY -> VocabularyTools.vocabularySummary(index.snapshot(), index);
            case TOOL_REFRESH_VOCABULARY -> VocabularyTools.refreshVocabulary(index, arguments);
            case TOOL_SEARCH_STEPS -> VocabularyTools.searchSteps(index.snapshot(), arguments);
            case TOOL_LIST_TAGS -> VocabularyTools.listTags(index.snapshot(), arguments);
            case TOOL_LIST_PARAMETER_TYPES -> VocabularyTools.listParameterTypes(index.snapshot(), arguments);
            case TOOL_VALIDATE_FEATURE -> FeatureTools.validateFeature(index, index.snapshot(), arguments);
            case TOOL_QUERY_SCENARIOS -> ScenarioTools.queryScenarios(index, index.snapshot(), arguments);
            case TOOL_FORMAT_FEATURE -> FeatureTools.formatFeature(index, index.snapshot(), arguments);
            case TOOL_FIND_STEP_USAGES -> ScenarioTools.findStepUsages(index, index.snapshot(), arguments);
            case TOOL_FIND_UNUSED_STEPS -> ScenarioTools.findUnusedSteps(index, index.snapshot(), arguments);
            case TOOL_AFFECTED_SCENARIOS -> AffectedScenarios.call(index, index.snapshot(), arguments);
            case TOOL_FEATURE_OUTLINE -> FeatureTools.featureOutline(index, index.snapshot(), arguments);
            case TOOL_RENAME_TAG -> FeatureTools.renameTag(index, index.snapshot(), arguments);
            case TOOL_RUN_SCENARIOS -> RunTool.runScenarios(index, arguments);
            case TOOL_PRODUCER_DIAGNOSTICS -> VocabularyTools.producerDiagnostics(index.snapshot(), arguments);
            case TOOL_PROBLEM_CODES -> VocabularyTools.problemCodes(index.snapshot(), arguments);
            case TOOL_EXPLAIN_SCENARIO -> ExplainScenarioTool.explainScenario(index, index.snapshot(), arguments);
            case TOOL_EXPLAIN_PROBLEM -> ExplainProblemTool.explainProblem(index, index.snapshot(), arguments);
            default -> throw new UnknownToolException(name);
        };
    }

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
