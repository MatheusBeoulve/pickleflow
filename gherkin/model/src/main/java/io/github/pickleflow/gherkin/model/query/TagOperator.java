package io.github.pickleflow.gherkin.model.query;

import java.util.Optional;

/**
 * Comparison of a tag value or attribute in the Query Language ({@code @Priority >= 2},
 * {@code @Retry(maxAttempts > 1)}).
 *
 * @since 0.1.0
 */
public enum TagOperator {

    /** Equal: numerically when both sides are numbers, otherwise as text ignoring case. */
    EQUALS("="),

    /** Not {@link #EQUALS}; for a list value, no element is equal. */
    NOT_EQUALS("!="),

    /** Greater than; both sides must be numbers. */
    GREATER(">"),

    /** Greater than or equal; both sides must be numbers. */
    GREATER_OR_EQUAL(">="),

    /** Less than; both sides must be numbers. */
    LESS("<"),

    /** Less than or equal; both sides must be numbers. */
    LESS_OR_EQUAL("<="),

    /** The value contains a match of the regular expression (case-sensitive). */
    MATCHES("~=");

    private final String symbol;

    TagOperator(String symbol) {
        this.symbol = symbol;
    }

    /**
     * @return the operator as written in queries
     */
    public String symbol() {
        return symbol;
    }

    /**
     * @param symbol operator text
     * @return the operator, or empty for unknown text
     */
    public static Optional<TagOperator> fromSymbol(String symbol) {
        for (TagOperator operator : values()) {
            if (operator.symbol.equals(symbol)) {
                return Optional.of(operator);
            }
        }
        return Optional.empty();
    }

    @Override
    public String toString() {
        return symbol;
    }
}
