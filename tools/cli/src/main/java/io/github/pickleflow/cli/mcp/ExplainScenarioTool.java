package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.ProducerBindings;
import io.github.pickleflow.cli.workspace.ProducerReport;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.DocumentOutline;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.ScenarioExplanation;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.interchange.bindings.Bindings;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.github.pickleflow.cli.mcp.DefinitionDetails.definitions;
import static io.github.pickleflow.cli.mcp.DefinitionDetails.producerDiagnostic;
import static io.github.pickleflow.cli.mcp.ToolArguments.SourceInput;
import static io.github.pickleflow.cli.mcp.ToolArguments.language;
import static io.github.pickleflow.cli.mcp.ToolArguments.optionalString;
import static io.github.pickleflow.cli.mcp.ToolArguments.readSourceInput;

/** The tool that explains one scenario as it runs. */
final class ExplainScenarioTool {

    private ExplainScenarioTool() {}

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
    static Map<String, Object> explainScenario(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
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
}
