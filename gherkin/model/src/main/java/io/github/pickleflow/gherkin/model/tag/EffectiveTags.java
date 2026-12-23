package io.github.pickleflow.gherkin.model.tag;

import io.github.pickleflow.gherkin.model.ExampleRow;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The tags in effect for an element: its own and those of every element containing it.
 *
 * <p>{@link #of} lists them outermost first, as they read top to bottom: feature, rule, scenario, its Examples.
 * {@link #levels} groups them by level, nearest first, so a lookup that stops at the first match finds the closest
 * declaration.</p>
 *
 * @since 0.1.0
 */
public final class EffectiveTags {

    private EffectiveTags() {}

    /**
     * @param feature  the feature
     * @param rule     the rule containing {@code scenario}, or {@code null}
     * @param scenario the scenario, or {@code null} for the rule's (or feature's) own tags
     * @return the tags in effect, outermost level first
     */
    public static List<Tag> of(Feature feature, @Nullable Rule rule, @Nullable Scenario scenario) {
        Objects.requireNonNull(feature, "feature");
        List<Tag> tags = new ArrayList<>(feature.tags());
        if (rule != null) {
            tags.addAll(rule.tags());
        }
        if (scenario != null) {
            tags.addAll(scenario.tags());
            for (Examples examples : scenario.examples()) {
                tags.addAll(examples.tags());
            }
        }
        return List.copyOf(tags);
    }

    /**
     * @param feature  the feature
     * @param scenario one of its scenarios, at the top level or in a rule
     * @return the tags in effect for the scenario, outermost level first
     */
    public static List<Tag> of(Feature feature, Scenario scenario) {
        return of(feature, ruleOf(feature, scenario), scenario);
    }

    /**
     * @param feature  the feature
     * @param rule     the rule containing {@code scenario}, or {@code null}
     * @param scenario the scenario, or {@code null}
     * @return one list per level, nearest first ({@code Examples > Scenario > Rule > Feature})
     */
    public static List<List<Tag>> levels(Feature feature, @Nullable Rule rule, @Nullable Scenario scenario) {
        Objects.requireNonNull(feature, "feature");
        List<List<Tag>> levels = new ArrayList<>();
        if (scenario != null) {
            ExampleRow origin = scenario.origin();
            if (origin != null) {
                int outlineCount = origin.outline().tags().size();
                int examplesCount = origin.examples().tags().size();
                List<Tag> tags = scenario.tags();
                if (tags.size() == outlineCount + examplesCount) {
                    if (examplesCount > 0) {
                        levels.add(List.copyOf(tags.subList(outlineCount, tags.size())));
                    }
                    levels.add(outlineCount == 0 ? List.of() : List.copyOf(tags.subList(0, outlineCount)));
                } else {
                    levels.add(tags.isEmpty() ? List.of() : List.copyOf(tags));
                }
            } else {
                List<Tag> examplesTags = new ArrayList<>();
                for (Examples examples : scenario.examples()) {
                    examplesTags.addAll(examples.tags());
                }
                if (!examplesTags.isEmpty()) {
                    levels.add(List.copyOf(examplesTags));
                }
                levels.add(scenario.tags().isEmpty() ? List.of() : List.copyOf(scenario.tags()));
            }
        }
        if (rule != null) {
            levels.add(rule.tags().isEmpty() ? List.of() : List.copyOf(rule.tags()));
        }
        levels.add(feature.tags().isEmpty() ? List.of() : List.copyOf(feature.tags()));
        return List.copyOf(levels);
    }

    /** The rule of {@code feature} containing {@code scenario}, or {@code null} if it is at the top level. */
    static @Nullable Rule ruleOf(Feature feature, Scenario scenario) {
        for (Rule rule : feature.rules()) {
            if (rule.scenarios().contains(scenario)) {
                return rule;
            }
        }
        return null;
    }
}
