package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.tag.EffectiveTags;

import java.util.List;
import java.util.Optional;

/**
 * The unit a {@link QueryExpression} is evaluated against: a scenario together with the rule and feature that
 * enclose it, or a feature alone when no scenario is evaluated.
 *
 * @since 0.1.0
 */
public interface QueryTarget {

    /**
     * Feature being evaluated, or enclosing the evaluated scenario.
     *
     * @return the feature (never {@code null})
     */
    Feature feature();

    /**
     * Rule enclosing the evaluated scenario.
     *
     * @return the rule, or empty for top-level scenarios and feature-level targets
     */
    Optional<Rule> rule();

    /**
     * Scenario being evaluated.
     *
     * @return the scenario, or empty for a feature-level target
     */
    Optional<Scenario> scenario();

    /**
     * Tags in effect for this target, outermost first: the feature's, the rule's, the scenario's, and the
     * scenario's {@code Examples} tags (typically computed with {@link EffectiveTags#of}).
     *
     * @return effective tags
     */
    List<Tag> tags();
}
