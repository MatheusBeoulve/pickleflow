package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.pickleflow.gherkin.model.query.QueryTarget;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.syntax.tag.TagNodes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What one scenario is when it runs: the tags it has, its own and those it inherits; the steps it runs, its
 * Backgrounds' first, each with the step definition that runs it where this scenario runs, or the problems that leave
 * it without one; its Examples; and its problems. A Background step is resolved for this scenario alone, so a step a
 * definition's filter narrows away from another scenario is told of only where it is.
 *
 * @param feature     the feature's name
 * @param rule        the rule's name; empty outside a rule
 * @param keyword     the scenario's keyword, as written
 * @param outline     whether it is a Scenario Outline
 * @param name        its name
 * @param offset      where its keyword is
 * @param end         where it ends
 * @param tags        the tags it has, the inherited ones first
 * @param steps       the steps it runs, in order
 * @param examples    its Examples, for an outline
 * @param diagnostics its problems, its steps' included, in text order
 * @param targets     it, its rule and its feature, as queries see them
 * @since 0.1.0
 */
public record ScenarioExplanation(String feature, String rule, String keyword, boolean outline, String name,
                                  int offset, int end, List<Tag> tags, List<Step> steps, List<Examples> examples,
                                  List<Diagnostic> diagnostics, Targets targets) {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public ScenarioExplanation {
        Objects.requireNonNull(feature, "feature");
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(keyword, "keyword");
        Objects.requireNonNull(name, "name");
        tags = List.copyOf(tags);
        steps = List.copyOf(steps);
        examples = List.copyOf(examples);
        diagnostics = List.copyOf(diagnostics);
        Objects.requireNonNull(targets, "targets");
    }

    /**
     * The scenario and what encloses it as queries see them, for telling which filters select it at each level.
     *
     * @param feature  its feature, with the feature's tags
     * @param rule     its rule, with the feature's tags and the rule's; {@code null} outside a rule
     * @param scenario the scenario with all the tags in effect on it: one target, or one per Examples of an outline
     */
    public record Targets(QueryTarget feature, @Nullable QueryTarget rule, List<QueryTarget> scenario) {

        /**
         * @throws NullPointerException if the feature is {@code null}
         */
        public Targets {
            Objects.requireNonNull(feature, "feature");
            scenario = List.copyOf(scenario);
        }
    }

    /** What a tag or step belongs to. */
    public enum Origin {
        /** The feature, or its Background. */
        FEATURE,
        /** The rule, or its Background. */
        RULE,
        /** The scenario. */
        SCENARIO,
        /** One of its Examples. */
        EXAMPLES
    }

    /**
     * A tag.
     *
     * @param text          the tag as written
     * @param origin        what it is on
     * @param offset        where it starts
     * @param end           where it ends
     * @param runtimeValues its attribute values only a run knows, which no check before a run read
     */
    public record Tag(String text, Origin origin, int offset, int end, List<RuntimeValue> runtimeValues) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Tag {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(origin, "origin");
            runtimeValues = List.copyOf(runtimeValues);
        }
    }

    /**
     * An attribute value holding a placeholder or an expression, which a run resolves: checked as written before a
     * run, its value is known only then.
     *
     * @param attribute the attribute
     * @param value     the value as written
     * @param kind      a placeholder or an expression
     * @param body      what is between its delimiters, such as {@code retries:3} for {@code ${retries:3}}
     */
    public record RuntimeValue(String attribute, String value, ValueSpan.Kind kind, String body) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public RuntimeValue {
            Objects.requireNonNull(attribute, "attribute");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(body, "body");
        }
    }

    /**
     * A step the scenario runs.
     *
     * @param origin      the Background of the feature or rule it is in, or the scenario
     * @param keyword     its keyword, as written
     * @param text        its text
     * @param argument    what follows it: {@code none}, {@code table} or {@code docString}
     * @param offset      where it starts
     * @param end         where it ends
     * @param match       the step definition that runs it here; {@code null} when none does
     * @param diagnostics its problems here
     */
    public record Step(Origin origin, String keyword, String text, String argument, int offset, int end,
                       StepMatcher.@Nullable Match match, List<Diagnostic> diagnostics) {

        /**
         * @throws NullPointerException if a component but the match is {@code null}
         */
        public Step {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(keyword, "keyword");
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(argument, "argument");
            diagnostics = List.copyOf(diagnostics);
        }
    }

    /**
     * An Examples of an outline.
     *
     * @param name    its name
     * @param offset  where its keyword is
     * @param end     where it ends
     * @param tags    its own tags
     * @param columns its table's header
     * @param rows    its table's rows, the header left out
     */
    public record Examples(String name, int offset, int end, List<Tag> tags, List<String> columns, List<Row> rows) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Examples {
            Objects.requireNonNull(name, "name");
            tags = List.copyOf(tags);
            columns = List.copyOf(columns);
            rows = List.copyOf(rows);
        }
    }

    /**
     * A row of an Examples table.
     *
     * @param offset where it starts
     * @param values its cells
     */
    public record Row(int offset, List<String> values) {

        /**
         * @throws NullPointerException if the values are {@code null}
         */
        public Row {
            values = List.copyOf(values);
        }
    }

    /** The explanation of the scenario at {@code offset}, as {@link GherkinLanguage#explainScenario} gives it. */
    static Optional<ScenarioExplanation> at(GherkinLanguage language, SyntaxTree tree, int offset) {
        SyntaxNode featureNode = null;
        SyntaxNode ruleNode = null;
        SyntaxNode scenarioNode = null;
        for (SyntaxNode node : tree.nodesAt(offset)) {
            switch (node.kind()) {
                case FEATURE -> featureNode = node;
                case RULE -> ruleNode = node;
                case SCENARIO -> scenarioNode = node;
                default -> {
                    // the scenario is found by its enclosing nodes
                }
            }
        }
        if (featureNode == null || scenarioNode == null) {
            return Optional.empty();
        }
        Feature feature = StepAnalysis.buildFeature(tree, featureNode);
        Rule rule = ruleNode == null ? null : StepAnalysis.buildRule(tree, ruleNode);
        List<QueryTarget> targets = StepAnalysis.scenarioTargets(tree, feature, rule, scenarioNode);

        ValueSyntax values = language.valueSyntax();
        List<Tag> tags = new ArrayList<>(tags(tree, featureNode, Origin.FEATURE, values));
        if (ruleNode != null) {
            tags.addAll(tags(tree, ruleNode, Origin.RULE, values));
        }
        tags.addAll(tags(tree, scenarioNode, Origin.SCENARIO, values));

        List<Step> steps = new ArrayList<>();
        steps(language, tree, featureNode.node(NodeKind.BACKGROUND), Origin.FEATURE, targets, steps);
        if (ruleNode != null) {
            steps(language, tree, ruleNode.node(NodeKind.BACKGROUND), Origin.RULE, targets, steps);
        }
        steps(language, tree, scenarioNode, Origin.SCENARIO, targets, steps);

        List<Examples> examples = new ArrayList<>();
        for (SyntaxNode examplesNode : scenarioNode.nodes(NodeKind.EXAMPLES)) {
            examples.add(examples(tree, examplesNode, values));
        }

        // its own problems but its steps', which are those where it runs, as the steps have them
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (Diagnostic diagnostic : language.diagnostics(tree)) {
            if (diagnostic.problem().group() != Problem.Group.STEP && diagnostic.offset() >= scenarioNode.offset()
                    && diagnostic.offset() < scenarioNode.end()) {
                diagnostics.add(diagnostic);
            }
        }
        for (Step step : steps) {
            diagnostics.addAll(step.diagnostics());
        }
        diagnostics.sort(Comparator.comparingInt(Diagnostic::offset));

        SyntaxToken keyword = scenarioNode.keyword();
        return Optional.of(new ScenarioExplanation(name(featureNode), ruleNode == null ? "" : name(ruleNode),
                keyword == null ? "" : keyword.text().strip(), ScenarioOutlines.isOutline(scenarioNode),
                name(scenarioNode), keywordOffset(scenarioNode), scenarioNode.end(), tags, steps, examples,
                diagnostics, new Targets(ModelQueryTarget.of(feature),
                rule == null ? null : new QuerySelections.RuleTarget(feature, rule), targets)));
    }

    private static void steps(GherkinLanguage language, SyntaxTree tree, @Nullable SyntaxNode container,
                              Origin origin, List<QueryTarget> targets, List<Step> steps) {
        if (container == null) {
            return;
        }
        StepAnalysis analysis = StepAnalysis.of(language.stepMatcher(), tree, container, targets);
        for (SyntaxNode stepNode : container.nodes(NodeKind.STEP)) {
            SyntaxToken text = stepNode.token(TokenKind.STEP_TEXT);
            SyntaxToken keyword = stepNode.keyword();
            List<Diagnostic> diagnostics = new ArrayList<>();
            for (Diagnostic diagnostic : analysis.diagnostics()) {
                if (diagnostic.offset() >= stepNode.offset() && diagnostic.offset() < stepNode.end()) {
                    diagnostics.add(diagnostic);
                }
            }
            String argument = stepNode.node(NodeKind.DATA_TABLE) != null ? "table"
                    : stepNode.node(NodeKind.DOC_STRING) != null ? "docString" : "none";
            steps.add(new Step(origin, keyword == null ? "" : keyword.text().strip(),
                    text == null ? "" : text.text(), argument, stepNode.offset(), stepNode.end(),
                    analysis.matchesByStep().get(stepNode), diagnostics));
        }
    }

    private static Examples examples(SyntaxTree tree, SyntaxNode examplesNode, ValueSyntax values) {
        List<String> columns = List.of();
        List<Row> rows = new ArrayList<>();
        SyntaxNode table = examplesNode.node(NodeKind.DATA_TABLE);
        if (table != null) {
            boolean header = true;
            for (SyntaxNode row : table.nodes(NodeKind.ROW)) {
                if (header) {
                    columns = TableCells.of(tree, row);
                    header = false;
                } else {
                    rows.add(new Row(row.offset(), TableCells.of(tree, row)));
                }
            }
        }
        return new Examples(name(examplesNode), keywordOffset(examplesNode), examplesNode.end(),
                tags(tree, examplesNode, Origin.EXAMPLES, values), columns, rows);
    }

    private static List<Tag> tags(SyntaxTree tree, SyntaxNode node, Origin origin, ValueSyntax values) {
        List<Tag> tags = new ArrayList<>();
        for (SyntaxNode block : node.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tag : block.nodes(NodeKind.TAG)) {
                tags.add(new Tag(tree.text().subSequence(tag.offset(), tag.end()).toString(), origin,
                        tag.offset(), tag.end(), runtimeValues(tree, tag, values)));
            }
        }
        return tags;
    }

    /** The attribute values of {@code tag} holding a closed placeholder or expression, each span once. */
    private static List<RuntimeValue> runtimeValues(SyntaxTree tree, SyntaxNode tag, ValueSyntax values) {
        if (TagNodes.hasError(tag)) {
            return List.of();
        }
        io.pickleflow.gherkin.model.Tag parsed;
        try {
            parsed = TagNodes.tag(tree, tag);
        } catch (RuntimeException e) {
            // a malformed literal is a syntax problem, told of as one
            return List.of();
        }
        List<RuntimeValue> found = new ArrayList<>();
        parsed.attributes().forEach((attribute, value) -> collect(attribute, value, values, found));
        return found;
    }

    private static void collect(String attribute, @Nullable Object value, ValueSyntax values,
                                List<RuntimeValue> found) {
        if (value instanceof String text) {
            for (ValueSpan span : values.find(text)) {
                if (span.closed()) {
                    found.add(new RuntimeValue(attribute, text, span.kind(), span.body()));
                }
            }
        } else if (value instanceof List<?> items) {
            for (Object item : items) {
                collect(attribute, item, values, found);
            }
        } else if (value instanceof Map<?, ?> fields) {
            for (Object field : fields.values()) {
                collect(attribute, field, values, found);
            }
        }
    }

    private static int keywordOffset(SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        return keyword == null ? node.offset() : keyword.offset();
    }

    private static String name(SyntaxNode node) {
        SyntaxToken token = node.token(TokenKind.NAME);
        return token == null ? "" : token.text().strip();
    }
}
