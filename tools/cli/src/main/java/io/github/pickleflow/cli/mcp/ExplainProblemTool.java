package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.ProducerReport;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.gherkin.syntax.QuickFixes;
import io.github.pickleflow.gherkin.syntax.ScenarioExplanation;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.interchange.catalog.CodeCatalogs;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.pickleflow.cli.mcp.DefinitionDetails.definitions;
import static io.github.pickleflow.cli.mcp.FeatureTools.serializeQuickFixes;
import static io.github.pickleflow.cli.mcp.FeatureTools.serializeSkeleton;
import static io.github.pickleflow.cli.mcp.ToolArguments.SourceInput;
import static io.github.pickleflow.cli.mcp.ToolArguments.language;
import static io.github.pickleflow.cli.mcp.ToolArguments.optionalString;
import static io.github.pickleflow.cli.mcp.ToolArguments.readSourceInput;

/** The tool that explains the problems at a line of a feature or of a producer's source. */
final class ExplainProblemTool {

    private ExplainProblemTool() {}

    /**
     * The problems at a line: a feature's, a step's resolved for each scenario it runs in, and producers'; each
     * explained by its code's catalog, with its fixes and the definitions it names.
     */
    static Map<String, Object> explainProblem(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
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
}
