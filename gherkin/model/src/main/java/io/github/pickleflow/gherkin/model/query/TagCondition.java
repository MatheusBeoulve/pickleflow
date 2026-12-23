package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Tag;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Condition on the tags of one name, started by {@code whereTag(name)} on a fluent query; each method adds the
 * condition to the query and returns the new query. Values compare like the Query Language ({@link TagOperator}).
 *
 * <pre>{@code
 * ScenarioQuery.from(features).whereTag("Retry").attributeGreaterThan("maxAttempts", 2).find();
 * }</pre>
 *
 * @param <Q> the query the condition belongs to
 * @since 0.1.0
 */
public final class TagCondition<Q> {

    private final String tagName;
    private final Function<Predicate<Tag>, Q> filter;

    TagCondition(String tagName, Function<Predicate<Tag>, Q> filter) {
        this.tagName = Objects.requireNonNull(tagName, "tagName must not be null");
        this.filter = filter;
    }

    /**
     * The tag's value equals {@code value}.
     *
     * @param value the value it must have, compared as the Query Language compares
     * @return the query, now also keeping only what carries such a tag
     */
    public Q hasValue(Object value) {
        return add(TagQueryExpression.value(tagName, TagOperator.EQUALS, text(value))::matchesTag);
    }

    /**
     * The tag's {@code attribute} equals {@code value}.
     *
     * @param attribute the attribute's name, or a dotted path into nested tags
     * @param value     the value it must have, compared as the Query Language compares
     * @return the query, now also keeping only what carries such a tag
     */
    public Q hasAttribute(String attribute, Object value) {
        return add(TagQueryExpression.attribute(tagName, attribute, TagOperator.EQUALS, text(value))::matchesTag);
    }

    /**
     * The tag's {@code attribute} contains a match of {@code regex}.
     *
     * @param attribute the attribute's name, or a dotted path into nested tags
     * @param regex     a regular expression the attribute's value must contain a match of
     * @return the query, now also keeping only what carries such a tag
     */
    public Q attributeMatches(String attribute, String regex) {
        return add(TagQueryExpression.attribute(tagName, attribute, TagOperator.MATCHES, regex)::matchesTag);
    }

    /**
     * The tag's {@code attribute} is a number greater than {@code min}.
     *
     * @param attribute the attribute's name, or a dotted path into nested tags
     * @param min       the number the attribute must exceed
     * @return the query, now also keeping only what carries such a tag
     */
    public Q attributeGreaterThan(String attribute, double min) {
        return add(TagQueryExpression.attribute(tagName, attribute, TagOperator.GREATER, number(min))::matchesTag);
    }

    /**
     * The tag's {@code attribute} is a number less than {@code max}.
     *
     * @param attribute the attribute's name, or a dotted path into nested tags
     * @param max       the number the attribute must stay below
     * @return the query, now also keeping only what carries such a tag
     */
    public Q attributeLessThan(String attribute, double max) {
        return add(TagQueryExpression.attribute(tagName, attribute, TagOperator.LESS, number(max))::matchesTag);
    }

    /**
     * The tag satisfies {@code predicate}.
     *
     * @param predicate a test of the tag
     * @return the query, now also keeping only what carries such a tag
     */
    public Q matching(Predicate<Tag> predicate) {
        Objects.requireNonNull(predicate, "predicate must not be null");
        return add(tag -> tag.matchesName(tagName) && predicate.test(tag));
    }

    private Q add(Predicate<Tag> condition) {
        return filter.apply(tag -> tag.matchesName(tagName) && condition.test(tag));
    }

    /** {@code value} as Query Language comparison text. */
    static String text(Object value) {
        Objects.requireNonNull(value, "value must not be null");
        return String.valueOf(value);
    }

    private static String number(double value) {
        return BigDecimal.valueOf(value).toPlainString();
    }
}
