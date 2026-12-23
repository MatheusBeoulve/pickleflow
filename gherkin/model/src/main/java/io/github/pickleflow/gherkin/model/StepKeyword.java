package io.github.pickleflow.gherkin.model;

/**
 * Enumeration of Gherkin step keywords.
 *
 * <p>Each keyword represents a type of step in a Gherkin scenario. The {@link #STAR}
 * keyword corresponds to the {@code *} bullet-point syntax used in feature files.</p>
 *
 * @author PickleFlow
 * @since 0.1.0
 */
public enum StepKeyword {

    /** The "Given" keyword, used for preconditions. */
    GIVEN("Given"),

    /** The "When" keyword, used for actions. */
    WHEN("When"),

    /** The "Then" keyword, used for expected outcomes. */
    THEN("Then"),

    /** The "And" keyword, used to chain steps of the same type. */
    AND("And"),

    /** The "But" keyword, used for negative chaining. */
    BUT("But"),

    /** The "*" keyword, used as a generic bullet-point step. */
    STAR("*");

    private final String value;

    StepKeyword(String value) {
        this.value = value;
    }

    /**
     * Returns the human-readable keyword value as it appears in a feature file.
     *
     * @return the keyword string (e.g. "Given", "When", "*")
     */
    public String getValue() {
        return value;
    }

    /**
     * Resolves a {@link StepKeyword} from its string representation.
     *
     * <p>Matching is case-insensitive. The {@code "*"} string maps to {@link #STAR}.</p>
     *
     * @param value the keyword string
     * @return the corresponding {@link StepKeyword}
     * @throws IllegalArgumentException if the keyword string is unrecognized
     */
    public static StepKeyword fromString(String value) {
        @SuppressWarnings("ConstantValue") // defensive: throws IAE if unannotated callers pass null
        boolean invalid = value == null || value.isBlank();
        if (invalid) {
            throw new IllegalArgumentException("Step keyword cannot be null or blank");
        }
        String clean = value.trim();
        if ("*".equals(clean)) {
            return STAR;
        }
        for (StepKeyword kw : values()) {
            if (kw.value.equalsIgnoreCase(clean)) {
                return kw;
            }
        }
        throw new IllegalArgumentException("Unknown step keyword: '" + value + "'");
    }

    @Override
    public String toString() {
        return value;
    }
}
