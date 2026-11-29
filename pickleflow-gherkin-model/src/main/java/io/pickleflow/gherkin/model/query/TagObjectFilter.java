package io.pickleflow.gherkin.model.query;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Boolean filter evaluated against a nested object ({@code Map}) inside a tag query such as
 * <code>@Owners({ name = Julia AND (access = FULL OR access = LIMITED) })</code>.
 *
 * @since 1.0.0
 */
public sealed interface TagObjectFilter
        permits TagObjectFilter.Any, TagObjectFilter.Comparison, TagObjectFilter.Nested,
                TagObjectFilter.And, TagObjectFilter.Or, TagObjectFilter.Not {

    /**
     * Evaluates this filter against a single object map.
     *
     * @param object object attributes
     * @return {@code true} if the object matches
     */
    boolean matchesObject(Map<?, ?> object);

    /**
     * @return {@code true} if this filter matches every object unconditionally (from {@code {}})
     */
    default boolean isAny() {
        return false;
    }

    /**
     * Combines this filter with another using logical AND.
     *
     * @param other filter to combine with
     * @return combined filter
     */
    default TagObjectFilter and(TagObjectFilter other) {
        Objects.requireNonNull(other, "other must not be null");
        if (other.isAny()) {
            return this;
        }
        if (isAny()) {
            return other;
        }
        return new And(this, other);
    }

    /**
     * Combines this filter with another using logical OR.
     *
     * @param other filter to combine with
     * @return combined filter
     */
    default TagObjectFilter or(TagObjectFilter other) {
        Objects.requireNonNull(other, "other must not be null");
        if (isAny() || other.isAny()) {
            return any();
        }
        return new Or(this, other);
    }

    /**
     * Negates this filter.
     *
     * @return negated filter
     */
    @SuppressWarnings("AmbiguousMethodReference") // public API method alongside static not(TagObjectFilter)
    default TagObjectFilter not() {
        return new Not(this);
    }

    /**
     * Renders this filter as PickleFlow Query Language text (the body inside braces, without outer
     * <code>{ }</code>).
     *
     * @return query text representation
     */
    String asString();

    /**
     * Filter matching every object unconditionally (represented by empty braces <code>{}</code>).
     *
     * @return wildcard object filter
     */
    static TagObjectFilter any() {
        return Any.INSTANCE;
    }

    /**
     * Single-value comparison inside an object: checks the object's default value ({@code "value"} or sole entry).
     *
     * @param operator comparison
     * @param value    value to compare with
     * @return comparison filter
     * @throws java.util.regex.PatternSyntaxException if {@code operator} is {@link TagOperator#MATCHES} and
     *                                                {@code value} is not a regular expression
     */
    static TagObjectFilter value(TagOperator operator, String value) {
        return new Comparison(null, operator, value);
    }

    /**
     * Field comparison inside an object: {@code attribute op value} (supports dotted paths).
     *
     * @param attribute attribute name or dotted path
     * @param operator  comparison
     * @param value     value to compare with
     * @return comparison filter
     * @throws IllegalArgumentException               if {@code attribute} is blank
     * @throws java.util.regex.PatternSyntaxException if {@code operator} is {@link TagOperator#MATCHES} and
     *                                                {@code value} is not a regular expression
     */
    static TagObjectFilter attribute(String attribute, TagOperator operator, String value) {
        Objects.requireNonNull(attribute, "attribute must not be null");
        return new Comparison(attribute, operator, value);
    }

    /**
     * Nested object filter on the object's default value ({@code "value"} or sole entry).
     *
     * @param filter filter on the nested object(s)
     * @return nested filter
     */
    static TagObjectFilter object(TagObjectFilter filter) {
        return new Nested(null, filter);
    }

    /**
     * Nested object filter on a named field or dotted path: <code>attribute = { ... }</code>.
     *
     * @param attribute attribute name or dotted path
     * @param filter    filter on the nested object(s)
     * @return nested filter
     * @throws IllegalArgumentException if {@code attribute} is blank
     */
    static TagObjectFilter object(String attribute, TagObjectFilter filter) {
        Objects.requireNonNull(attribute, "attribute must not be null");
        return new Nested(attribute, filter);
    }

    /**
     * Negates the given filter.
     *
     * @param filter filter to negate
     * @return negated filter
     */
    @SuppressWarnings("AmbiguousMethodReference") // symmetric with instance not()
    static TagObjectFilter not(TagObjectFilter filter) {
        return Objects.requireNonNull(filter, "filter must not be null").not();
    }

    /**
     * Filter matching any object unconditionally.
     */
    record Any() implements TagObjectFilter {

        static final Any INSTANCE = new Any();

        @Override
        public boolean isAny() {
            return true;
        }

        @Override
        public boolean matchesObject(Map<?, ?> object) {
            Objects.requireNonNull(object, "object must not be null");
            return true;
        }

        @Override
        public String asString() {
            return "";
        }

        @Override
        public String toString() {
            return asString();
        }
    }

    /**
     * Scalar comparison of an object field or default value.
     */
    final class Comparison implements TagObjectFilter {

        private final @Nullable String attribute;
        private final TagOperator operator;
        private final String value;
        private final @Nullable Pattern regex;

        private Comparison(@Nullable String attribute, TagOperator operator, String value) {
            if (attribute != null && attribute.isBlank()) {
                throw new IllegalArgumentException("attribute must not be blank");
            }
            this.attribute = attribute;
            this.operator = Objects.requireNonNull(operator, "operator must not be null");
            this.value = Objects.requireNonNull(value, "value must not be null");
            this.regex = operator == TagOperator.MATCHES ? Pattern.compile(value) : null;
        }

        /**
         * @return the attribute name or dotted path, or empty when matching the object's default value
         */
        public Optional<String> attribute() {
            return Optional.ofNullable(attribute);
        }

        /**
         * @return comparison operator
         */
        public TagOperator operator() {
            return operator;
        }

        /**
         * @return expected value or regex pattern text
         */
        public String value() {
            return value;
        }

        @Override
        public boolean matchesObject(Map<?, ?> object) {
            Objects.requireNonNull(object, "object must not be null");
            List<Object> candidates;
            if (attribute == null) {
                Object single = TagValueMatcher.defaultValue(object);
                candidates = single == null ? List.of() : List.of(single);
            } else {
                candidates = TagValueMatcher.resolvePath(object, attribute);
            }
            return TagValueMatcher.matchesScalar(candidates, operator, value, regex);
        }

        @Override
        public String asString() {
            return attribute == null && operator == TagOperator.EQUALS
                    ? QueryText.literal(value)
                    : (attribute != null ? attribute + " " : "") + operator.symbol() + " " + QueryText.literal(value);
        }

        @Override
        public boolean equals(@Nullable Object o) {
            return this == o || (o instanceof Comparison that
                    && Objects.equals(attribute, that.attribute)
                    && operator == that.operator
                    && value.equals(that.value));
        }

        @Override
        public int hashCode() {
            return Objects.hash(attribute, operator, value);
        }

        @Override
        public String toString() {
            return asString();
        }
    }

    /**
     * Nested object filter on an attribute or default value.
     *
     * @param attribute attribute name or dotted path, or {@code null} for the default value
     * @param filter    nested object filter
     */
    record Nested(@Nullable String attribute, TagObjectFilter filter) implements TagObjectFilter {

        public Nested {
            if (attribute != null && attribute.isBlank()) {
                throw new IllegalArgumentException("attribute must not be blank");
            }
            Objects.requireNonNull(filter, "filter must not be null");
        }

        @Override
        public boolean matchesObject(Map<?, ?> object) {
            Objects.requireNonNull(object, "object must not be null");
            List<Object> candidates;
            if (attribute == null) {
                Object single = TagValueMatcher.defaultValue(object);
                candidates = single == null ? List.of() : List.of(single);
            } else {
                candidates = TagValueMatcher.resolvePath(object, attribute);
            }
            return TagValueMatcher.matchesObject(candidates, filter);
        }

        @Override
        public String asString() {
            String body = TagValueMatcher.formatBraces(filter);
            return attribute != null ? attribute + " = " + body : body;
        }

        @Override
        public String toString() {
            return asString();
        }
    }

    /**
     * Logical AND of two object filters; renders as {@code (left and right)}.
     *
     * @param left  left filter
     * @param right right filter
     */
    record And(TagObjectFilter left, TagObjectFilter right) implements TagObjectFilter {

        public And {
            Objects.requireNonNull(left, "left must not be null");
            Objects.requireNonNull(right, "right must not be null");
        }

        @Override
        public boolean matchesObject(Map<?, ?> object) {
            return left.matchesObject(object) && right.matchesObject(object);
        }

        @Override
        public String asString() {
            return "(" + left.asString() + " and " + right.asString() + ")";
        }

        @Override
        public String toString() {
            return asString();
        }
    }

    /**
     * Logical OR of two object filters; renders as {@code (left or right)}.
     *
     * @param left  left filter
     * @param right right filter
     */
    record Or(TagObjectFilter left, TagObjectFilter right) implements TagObjectFilter {

        public Or {
            Objects.requireNonNull(left, "left must not be null");
            Objects.requireNonNull(right, "right must not be null");
        }

        @Override
        public boolean matchesObject(Map<?, ?> object) {
            return left.matchesObject(object) || right.matchesObject(object);
        }

        @Override
        public String asString() {
            return "(" + left.asString() + " or " + right.asString() + ")";
        }

        @Override
        public String toString() {
            return asString();
        }
    }

    /**
     * Logical negation of an object filter; renders as {@code not (operand)}.
     *
     * @param operand negated filter
     */
    record Not(TagObjectFilter operand) implements TagObjectFilter {

        public Not {
            Objects.requireNonNull(operand, "operand must not be null");
        }

        @Override
        public boolean matchesObject(Map<?, ?> object) {
            return !operand.matchesObject(object);
        }

        @Override
        public TagObjectFilter not() {
            return operand;
        }

        @Override
        public String asString() {
            return "not (" + operand.asString() + ")";
        }

        @Override
        public String toString() {
            return asString();
        }
    }
}
