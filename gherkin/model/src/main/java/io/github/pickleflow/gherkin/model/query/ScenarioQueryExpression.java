package io.github.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * {@code scenario:pattern}: the scenario's name or {@link io.github.pickleflow.gherkin.model.Scenario#id() id} matches;
 * never matches a feature-level target.
 *
 * @param pattern name pattern
 * @since 0.1.0
 */
public record ScenarioQueryExpression(NamePattern pattern) implements QueryExpression {

    /** @throws NullPointerException if {@code pattern} is {@code null} */
    public ScenarioQueryExpression {
        Objects.requireNonNull(pattern, "pattern must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return target.scenario()
                .map(scenario -> pattern.matches(scenario.name()) || pattern.matches(scenario.id()))
                .orElse(false);
    }

    @Override
    public String toString() {
        return "scenario:" + QueryText.literal(pattern.text());
    }
}
