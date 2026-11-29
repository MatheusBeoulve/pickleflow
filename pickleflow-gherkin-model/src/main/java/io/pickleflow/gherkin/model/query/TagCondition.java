package io.pickleflow.gherkin.model.query;

import io.pickleflow.gherkin.model.Tag;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Condition on the tags of one name, started by {@code whereTag(name)} on a fluent query; each method adds the
 * condition to the query and returns it. Values compare like the Query Language ({@link TagOperator}).
 *
 * <pre>{@code
 * ScenarioQuery.from(features).whereTag("Retry").attributeGreaterThan("maxAttempts", 2).find();
 * }</pre>
 *
 * @param <Q> the query the condition belongs to
 * @since 1.0.0
 */
public final class TagCondition<Q> {

    private final String tagName;
    private final Q query;
    private final Consumer<Predicate<Tag>> filter;

    TagCondition(String tagName, Q query, Consumer<Predicate<Tag>> filter) {
        this.tagName = Objects.requireNonNull(tagName, "tagName must not be null");
        this.query = query;
        this.filter = filter;
    }

    /** The tag's value equals {@code value}. */
    public Q hasValue(Object value) {
        return add(TagQueryExpression.value(tagName, TagOperator.EQUALS, text(value))::matchesTag);
    }

    /** The tag's {@code attribute} equals {@code value}. */
    public Q hasAttribute(String attribute, Object value) {
        return add(TagQueryExpression.attribute(tagName, attribute, TagOperator.EQUALS, text(value))::matchesTag);
    }

    /** The tag's {@code attribute} contains a match of {@code regex}. */
    public Q attributeMatches(String attribute, String regex) {
        return add(TagQueryExpression.attribute(tagName, attribute, TagOperator.MATCHES, regex)::matchesTag);
    }

    /** The tag's {@code attribute} is a number greater than {@code min}. */
    public Q attributeGreaterThan(String attribute, double min) {
        return add(TagQueryExpression.attribute(tagName, attribute, TagOperator.GREATER, number(min))::matchesTag);
    }

    /** The tag's {@code attribute} is a number less than {@code max}. */
    public Q attributeLessThan(String attribute, double max) {
        return add(TagQueryExpression.attribute(tagName, attribute, TagOperator.LESS, number(max))::matchesTag);
    }

    /** The tag satisfies {@code predicate}. */
    public Q matching(Predicate<Tag> predicate) {
        Objects.requireNonNull(predicate, "predicate must not be null");
        return add(tag -> tag.matchesName(tagName) && predicate.test(tag));
    }

    private Q add(Predicate<Tag> condition) {
        filter.accept(tag -> tag.matchesName(tagName) && condition.test(tag));
        return query;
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
