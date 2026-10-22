package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import io.pickleflow.gherkin.api.query.QueryTarget;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@link QueryTarget} over the Gherkin model.
 *
 * @since 1.0.0
 */
public final class ModelQueryTarget implements QueryTarget {

    private final Feature feature;
    private final @Nullable Rule rule;
    private final @Nullable Scenario scenario;

    private ModelQueryTarget(Feature feature, @Nullable Rule rule, @Nullable Scenario scenario) {
        this.feature = Objects.requireNonNull(feature, "feature must not be null");
        this.rule = rule;
        this.scenario = scenario;
    }

    /**
     * Feature-level target: no scenario, no rule.
     *
     * @param feature the feature
     * @return target
     */
    public static ModelQueryTarget of(Feature feature) {
        return new ModelQueryTarget(feature, null, null);
    }

    /**
     * Target for {@code scenario} of {@code feature}; the enclosing rule is the one containing that scenario
     * instance (or, failing that, an equal one), and none for a top-level scenario.
     *
     * @param feature  the feature
     * @param scenario the scenario
     * @return target
     */
    public static ModelQueryTarget of(Feature feature, Scenario scenario) {
        Objects.requireNonNull(scenario, "scenario must not be null");
        return new ModelQueryTarget(feature, enclosingRule(feature, scenario), scenario);
    }

    /**
     * Target for {@code scenario} inside {@code rule} of {@code feature}.
     *
     * @param feature  the feature
     * @param rule     the enclosing rule, or {@code null} for a top-level scenario
     * @param scenario the scenario
     * @return target
     */
    public static ModelQueryTarget of(Feature feature, @Nullable Rule rule, Scenario scenario) {
        return new ModelQueryTarget(feature, rule, Objects.requireNonNull(scenario, "scenario must not be null"));
    }

    /**
     * Targets for every scenario of {@code feature} in document order: top-level scenarios, then each rule's.
     *
     * @param feature the feature
     * @return one target per scenario
     */
    public static List<ModelQueryTarget> scenariosOf(Feature feature) {
        List<ModelQueryTarget> targets = new ArrayList<>();
        for (Scenario scenario : feature.scenarios()) {
            targets.add(of(feature, null, scenario));
        }
        for (Rule rule : feature.rules()) {
            for (Scenario scenario : rule.scenarios()) {
                targets.add(of(feature, rule, scenario));
            }
        }
        return targets;
    }

    @SuppressWarnings("ReferenceEquality") // identity fast path before equals() fallback
    private static @Nullable Rule enclosingRule(Feature feature, Scenario scenario) {
        for (Rule rule : feature.rules()) {
            for (Scenario candidate : rule.scenarios()) {
                if (candidate == scenario) {
                    return rule;
                }
            }
        }
        for (Rule rule : feature.rules()) {
            if (rule.scenarios().contains(scenario)) {
                return rule;
            }
        }
        return null;
    }

    @Override
    public Feature feature() {
        return feature;
    }

    @Override
    public Optional<Rule> rule() {
        return Optional.ofNullable(rule);
    }

    @Override
    public Optional<Scenario> scenario() {
        return Optional.ofNullable(scenario);
    }

    @Override
    public List<Tag> tags() {
        return EffectiveTags.of(feature, rule, scenario);
    }

    List<List<Tag>> levelsNearestFirst() {
        return EffectiveTags.levels(feature, rule, scenario);
    }

    @Override
    public String toString() {
        return "ModelQueryTarget[feature=" + feature.name()
                + (rule != null ? ", rule=" + rule.name() : "")
                + (scenario != null ? ", scenario=" + scenario.name() : "") + "]";
    }
}
