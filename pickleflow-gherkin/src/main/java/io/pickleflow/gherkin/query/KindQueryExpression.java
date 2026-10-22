package io.pickleflow.gherkin.query;

import io.pickleflow.gherkin.api.query.QueryExpression;
import io.pickleflow.gherkin.api.query.QueryTarget;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code is:kind}: the target is a scenario of the given {@link Kind}.
 *
 * @param kind scenario kind
 * @since 1.0.0
 */
public record KindQueryExpression(Kind kind) implements QueryExpression {

    /**
     * Scenario kinds of {@code is:}.
     */
    public enum Kind {
        /** A scenario with {@code Examples} ({@code is:outline}). */
        OUTLINE,
        /** A scenario without {@code Examples} ({@code is:scenario}). */
        SCENARIO;

        /**
         * @return the kind as written after {@code is:}
         */
        public String keyword() {
            return name().toLowerCase(Locale.ROOT);
        }

        /**
         * @param keyword text after {@code is:} (any case)
         * @return the kind, or empty for unknown text
         */
        public static Optional<Kind> fromKeyword(String keyword) {
            for (Kind kind : values()) {
                if (kind.keyword().equalsIgnoreCase(keyword.trim())) {
                    return Optional.of(kind);
                }
            }
            return Optional.empty();
        }
    }

    public KindQueryExpression {
        Objects.requireNonNull(kind, "kind must not be null");
    }

    @Override
    public boolean matches(QueryTarget target) {
        return switch (kind) {
            case OUTLINE -> target.scenario()
                    .map(scenario -> scenario.isOutline() || scenario.origin() != null)
                    .orElse(false);
            case SCENARIO -> target.scenario()
                    .map(scenario -> !scenario.isOutline() && scenario.origin() == null)
                    .orElse(false);
        };
    }

    @Override
    public String asString() {
        return "is:" + kind.keyword();
    }

    @Override
    public String toString() {
        return asString();
    }
}
