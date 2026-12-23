package io.github.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * {@code feature:pattern}: the feature's name or {@link io.github.pickleflow.gherkin.model.Feature#id() id} matches.
 *
 * @param pattern name pattern
 * @since 0.1.0
 */
public record FeatureQueryExpression(NamePattern pattern) implements QueryExpression {

    /** @throws NullPointerException if {@code pattern} is {@code null} */
    public FeatureQueryExpression {
        Objects.requireNonNull(pattern, "pattern must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return pattern.matches(target.feature().name()) || pattern.matches(target.feature().id());
    }

    @Override
    public String toString() {
        return "feature:" + QueryText.literal(pattern.text());
    }
}
