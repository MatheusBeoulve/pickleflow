package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.ScenarioExplanation;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The workspace's scenarios as they run, each resolved as {@code pickleflow_explain_scenario} resolves it: a
 * Background step is matched for each scenario it runs in, so where a definition's filter selects it for some
 * scenarios and not others, each scenario has the definition that runs it there.
 */
final class WorkspaceScenarios {

    private WorkspaceScenarios() {}

    /**
     * Lines of a file, 1-based and inclusive.
     *
     * @param start the first
     * @param end   the last
     */
    record Lines(int start, int end) {

        /**
         * @param line a line
         * @return whether it is one of these
         */
        boolean contains(int line) {
            return line >= start && line <= end;
        }

        /**
         * @param other lines
         * @return whether any line is both
         */
        boolean overlaps(Lines other) {
            return other.start <= end && other.end >= start;
        }

        private static Lines of(SyntaxTree tree, SyntaxNode node) {
            return new Lines(tree.line(node.offset()), tree.line(Math.max(node.offset(), node.end() - 1)));
        }
    }

    /**
     * A scenario of a workspace feature file.
     *
     * @param file        the file
     * @param path        the file, relative to the workspace root
     * @param tree        the file, parsed
     * @param explanation the scenario as it runs
     * @param lines       its lines, its tags' and Examples' included
     * @param rule        its rule's lines, the rule's tags' included; {@code null} outside a rule
     * @param feature     its feature's lines, the feature's tags' included
     */
    record Scenario(Path file, String path, SyntaxTree tree, ScenarioExplanation explanation, Lines lines,
                    @Nullable Lines rule, Lines feature) {

        /**
         * @return the line of its keyword
         */
        int line() {
            return tree.line(explanation.offset());
        }
    }

    /**
     * A step of a scenario and the definition that runs it there.
     *
     * @param scenario the scenario
     * @param step     the step, which may be its Background's
     * @param match    the definition matched, with the values it captures
     */
    record Usage(Scenario scenario, ScenarioExplanation.Step step, StepMatcher.Match match) {

        /**
         * @return the step's line
         */
        int line() {
            return scenario.tree().line(step.offset());
        }
    }

    /**
     * @param index     the workspace
     * @param snapshot  the workspace as read, with the language each feature is read in
     * @param scopePath a feature file or directory, relative to the workspace root; {@code null} for every feature
     * @return its scenarios, in file and text order
     * @throws IOException if a feature file cannot be read
     */
    static List<Scenario> of(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot, @Nullable String scopePath)
            throws IOException {
        List<Scenario> scenarios = new ArrayList<>();
        for (Path file : index.discoverFeatureFiles(scopePath)) {
            String path = index.relativize(file);
            GherkinLanguage language = snapshot.language(path);
            SyntaxTree tree = language.parse(Files.readString(file, StandardCharsets.UTF_8));
            for (SyntaxNode feature : tree.root().nodes(NodeKind.FEATURE)) {
                Lines featureLines = Lines.of(tree, feature);
                for (SyntaxNode child : feature.nodes()) {
                    if (child.kind() == NodeKind.SCENARIO) {
                        add(scenarios, language, file, path, tree, child, null, featureLines);
                    } else if (child.kind() == NodeKind.RULE) {
                        Lines ruleLines = Lines.of(tree, child);
                        for (SyntaxNode scenario : child.nodes(NodeKind.SCENARIO)) {
                            add(scenarios, language, file, path, tree, scenario, ruleLines, featureLines);
                        }
                    }
                }
            }
        }
        return scenarios;
    }

    private static void add(List<Scenario> scenarios, GherkinLanguage language, Path file, String path,
                            SyntaxTree tree, SyntaxNode node, @Nullable Lines rule, Lines feature) {
        SyntaxToken keyword = node.keyword();
        int at = keyword != null ? keyword.offset() : node.offset();
        language.explainScenario(tree, at).ifPresent(explanation -> scenarios.add(
                new Scenario(file, path, tree, explanation, Lines.of(tree, node), rule, feature)));
    }

    /**
     * @param scenarios scenarios
     * @return the steps they run that a definition runs, a Background step once for each scenario it runs in
     */
    static List<Usage> usages(List<Scenario> scenarios) {
        List<Usage> usages = new ArrayList<>();
        for (Scenario scenario : scenarios) {
            for (ScenarioExplanation.Step step : scenario.explanation().steps()) {
                StepMatcher.Match match = step.match();
                if (match != null) {
                    usages.add(new Usage(scenario, step, Objects.requireNonNull(match)));
                }
            }
        }
        return usages;
    }
}
