package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Whether a query expression, such as the filter of glue wrapping some nodes, selects a feature, rule or scenario of a
 * document, as a run evaluates it against that node: a feature by its own tags, a rule by its feature's and its own,
 * and a scenario by those of its feature, rule, itself and, for an outline, any one of its Examples, each of whose rows
 * is a scenario of its own.
 *
 * @since 0.1.0
 */
public final class QuerySelections {

    private QuerySelections() {}

    /**
     * @param tree  a parsed document
     * @param node  a {@link NodeKind#FEATURE}, {@link NodeKind#RULE} or {@link NodeKind#SCENARIO} node of
     *              {@code tree}
     * @param where a query expression, {@code ""} for one selecting every node
     * @return whether {@code where} selects {@code node}; {@code false} for another kind of node, or an expression
     *         that does not parse, which selects nothing
     */
    public static boolean selects(SyntaxTree tree, SyntaxNode node, String where) {
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(node, "node");
        QueryExpression query = compile(Objects.requireNonNull(where, "where"));
        return query != null && selects(tree, node, query);
    }

    /**
     * @param tree  a parsed document
     * @param kind  {@link NodeKind#FEATURE}, {@link NodeKind#RULE} or {@link NodeKind#SCENARIO}
     * @param where a query expression, {@code ""} for one selecting every node
     * @return the nodes of {@code kind} that {@code where} selects, in text order, its expression parsed once; none
     *         for another kind, or an expression that does not parse
     */
    public static List<SyntaxNode> selected(SyntaxTree tree, NodeKind kind, String where) {
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(kind, "kind");
        QueryExpression query = compile(Objects.requireNonNull(where, "where"));
        List<SyntaxNode> selected = new ArrayList<>();
        if (query != null) {
            collect(tree, tree.root(), kind, query, selected);
        }
        return selected;
    }

    private static void collect(SyntaxTree tree, SyntaxNode node, NodeKind kind, QueryExpression query,
                                List<SyntaxNode> out) {
        for (SyntaxNode child : node.nodes()) {
            if (child.kind() == kind && selects(tree, child, query)) {
                out.add(child);
            }
            if (child.kind() == NodeKind.FILE || child.kind() == NodeKind.FEATURE || child.kind() == NodeKind.RULE) {
                collect(tree, child, kind, query, out);
            }
        }
    }

    /** @return {@code where} parsed, one matching everything when blank, or {@code null} when it does not parse */
    private static @Nullable QueryExpression compile(String where) {
        if (where.isBlank()) {
            return target -> true;
        }
        try {
            return Queries.parse(where);
        } catch (QuerySyntaxException e) {
            return null;
        }
    }

    private static boolean selects(SyntaxTree tree, SyntaxNode node, QueryExpression query) {
        return targets(tree, node).stream().anyMatch(query::matches);
    }

    private static List<QueryTarget> targets(SyntaxTree tree, SyntaxNode node) {
        SyntaxNode featureNode = null;
        SyntaxNode ruleNode = null;
        for (SyntaxNode enclosing : tree.nodesAt(node.offset())) {
            if (enclosing.kind() == NodeKind.FEATURE) {
                featureNode = enclosing;
            } else if (enclosing.kind() == NodeKind.RULE && enclosing.end() >= node.end()) {
                ruleNode = enclosing;
            }
        }
        if (featureNode == null) {
            return List.of();
        }
        Feature feature = StepAnalysis.buildFeature(tree, featureNode);
        Rule rule = ruleNode != null ? StepAnalysis.buildRule(tree, ruleNode) : null;
        return switch (node.kind()) {
            case FEATURE -> List.of(ModelQueryTarget.of(feature));
            case RULE -> rule != null ? List.of(new RuleTarget(feature, rule)) : List.of();
            case SCENARIO -> StepAnalysis.scenarioTargets(tree, feature, rule, node);
            default -> List.of();
        };
    }

    /** A rule, as its lifetime is selected: by its feature's tags and its own. */
    record RuleTarget(Feature feature, Rule evaluated) implements QueryTarget {

        @Override
        public Optional<Rule> rule() {
            return Optional.of(evaluated);
        }

        @Override
        public Optional<Scenario> scenario() {
            return Optional.empty();
        }

        @Override
        public List<Tag> tags() {
            List<Tag> tags = new ArrayList<>(feature.tags());
            tags.addAll(evaluated.tags());
            return tags;
        }
    }
}
