package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.query.QueryTarget;

import java.util.Objects;

/**
 * {@code feature:pattern}: the feature's name or {@link io.pickleflow.gherkin.api.Feature#id() id} matches.
 *
 * @param pattern name pattern
 * @since 1.0.0
 */
public record FeatureQueryExpression(NamePattern pattern) implements QueryExpression {

    public FeatureQueryExpression {
        Objects.requireNonNull(pattern, "pattern must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return pattern.matches(target.feature().name()) || pattern.matches(target.feature().id());
    }

    @Override
    public String asString() {
        return "feature:" + QueryText.literal(pattern.text());
    }

    @Override
    public String toString() {
        return asString();
    }
}
