package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.ProducerReport;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Step definitions as the explain tools give them: what each is, where it is declared, and what producers reported
 * there.
 */
final class DefinitionDetails {

    private DefinitionDetails() {}

    /**
     * The step definitions of {@code ids}: kind, pattern, filter, source, and the diagnostics producers reported in
     * their source, from the line it is declared at to the next definition declared in the same file.
     */
    static List<Map<String, Object>> definitions(WorkspaceIndex.Snapshot snapshot, Set<String> ids) {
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

    static Map<String, Object> producerDiagnostic(ProducerReport report,
                                                          DiagnosticReport.Diagnostic diagnostic) {
        Map<String, Object> item = new LinkedHashMap<>(DiagnosticReports.write(diagnostic));
        item.put("producer", report.producer());
        item.put("freshness", report.freshness().name());
        return item;
    }
}
