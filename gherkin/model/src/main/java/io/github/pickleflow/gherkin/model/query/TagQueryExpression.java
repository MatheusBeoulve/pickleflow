package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.tag.EffectiveTags;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Tag term of the Query Language: presence ({@code @smoke}), a value comparison ({@code @Priority >= 2},
 * {@code @Jira("PAY-402")}), an attribute or dotted-path comparison ({@code @Retry(maxAttempts > 1)},
 * {@code @Audit(by.role = admin)}), or an object filter (<code>@Owners({ name = Julia AND access = FULL })</code>).
 *
 * <p>Presence matches a tag at any level of the target. A comparison or object filter is decided by the nearest level
 * that carries a tag of that name — its {@code Examples}, then the scenario, then the rule, then the feature
 * ({@link EffectiveTags#levels}) — so a scenario's {@code @Priority(1)} overrides its
 * feature's {@code @Priority(3)}. The compared value is the tag's
 * {@link Tag#value()} or the named attribute/path; a missing value or attribute never matches, whatever the operator.
 * See {@link TagOperator} for how scalar values compare and {@link TagObjectFilter} for nested objects.</p>
 *
 * <p>{@link #matchesTag(Tag)} tests a single tag's name and value.</p>
 *
 * @since 0.1.0
 */
public final class TagQueryExpression implements QueryExpression {

    private final String name;
    private final @Nullable String attribute;
    private final @Nullable TagOperator operator;
    private final @Nullable String value;
    private final @Nullable Pattern regex;
    private final @Nullable TagObjectFilter objectFilter;

    private TagQueryExpression(String name, @Nullable String attribute, @Nullable TagOperator operator,
                               @Nullable String value, @Nullable TagObjectFilter objectFilter) {
        String clean = Objects.requireNonNull(name, "tag name must not be null").trim();
        this.name = clean.startsWith("@") ? clean.substring(1).trim() : clean;
        if (this.name.isEmpty()) {
            throw new IllegalArgumentException("tag name must not be blank");
        }
        for (int i = 0; i < this.name.length(); i++) {
            if (!QueryText.isTagChar(this.name.charAt(i))) {
                throw new IllegalArgumentException("Invalid tag name: '" + this.name + "'");
            }
        }
        if (attribute != null && attribute.isBlank()) {
            throw new IllegalArgumentException("attribute must not be blank");
        }
        this.attribute = attribute;
        this.operator = operator;
        this.value = value;
        this.regex = operator == TagOperator.MATCHES ? Pattern.compile(Objects.requireNonNull(value, "value")) : null;
        this.objectFilter = objectFilter;
    }

    /**
     * {@code @name}: the tag is present at any level.
     *
     * @param name tag name (with or without leading {@code @})
     * @return expression
     */
    public static TagQueryExpression present(String name) {
        return new TagQueryExpression(name, null, null, null, null);
    }

    /**
     * {@code @name op value}: the tag's value compares to {@code value}.
     *
     * @param name     tag name (with or without leading {@code @})
     * @param operator comparison
     * @param value    value to compare with
     * @return expression
     * @throws java.util.regex.PatternSyntaxException if {@code operator} is {@link TagOperator#MATCHES} and
     *                                                {@code value} is not a regular expression
     */
    public static TagQueryExpression value(String name, TagOperator operator, String value) {
        return new TagQueryExpression(name, null,
                Objects.requireNonNull(operator, "operator must not be null"),
                Objects.requireNonNull(value, "value must not be null"),
                null);
    }

    /**
     * {@code @name(attribute op value)}: the tag's attribute or dotted path compares to {@code value}.
     *
     * @param name      tag name (with or without leading {@code @})
     * @param attribute attribute name or dotted path
     * @param operator  comparison
     * @param value     value to compare with
     * @return expression
     * @throws IllegalArgumentException               if {@code attribute} is blank
     * @throws java.util.regex.PatternSyntaxException if {@code operator} is {@link TagOperator#MATCHES} and
     *                                                {@code value} is not a regular expression
     */
    public static TagQueryExpression attribute(String name, String attribute, TagOperator operator, String value) {
        return new TagQueryExpression(name,
                Objects.requireNonNull(attribute, "attribute must not be null"),
                Objects.requireNonNull(operator, "operator must not be null"),
                Objects.requireNonNull(value, "value must not be null"),
                null);
    }

    /**
     * <code>@name({ ... })</code>: the tag's default value holds a matching object (or collection containing one).
     *
     * @param name   tag name (with or without leading {@code @})
     * @param filter object filter
     * @return expression
     */
    public static TagQueryExpression object(String name, TagObjectFilter filter) {
        return new TagQueryExpression(name, null, null, null,
                Objects.requireNonNull(filter, "filter must not be null"));
    }

    /**
     * <code>@name(attribute = { ... })</code>: the tag's attribute or dotted path holds a matching object (or
     * collection containing one).
     *
     * @param name      tag name (with or without leading {@code @})
     * @param attribute attribute name or dotted path
     * @param filter    object filter
     * @return expression
     * @throws IllegalArgumentException if {@code attribute} is blank
     */
    public static TagQueryExpression object(String name, String attribute, TagObjectFilter filter) {
        return new TagQueryExpression(name,
                Objects.requireNonNull(attribute, "attribute must not be null"),
                null, null,
                Objects.requireNonNull(filter, "filter must not be null"));
    }

    /** @return the tag's name, without its {@code @} */
    public String name() {
        return name;
    }

    /**
     * @param otherName the tag name to test instead
     * @return a term with the same attribute, operator, value and object filter for {@code otherName}
     */
    public TagQueryExpression withName(String otherName) {
        return new TagQueryExpression(otherName, attribute, operator, value, objectFilter);
    }

    /** @return the attribute or dotted path compared, or empty when the tag's own value is */
    public Optional<String> attribute() {
        return Optional.ofNullable(attribute);
    }

    /**
     * @return the comparison, or empty for a presence term or object filter
     */
    public Optional<TagOperator> operator() {
        return Optional.ofNullable(operator);
    }

    /** @return the value compared to, or empty for a presence term or object filter */
    public Optional<String> value() {
        return Optional.ofNullable(value);
    }

    /**
     * @return the object filter for <code>{ ... }</code> terms, or empty for presence or scalar comparisons
     */
    public Optional<TagObjectFilter> objectFilter() {
        return Optional.ofNullable(objectFilter);
    }

    @Override
    public boolean matches(QueryTarget target) {
        if (operator == null && objectFilter == null) {
            return target.tags().stream().anyMatch(this::matchesTag);
        }
        for (List<Tag> level : EffectiveTags.levels(target.feature(), target.rule().orElse(null),
                target.scenario().orElse(null))) {
            Optional<Boolean> decided = decide(level);
            if (decided.isPresent()) {
                return decided.get();
            }
        }
        return false;
    }

    /** The level's verdict: empty when it carries no tag of this name. */
    private Optional<Boolean> decide(List<Tag> tags) {
        boolean named = false;
        for (Tag tag : tags) {
            if (tag.matchesName(name)) {
                named = true;
                if (compares(tag)) {
                    return Optional.of(true);
                }
            }
        }
        return named ? Optional.of(false) : Optional.empty();
    }

    /**
     * Whether {@code tag} has this term's name and, for a comparison or object filter, matching value/attributes.
     *
     * @param tag tag to test, or {@code null}
     * @return {@code false} for {@code null}
     */
    public boolean matchesTag(@Nullable Tag tag) {
        return tag != null && tag.matchesName(name) && ((operator == null && objectFilter == null) || compares(tag));
    }

    private boolean compares(Tag tag) {
        List<Object> candidates;
        if (attribute == null) {
            Object v = tag.value().orElse(null);
            candidates = v == null ? List.of() : List.of(v);
        } else {
            candidates = TagValueMatcher.resolvePath(tag.attributes(), attribute);
        }
        if (objectFilter != null) {
            return TagValueMatcher.matchesObject(candidates, objectFilter);
        }
        Comparison c = comparison();
        return TagValueMatcher.matchesScalar(candidates, c.operator(), c.value(), regex);
    }

    /** The operator and value of a comparison term; {@code null} for a presence term. */
    private record Comparison(TagOperator operator, String value) {}

    private Comparison comparison() {
        if (operator == null || value == null) {
            throw new IllegalStateException("@" + name + " is not a comparison");
        }
        return new Comparison(operator, value);
    }

    @Override
    public String toString() {
        if (objectFilter != null) {
            String body = TagValueMatcher.formatBraces(objectFilter);
            return "@" + name + "(" + (attribute != null ? attribute + " = " + body : body) + ")";
        }
        if (operator == null) {
            return "@" + name;
        }
        Comparison comparison = comparison();
        String text = comparison.operator() == TagOperator.EQUALS && attribute == null
                ? QueryText.literal(comparison.value())
                : (attribute != null ? attribute + " " : "") + comparison.operator().symbol() + " "
                        + QueryText.literal(comparison.value());
        return "@" + name + "(" + text + ")";
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return this == o || (o instanceof TagQueryExpression that
                && name.equals(that.name)
                && Objects.equals(attribute, that.attribute)
                && operator == that.operator
                && Objects.equals(value, that.value)
                && Objects.equals(objectFilter, that.objectFilter));
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, attribute, operator, value, objectFilter);
    }
}
