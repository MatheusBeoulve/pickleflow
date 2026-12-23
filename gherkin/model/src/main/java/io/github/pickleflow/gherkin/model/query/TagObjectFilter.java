package io.github.pickleflow.gherkin.model.query;

import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Boolean filter evaluated against a nested object ({@code Map}) inside a tag query such as
 * <code>@Owners({ name = Julia AND (access = FULL OR access = LIMITED) })</code>.
 *
 * @since 0.1.0
 */
public abstract sealed class TagObjectFilter
        permits TagObjectFilter.Any, TagObjectFilter.Comparison, TagObjectFilter.Nested,
                TagObjectFilter.And, TagObjectFilter.Or, TagObjectFilter.Not {

    private TagObjectFilter() {}

    /**
     * Evaluates this filter against a single object map.
     *
     * @param object object attributes
     * @return {@code true} if the object matches
     */
    public abstract boolean matchesObject(Map<?, ?> object);

    /**
     * @return {@code true} if this filter matches every object unconditionally (from {@code {}})
     */
    public boolean isAny() {
        return false;
    }

    /**
     * Combines this filter with another using logical AND.
     *
     * @param other filter to combine with
     * @return combined filter
     */
    public TagObjectFilter and(TagObjectFilter other) {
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
    public TagObjectFilter or(TagObjectFilter other) {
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
    public TagObjectFilter not() {
        return new Not(this);
    }

    /**
     * Renders this filter as PickleFlow Query Language text (the body inside braces, without outer
     * <code>{ }</code>).
     *
     * @return query text representation
     */
    public abstract String asString();

    @Override
    public final String toString() {
        return asString();
    }

    /**
     * Filter matching every object unconditionally (represented by empty braces <code>{}</code>).
     *
     * @return wildcard object filter
     */
    public static TagObjectFilter any() {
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
    public static TagObjectFilter value(TagOperator operator, String value) {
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
    public static TagObjectFilter attribute(String attribute, TagOperator operator, String value) {
        Objects.requireNonNull(attribute, "attribute must not be null");
        return new Comparison(attribute, operator, value);
    }

    /**
     * Nested object filter on the object's default value ({@code "value"} or sole entry).
     *
     * @param filter filter on the nested object(s)
     * @return nested filter
     */
    public static TagObjectFilter object(TagObjectFilter filter) {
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
    public static TagObjectFilter object(String attribute, TagObjectFilter filter) {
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
    public static TagObjectFilter not(TagObjectFilter filter) {
        return Objects.requireNonNull(filter, "filter must not be null").not();
    }

    /**
     * Filter matching any object unconditionally.
     */
    public static final class Any extends TagObjectFilter {

        static final Any INSTANCE = new Any();

        private Any() {}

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

    }

    /**
     * Scalar comparison of an object field or default value.
     */
    public static final class Comparison extends TagObjectFilter {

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

    }

    /**
     * Nested object filter on an attribute or default value.
     */
    public static final class Nested extends TagObjectFilter {

        private final @Nullable String attribute;
        private final TagObjectFilter filter;

        private Nested(@Nullable String attribute, TagObjectFilter filter) {
            if (attribute != null && attribute.isBlank()) {
                throw new IllegalArgumentException("attribute must not be blank");
            }
            this.attribute = attribute;
            this.filter = Objects.requireNonNull(filter, "filter must not be null");
        }

        /**
         * @return the attribute name or dotted path, or empty when filtering the object's default value
         */
        public Optional<String> attribute() {
            return Optional.ofNullable(attribute);
        }

        /**
         * @return the filter on the nested object(s)
         */
        public TagObjectFilter filter() {
            return filter;
        }

        @Override
        public boolean equals(@Nullable Object o) {
            return this == o || (o instanceof Nested that && Objects.equals(attribute, that.attribute)
                    && filter.equals(that.filter));
        }

        @Override
        public int hashCode() {
            return Objects.hash(attribute, filter);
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

    }

    /**
     * Logical AND of two object filters; renders as {@code (left and right)}, a chain of them as one group,
     * {@code (a and b and c)}.
     */
    public static final class And extends TagObjectFilter {

        private final TagObjectFilter left;
        private final TagObjectFilter right;

        private And(TagObjectFilter left, TagObjectFilter right) {
            this.left = Objects.requireNonNull(left, "left must not be null");
            this.right = Objects.requireNonNull(right, "right must not be null");
        }

        /**
         * @return the left filter
         */
        public TagObjectFilter left() {
            return left;
        }

        /**
         * @return the right filter
         */
        public TagObjectFilter right() {
            return right;
        }

        @Override
        public boolean equals(@Nullable Object o) {
            return this == o || (o instanceof And that && left.equals(that.left) && right.equals(that.right));
        }

        @Override
        public int hashCode() {
            return Objects.hash("and", left, right);
        }

        @Override
        public boolean matchesObject(Map<?, ?> object) {
            for (TagObjectFilter operand : operands()) {
                if (!operand.matchesObject(object)) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public String asString() {
            return operands().stream().map(TagObjectFilter::asString).collect(Collectors.joining(" and ", "(", ")"));
        }

        /** The operands of the chain of {@code and}s this one ends, left to right, read without recursing. */
        private List<TagObjectFilter> operands() {
            Deque<TagObjectFilter> operands = new ArrayDeque<>();
            TagObjectFilter at = this;
            while (at instanceof And chained) {
                operands.push(chained.right);
                at = chained.left;
            }
            operands.push(at);
            return List.copyOf(operands);
        }

    }

    /**
     * Logical OR of two object filters; renders as {@code (left or right)}, a chain of them as one group,
     * {@code (a or b or c)}.
     */
    public static final class Or extends TagObjectFilter {

        private final TagObjectFilter left;
        private final TagObjectFilter right;

        private Or(TagObjectFilter left, TagObjectFilter right) {
            this.left = Objects.requireNonNull(left, "left must not be null");
            this.right = Objects.requireNonNull(right, "right must not be null");
        }

        /**
         * @return the left filter
         */
        public TagObjectFilter left() {
            return left;
        }

        /**
         * @return the right filter
         */
        public TagObjectFilter right() {
            return right;
        }

        @Override
        public boolean equals(@Nullable Object o) {
            return this == o || (o instanceof Or that && left.equals(that.left) && right.equals(that.right));
        }

        @Override
        public int hashCode() {
            return Objects.hash("or", left, right);
        }

        @Override
        public boolean matchesObject(Map<?, ?> object) {
            for (TagObjectFilter operand : operands()) {
                if (operand.matchesObject(object)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public String asString() {
            return operands().stream().map(TagObjectFilter::asString).collect(Collectors.joining(" or ", "(", ")"));
        }

        /** The operands of the chain of {@code or}s this one ends, left to right, read without recursing. */
        private List<TagObjectFilter> operands() {
            Deque<TagObjectFilter> operands = new ArrayDeque<>();
            TagObjectFilter at = this;
            while (at instanceof Or chained) {
                operands.push(chained.right);
                at = chained.left;
            }
            operands.push(at);
            return List.copyOf(operands);
        }

    }

    /**
     * Logical negation of an object filter; renders as {@code not (operand)}.
     */
    public static final class Not extends TagObjectFilter {

        private final TagObjectFilter operand;

        private Not(TagObjectFilter operand) {
            this.operand = Objects.requireNonNull(operand, "operand must not be null");
        }

        /**
         * @return the negated filter
         */
        public TagObjectFilter operand() {
            return operand;
        }

        @Override
        public boolean equals(@Nullable Object o) {
            return this == o || (o instanceof Not that && operand.equals(that.operand));
        }

        @Override
        public int hashCode() {
            return 31 * operand.hashCode() + 7;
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

    }
}
