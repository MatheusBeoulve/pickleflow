package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.api.GherkinSyntaxException;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QueryExpressions;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.parser.GherkinParser;
import io.github.pickleflow.gherkin.syntax.ScenarioExplanation;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.tag.TagSyntax;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.github.pickleflow.cli.mcp.ToolArguments.language;
import static io.github.pickleflow.cli.mcp.ToolArguments.matchesAny;
import static io.github.pickleflow.cli.mcp.ToolArguments.optionalString;

/**
 * The tools that find scenarios across the workspace: by query, by the step definitions they use, and the definitions
 * none uses.
 */
final class ScenarioTools {

    private ScenarioTools() {}

    static Map<String, Object> queryScenarios(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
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

    static Map<String, Object> findStepUsages(WorkspaceIndex index,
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

    static Map<String, Object> findUnusedSteps(WorkspaceIndex index,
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
}
