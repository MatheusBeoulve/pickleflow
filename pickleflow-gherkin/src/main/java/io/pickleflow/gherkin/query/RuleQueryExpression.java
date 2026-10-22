package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.query.QueryTarget;

import java.util.Objects;

/**
 * {@code rule:pattern}: the rule enclosing the scenario has a matching name or
 * {@link Rule#id() id}; for a feature-level target, any rule of the feature does.
 *
 * @param pattern name pattern
 * @since 1.0.0
 */
public record RuleQueryExpression(NamePattern pattern) implements QueryExpression {

    public RuleQueryExpression {
        Objects.requireNonNull(pattern, "pattern must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        if (target.scenario().isPresent()) {
            return target.rule().map(this::matchesRule).orElse(false);
        }
        return target.feature().rules().stream().anyMatch(this::matchesRule);
    }

    private boolean matchesRule(Rule rule) {
        return pattern.matches(rule.name()) || pattern.matches(rule.id());
    }

    @Override
    public String asString() {
        return "rule:" + QueryText.literal(pattern.text());
    }

    @Override
    public String toString() {
        return asString();
    }
}
