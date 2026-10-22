package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.query.QueryTarget;

import java.util.Objects;

/**
 * {@code step:pattern}: one of the scenario's own steps (not its background's) has matching text; never matches
 * a feature-level target.
 *
 * @param pattern text pattern
 * @since 1.0.0
 */
public record StepQueryExpression(NamePattern pattern) implements QueryExpression {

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
    public String asString() {
        return "step:" + QueryText.literal(pattern.text());
    }

    @Override
    public String toString() {
        return asString();
    }
}
