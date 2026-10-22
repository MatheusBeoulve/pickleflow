package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.query.QueryTarget;

import java.util.Objects;

/**
 * {@code scenario:pattern}: the scenario's name or {@link io.pickleflow.gherkin.api.Scenario#id() id} matches;
 * never matches a feature-level target.
 *
 * @param pattern name pattern
 * @since 1.0.0
 */
public record ScenarioQueryExpression(NamePattern pattern) implements QueryExpression {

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
    public String asString() {
        return "scenario:" + QueryText.literal(pattern.text());
    }

    @Override
    public String toString() {
        return asString();
    }
}
