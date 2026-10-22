package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.query.QueryTarget;

import java.util.Objects;

/**
 * Free text (a bare word or quoted string): the scenario's or the feature's name matches.
 *
 * @param pattern name pattern
 * @since 1.0.0
 */
public record TextQueryExpression(NamePattern pattern) implements QueryExpression {

    public TextQueryExpression {
        Objects.requireNonNull(pattern, "pattern must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return target.scenario().map(scenario -> pattern.matches(scenario.name())).orElse(false)
                || pattern.matches(target.feature().name());
    }

    @Override
    public String asString() {
        return "*".equals(pattern.text()) ? QueryText.quoted(pattern.text()) : QueryText.literal(pattern.text());
    }

    @Override
    public String toString() {
        return asString();
    }
}
