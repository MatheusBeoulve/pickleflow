package io.github.pickleflow.runner.core;

import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Evaluates a {@link QueryExpression} against an assembled {@link Container} execution tree, returning the ids of the
 * matching {@code SCENARIO} nodes (and matching broken {@code FEATURE} leaves).
 */
final class NodeQueryFilter {

    private static final Examples DUMMY_EXAMPLES =
            new Examples("", "", List.of(), List.of(), List.of(), List.of(), null, 1, 0);

    private NodeQueryFilter() {}

    static Set<String> matchingIds(Container runPlan, QueryExpression query) {
        Set<String> matches = new LinkedHashSet<>();
        for (Node child : runPlan.children()) {
            Descriptor descriptor = child.descriptor();
            Feature feature = new Feature("en", false, descriptor.name(), "", descriptor.tags(),
                    null, List.of(), List.of(), List.of(), descriptor.uri(),
                    descriptor.location().line(), descriptor.location().column());
            if (child instanceof Leaf) {
                if (query.matches(ModelQueryTarget.of(feature))) {
                    matches.add(descriptor.id());
                }
            } else {
                collectMatchingScenarios(child, feature, null, false, query, matches);
            }
        }
        return matches;
    }

    private static void collectMatchingScenarios(Node node, Feature feature, @Nullable Rule currentRule,
                                                 boolean insideOutline, QueryExpression query,
                                                 Set<String> matches) {
        Descriptor descriptor = node.descriptor();
        switch (descriptor.kind()) {
            case RULE -> {
                List<Tag> ruleOwnTags = stripPrefix(descriptor.tags(), feature.tags().size());
                Rule rule = new Rule(descriptor.name(), "", ruleOwnTags, null, List.of(),
                        descriptor.uri(), descriptor.location().line(), descriptor.location().column());
                visitChildren(node, feature, rule, insideOutline, query, matches);
            }
            case OUTLINE -> visitChildren(node, feature, currentRule, true, query, matches);
            case SCENARIO -> {
                int inheritedCount = feature.tags().size() + (currentRule != null ? currentRule.tags().size() : 0);
                List<Tag> scenarioOwnTags = stripPrefix(descriptor.tags(), inheritedCount);
                List<StepNode> steps = collectSteps(node);
                Scenario scenario = new Scenario(descriptor.name(), "", scenarioOwnTags, steps,
                        insideOutline ? List.of(DUMMY_EXAMPLES) : List.of(),
                        descriptor.uri(), descriptor.location().line(), descriptor.location().column(), null);
                if (query.matches(ModelQueryTarget.of(feature, currentRule, scenario))) {
                    matches.add(descriptor.id());
                }
            }
            default -> visitChildren(node, feature, currentRule, insideOutline, query, matches);
        }
    }

    private static void visitChildren(Node node, Feature feature, @Nullable Rule currentRule,
                                      boolean insideOutline, QueryExpression query, Set<String> matches) {
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                collectMatchingScenarios(child, feature, currentRule, insideOutline, query, matches);
            }
        }
    }

    private static List<StepNode> collectSteps(Node scenarioNode) {
        if (!(scenarioNode instanceof Container container)) {
            return List.of();
        }
        List<StepNode> steps = new ArrayList<>();
        for (Node child : container.children()) {
            if (child.descriptor().kind() == Descriptor.Kind.STEP) {
                // Queries read only a step's text, so the keyword it carries does not matter
                steps.add(StepNode.given(stepText(child.descriptor().name())));
            }
        }
        return steps;
    }

    /**
     * The text of the step a {@code STEP} node runs: its name is its keyword, a space and its text, and the step
     * keywords of the dialects are single words.
     *
     * @param name the node's name
     * @return the step's text
     */
    private static String stepText(String name) {
        int space = name.indexOf(' ');
        return space < 0 ? "" : name.substring(space + 1);
    }

    private static List<Tag> stripPrefix(List<Tag> tags, int prefixSize) {
        if (prefixSize <= 0 || prefixSize >= tags.size()) {
            return prefixSize >= tags.size() ? List.of() : tags;
        }
        return tags.subList(prefixSize, tags.size());
    }
}
