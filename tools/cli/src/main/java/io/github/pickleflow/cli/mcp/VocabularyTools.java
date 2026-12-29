package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.ProducerReport;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.github.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.interchange.catalog.CodeCatalog;
import io.github.pickleflow.interchange.catalog.CodeCatalogs;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.github.pickleflow.cli.mcp.McpTools.freshness;
import static io.github.pickleflow.cli.mcp.ToolArguments.containsIgnoreCase;
import static io.github.pickleflow.cli.mcp.ToolArguments.matchesAny;
import static io.github.pickleflow.cli.mcp.ToolArguments.optionalString;
import static io.github.pickleflow.cli.mcp.ToolArguments.parseStepKind;

/**
 * The tools that answer from the vocabulary and the code catalogs: what steps, tags and parameter types there are,
 * what codes mean, and what producers reported.
 */
final class VocabularyTools {

    private VocabularyTools() {}

    /** The codes of the loaded catalogs, as their catalogs write them, filtered by code, owner and text. */
    static Map<String, Object> problemCodes(WorkspaceIndex.Snapshot snapshot,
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
    static Map<String, Object> producerDiagnostics(WorkspaceIndex.Snapshot snapshot,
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

    static Map<String, Object> vocabularySummary(WorkspaceIndex.Snapshot snapshot, WorkspaceIndex index) {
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
        result.put("problems", snapshot.problems().stream().map(VocabularyTools::problemMap).toList());
        result.put("freshness", freshness(index.freshness()));
        return result;
    }

    static Map<String, Object> refreshVocabulary(WorkspaceIndex index,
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

    static Map<String, Object> searchSteps(WorkspaceIndex.Snapshot snapshot,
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

    static Map<String, Object> listTags(WorkspaceIndex.Snapshot snapshot,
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

    static Map<String, Object> listParameterTypes(WorkspaceIndex.Snapshot snapshot,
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

    private static Map<String, Object> problemMap(VocabularyProblem problem) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", problem.code().name());
        map.put("path", problem.path());
        map.put("message", problem.message());
        return map;
    }
}
