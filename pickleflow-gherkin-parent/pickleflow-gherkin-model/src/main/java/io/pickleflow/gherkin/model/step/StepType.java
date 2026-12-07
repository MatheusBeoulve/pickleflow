package io.pickleflow.gherkin.model.step;

import io.pickleflow.gherkin.model.StepKeyword;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A step definition schema, as plain data: its unique identifier, keyword kind, pattern (step expression or regular
 * expression), parameter metadata, trailing table/DocString expectation, description, and optional deprecation notice.
 *
 * @param id               unique identifier within a vocabulary (such as {@code class#method}), non-blank
 * @param kind             which Gherkin step keyword kind this step matches
 * @param pattern          step pattern text (step expression or regular expression), non-empty
 * @param patternKind      whether {@code pattern} is a step expression or a regular expression
 * @param parameters       declared parameter metadata in pattern order; may be empty
 * @param argument         expected trailing DataTable or DocString argument
 * @param description      human-readable explanation for completions and hovers; may be empty
 * @param deprecatedReason non-empty deprecation notice when deprecated; empty otherwise
 * @param where            optional PickleFlow Query Language filter narrowing where the step applies; empty when
 *                         unconditional
 * @since 0.1.0
 */
public record StepType(String id, Kind kind, String pattern, PatternKind patternKind, List<Parameter> parameters,
                       Argument argument, String description, String deprecatedReason, String where) {

    /** Which Gherkin step keyword kind a step definition accepts. */
    public enum Kind {
        /** Matches {@code Given} (and continuation keywords {@code And}, {@code But}, {@code *}). */
        GIVEN,
        /** Matches {@code When} (and continuation keywords {@code And}, {@code But}, {@code *}). */
        WHEN,
        /** Matches {@code Then} (and continuation keywords {@code And}, {@code But}, {@code *}). */
        THEN,
        /** Matches any step keyword. */
        ANY;

        /**
         * Returns whether this kind accepts the given effective step keyword.
         *
         * @param keyword the step keyword, or {@code null} when unrestricted (e.g. bullet {@code *})
         * @return {@code true} if compatible
         */
        public boolean matches(@Nullable StepKeyword keyword) {
            if (this == ANY || keyword == null) {
                return true;
            }
            return switch (keyword) {
                case GIVEN -> this == GIVEN;
                case WHEN -> this == WHEN;
                case THEN -> this == THEN;
                case AND, BUT, STAR -> true;
            };
        }
    }

    /** How {@link StepType#pattern()} is interpreted. */
    public enum PatternKind {
        /**
         * A step expression: literal text in which the placeholders of the vocabulary's
         * {@linkplain ParameterTypeSchema parameter types} stand for values, such as {@code "I have {int} items"} with
         * the {@linkplain ParameterTypeSchema#defaults() default} ones.
         */
        EXPRESSION,
        /** A Java regular expression (for example {@code "^I have (\\d+) items?$"}). */
        REGEX
    }

    /** What block argument (DataTable or DocString) a step expects after its step line. */
    public enum Argument {
        /** No table or DocString expected. */
        NONE,
        /** Expects a trailing DataTable. */
        DATA_TABLE,
        /** Expects a trailing DocString. */
        DOC_STRING,
        /** Accepts any or no block argument. */
        ANY;

        /**
         * Classifies the expected trailing block argument of a step method's extra parameter from its type and
         * available converters. Returns {@code null} when the parameter is incompatible (such as {@code @Transpose}
         * on a {@code DocString}, or a parameter with no applicable converter).
         *
         * @param isDataTable           whether the parameter is directly a {@code DataTable}
         * @param isDocString           whether the parameter is directly a {@code DocString}
         * @param transposed            whether the parameter carries {@code @Transpose}
         * @param hasTableConverter     whether a {@code @DataTableType} converter matches the parameter type
         * @param hasDocStringConverter whether a {@code @DocStringType} converter matches the parameter type
         * @param hasDefaultConverter   whether a visible {@code @DefaultConverter} is present
         * @return the resolved trailing {@link Argument}, or {@code null} if invalid
         * @since 0.1.0
         */
        public static @Nullable Argument resolve(boolean isDataTable,
                                                 boolean isDocString,
                                                 boolean transposed,
                                                 boolean hasTableConverter,
                                                 boolean hasDocStringConverter,
                                                 boolean hasDefaultConverter) {
            if (isDataTable) {
                return DATA_TABLE;
            }
            if (isDocString) {
                return transposed ? null : DOC_STRING;
            }
            if (transposed) {
                return (hasTableConverter || hasDefaultConverter) ? DATA_TABLE : null;
            }
            if (hasTableConverter && hasDocStringConverter) {
                return ANY;
            }
            if (hasTableConverter) {
                return DATA_TABLE;
            }
            if (hasDocStringConverter) {
                return DOC_STRING;
            }
            return hasDefaultConverter ? ANY : null;
        }
    }

    /**
     * Metadata for one captured parameter of a step definition.
     *
     * @param name parameter name; may be empty if unnamed
     * @param type the type its value is meant to become, such as {@code int}, shown in editors; may be empty for the
     *             parameter type's own {@link ParameterTypeSchema#type() type}
     */
    public record Parameter(String name, String type) {

        /**
         * Validates parameter components.
         *
         * @throws NullPointerException if a component is {@code null}
         */
        public Parameter {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(type, "type");
        }

        /**
         * Creates a parameter metadata record.
         *
         * @param name parameter name
         * @param type   the type its value is meant to become
         * @return the parameter record
         */
        public static Parameter of(String name, String type) {
            return new Parameter(name, type);
        }
    }

    /**
     * Validates and defensively copies the step definition components.
     *
     * @throws NullPointerException     if any component is {@code null}
     * @throws IllegalArgumentException if {@code id} is blank or {@code pattern} is empty
     */
    public StepType {
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("a step type needs an id");
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(pattern, "pattern");
        if (pattern.isEmpty()) {
            throw new IllegalArgumentException("step type '" + id + "' needs a pattern");
        }
        Objects.requireNonNull(patternKind, "patternKind");
        parameters = List.copyOf(Objects.requireNonNull(parameters, "parameters"));
        Objects.requireNonNull(argument, "argument");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(deprecatedReason, "deprecatedReason");
        where = Objects.requireNonNull(where, "where").strip();
    }

    /**
     * Creates a step definition schema with no {@link #where()} restriction.
     *
     * @param id               unique step id
     * @param kind             accepted keyword kind
     * @param pattern          step pattern text
     * @param patternKind      pattern syntax kind
     * @param parameters       parameter metadata in capture order
     * @param argument         expected trailing block argument
     * @param description      human-readable description
     * @param deprecatedReason deprecation notice, or empty string
     */
    public StepType(String id, Kind kind, String pattern, PatternKind patternKind, List<Parameter> parameters,
                    Argument argument, String description, String deprecatedReason) {
        this(id, kind, pattern, patternKind, parameters, argument, description, deprecatedReason, "");
    }

    /**
     * Returns a copy of this step definition with its {@link #where()} filter set.
     *
     * @param where PickleFlow Query Language filter, or empty string for none
     * @return the updated step type
     */
    public StepType withWhere(String where) {
        return new StepType(id, kind, pattern, patternKind, parameters, argument, description, deprecatedReason, where);
    }

    /**
     * Returns whether this step definition is deprecated.
     *
     * @return {@code true} when {@link #deprecatedReason()} is non-empty
     */
    public boolean deprecated() {
        return !deprecatedReason.isEmpty();
    }

    /**
     * Creates a step expression step type with no parameters, {@link Argument#NONE}, and empty documentation.
     *
     * @param id      unique step id
     * @param kind    accepted keyword kind
     * @param pattern step expression
     * @return the step type
     */
    public static StepType of(String id, Kind kind, String pattern) {
        return new StepType(id, kind, pattern, PatternKind.EXPRESSION, List.of(), Argument.NONE, "", "");
    }

    /**
     * Creates a step expression step type with parameter metadata, argument expectation, and description.
     *
     * @param id          unique step id
     * @param kind        accepted keyword kind
     * @param pattern     step expression
     * @param parameters  parameter metadata in capture order
     * @param argument    trailing block argument expectation
     * @param description human-readable description
     * @return the step type
     */
    public static StepType of(String id, Kind kind, String pattern, List<Parameter> parameters, Argument argument,
                              String description) {
        return new StepType(id, kind, pattern, PatternKind.EXPRESSION, parameters, argument, description, "");
    }

    /**
     * Creates a regular-expression step type with no parameters, {@link Argument#NONE}, and empty documentation.
     *
     * @param id      unique step id
     * @param kind    accepted keyword kind
     * @param pattern regular expression pattern
     * @return the step type
     */
    public static StepType regex(String id, Kind kind, String pattern) {
        return new StepType(id, kind, pattern, PatternKind.REGEX, List.of(), Argument.NONE, "", "");
    }
}
