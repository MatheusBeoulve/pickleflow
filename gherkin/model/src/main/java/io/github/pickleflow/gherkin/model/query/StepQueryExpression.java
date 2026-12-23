package io.github.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * {@code step:pattern}: one of the scenario's own steps (not its background's) has matching text; never matches
 * a feature-level target.
 *
 * @param pattern text pattern
 * @since 0.1.0
 */
public record StepQueryExpression(NamePattern pattern) implements QueryExpression {

    /** @throws NullPointerException if {@code pattern} is {@code null} */
    public StepQueryExpression {
        Objects.requireNonNull(pattern, "pattern must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return target.scenario()
                .map(scenario -> scenario.steps().stream().anyMatch(step -> pattern.matches(step.text())))
                .orElse(false);
    }

    @Override
    public String toString() {
        return "step:" + QueryText.literal(pattern.text());
    }
}
