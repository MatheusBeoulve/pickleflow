package io.github.pickleflow.gherkin.model.query;

import java.util.Objects;

/**
 * Free text (a bare word or quoted string): the scenario's or the feature's name matches.
 *
 * @param pattern name pattern
 * @since 0.1.0
 */
public record TextQueryExpression(NamePattern pattern) implements QueryExpression {

    /** @throws NullPointerException if {@code pattern} is {@code null} */
    public TextQueryExpression {
        Objects.requireNonNull(pattern, "pattern must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return target.scenario().map(scenario -> pattern.matches(scenario.name())).orElse(false)
                || pattern.matches(target.feature().name());
    }

    @Override
    public String toString() {
        return "*".equals(pattern.text()) ? QueryText.quoted(pattern.text()) : QueryText.literal(pattern.text());
    }
}
